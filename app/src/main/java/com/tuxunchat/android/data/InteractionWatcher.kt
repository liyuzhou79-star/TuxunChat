package com.tuxunchat.android.data

import com.tuxunchat.android.util.InteractionNotifier
import com.tuxunchat.android.util.NotifyRules
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.decodeRecordOrNull
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Watches for social interactions and turns them into system
 * notifications (§59.5): friend requests addressed to me, likes
 * and comments on my moments, likes and comments on my status.
 *
 * The subscriptions ride their own realtime channel (the chat
 * inbox channel belongs to ChatRepository's lifecycle). Targeting
 * is NOT left to RLS alone (§60 F14): like/comment rows under a
 * friend's moment or status are readable by me too (that is how
 * the like lists render), so realtime can deliver interactions
 * on OTHER people's content — every event is therefore checked
 * against the parent row's author before it may notify, and a
 * check that cannot be completed fails closed (no notification;
 * the in-app badges still work). Rows I authored myself are
 * skipped, backlog older than the freshness window is skipped,
 * and the NotifyRules gates (master switch, permission, quiet
 * hours) apply exactly as for message notifications.
 */
class InteractionWatcher(
    private val notifier: InteractionNotifier,
    private val settings: com.tuxunchat.android.settings.SettingsStore,
    private val permissionGranted: () -> Boolean
) {

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            com.tuxunchat.android.util.CrashGuard.backgroundHandler
    )
    private val jobs = mutableListOf<Job>()
    private var channel: io.github.jan.supabase.realtime.RealtimeChannel? = null

    @Volatile
    private var watchingFor: String? = null

    fun start(me: String) {
        if (watchingFor == me) return
        stop()
        watchingFor = me
        val client = Backend.client ?: return
        scope.launch {
            runCatching {
                val ch = client.channel("interactions-$me")
                channel = ch
                val friendInserts = ch.postgresChangeFlow<PostgresAction.Insert>("public") {
                    table = "friendships"
                    filter("addressee_id", FilterOperator.EQ, me)
                }
                val momentLikes = ch.postgresChangeFlow<PostgresAction.Insert>("public") {
                    table = "moment_likes"
                }
                val momentComments = ch.postgresChangeFlow<PostgresAction.Insert>("public") {
                    table = "moment_comments"
                }
                val statusLikes = ch.postgresChangeFlow<PostgresAction.Insert>("public") {
                    table = "status_likes"
                }
                val statusComments = ch.postgresChangeFlow<PostgresAction.Insert>("public") {
                    table = "status_comments"
                }
                runCatching { ch.subscribe() }
                synchronized(jobs) {
                    jobs += scope.launch {
                        friendInserts.collect { action ->
                            val row = action.decodeRecordOrNull<Friendship>() ?: return@collect
                            if (row.requesterId == me) return@collect
                            if (row.status != Friendship.STATUS_PENDING) return@collect
                            if (!fresh(row.createdAt)) return@collect
                            if (!gatesPass()) return@collect
                            if (!stillWatching(me)) return@collect
                            notifier.notify(
                                InteractionNotifier.Kind.FRIEND_REQUEST,
                                row.requesterId,
                                nameOf(row.requesterId)
                            )
                        }
                    }
                    jobs += scope.launch {
                        momentLikes.collect { action ->
                            val row = action.decodeRecordOrNull<MomentLike>() ?: return@collect
                            if (row.userId == me) return@collect
                            if (!fresh(row.createdAt)) return@collect
                            if (!parentIsMine("moments", row.momentId, me)) return@collect
                            if (!gatesPass()) return@collect
                            if (!stillWatching(me)) return@collect
                            notifier.notify(
                                InteractionNotifier.Kind.MOMENT_LIKE,
                                row.userId,
                                nameOf(row.userId)
                            )
                        }
                    }
                    jobs += scope.launch {
                        momentComments.collect { action ->
                            val row = action.decodeRecordOrNull<MomentComment>() ?: return@collect
                            if (row.authorId == me) return@collect
                            if (!fresh(row.createdAt)) return@collect
                            if (!parentIsMine("moments", row.momentId, me)) return@collect
                            if (!gatesPass()) return@collect
                            if (!stillWatching(me)) return@collect
                            notifier.notify(
                                InteractionNotifier.Kind.MOMENT_COMMENT,
                                row.authorId,
                                nameOf(row.authorId)
                            )
                        }
                    }
                    jobs += scope.launch {
                        statusLikes.collect { action ->
                            val row = action.decodeRecordOrNull<StatusLike>() ?: return@collect
                            if (row.userId == me) return@collect
                            if (!fresh(row.createdAt)) return@collect
                            if (!parentIsMine("statuses", row.statusId, me)) return@collect
                            if (!gatesPass()) return@collect
                            if (!stillWatching(me)) return@collect
                            notifier.notify(
                                InteractionNotifier.Kind.STATUS_LIKE,
                                row.userId,
                                nameOf(row.userId)
                            )
                        }
                    }
                    jobs += scope.launch {
                        statusComments.collect { action ->
                            val row = action.decodeRecordOrNull<StatusComment>() ?: return@collect
                            if (row.authorId == me) return@collect
                            if (!fresh(row.createdAt)) return@collect
                            if (!parentIsMine("statuses", row.statusId, me)) return@collect
                            if (!gatesPass()) return@collect
                            if (!stillWatching(me)) return@collect
                            notifier.notify(
                                InteractionNotifier.Kind.STATUS_COMMENT,
                                row.authorId,
                                nameOf(row.authorId)
                            )
                        }
                    }
                }
            }
        }
    }

    fun stop() {
        watchingFor = null
        synchronized(jobs) {
            jobs.forEach { it.cancel() }
            jobs.clear()
        }
        val ch = channel
        channel = null
        if (ch != null) {
            scope.launch {
                runCatching { ch.unsubscribe() }
                runCatching { Backend.client?.realtime?.removeChannel(ch) }
            }
        }
    }


    /**
     * True while this watcher is still the live one for [me]
     * (§62 F4): stop() cancels the collect jobs, but a collector
     * already parked inside a network check (parentIsMine) can
     * still walk on to its notify afterwards — re-checking the
     * binding at the last moment keeps a switched-away account's
     * interactions from popping up under the new one.
     */
    private fun stillWatching(me: String): Boolean = watchingFor == me

    private fun fresh(createdAt: String?): Boolean {
        val ms = ChatLogic.parseIsoMs(createdAt)
        if (ms <= 0L) return true // no stamp to judge by: treat as news
        return System.currentTimeMillis() - ms <= NotifyRules.FRESH_WINDOW_MS
    }

    private suspend fun gatesPass(): Boolean {
        if (!permissionGranted()) return false
        if (!settings.notificationsEnabled.first()) return false
        if (settings.quietHoursActiveNow(
                java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            )
        ) {
            return false
        }
        return true
    }

    /** Parent ids already proven to be mine this session (§60 F14). */
    private val myParentIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * True only when the parent row ([table] = moments/statuses,
     * [id]) is authored by [me] (§60 F14). Positive answers are
     * cached (authorship never changes); anything else — not
     * mine, missing, unreadable — fails closed.
     */
    private suspend fun parentIsMine(table: String, id: String, me: String): Boolean {
        val key = "$table:$id"
        if (key in myParentIds) return true
        val client = Backend.client ?: return false
        val authorId = runCatching {
            when (table) {
                "moments" -> client.from("moments").select {
                    filter { eq("id", id) }
                }.decodeList<Moment>().firstOrNull()?.authorId
                else -> client.from("statuses").select {
                    filter { eq("id", id) }
                }.decodeList<StatusRow>().firstOrNull()?.authorId
            }
        }.getOrNull() ?: return false
        if (authorId != me) return false
        myParentIds += key
        return true
    }

    /** Display name for an actor id; null when unknown (the notifier falls back). */
    private suspend fun nameOf(userId: String): String? {
        val client = Backend.client ?: return null
        return runCatching {
            client.from("profiles").select {
                filter { eq("id", userId) }
            }.decodeList<Profile>().firstOrNull()?.displayName
        }.getOrNull()
    }
}
