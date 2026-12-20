package com.tuxunchat.android.data

import com.tuxunchat.android.util.AppLog

import io.github.jan.supabase.auth.auth
import com.tuxunchat.android.R
import com.tuxunchat.android.util.Str
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.decodeRecordOrNull
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import java.util.UUID

/** Result of a moments-backend call, with plain-language failures. */
sealed interface MomentsOutcome<out T> {
    data class Ok<T>(val value: T) : MomentsOutcome<T>
    data class Failed(val message: String) : MomentsOutcome<Nothing>
    data object NotConfigured : MomentsOutcome<Nothing>

    /** The v2 tables are not on the server yet (schema-v2.sql not run). */
    data object NeedsUpgrade : MomentsOutcome<Nothing>
}

/** Everything the feed UI needs for one load. */
data class MomentsFeedData(
    val items: List<MomentsLogic.FeedItem>,
    val profiles: Map<String, Profile>
)

/** Everything the interaction inbox UI needs for one load. */
data class MomentsInteractionsData(
    val items: List<MomentsLogic.Interaction>,
    val profiles: Map<String, Profile>
)

/**
 * Result of the single-author moments load (§37.3). A separate
 * type from [MomentsOutcome] so the permission gate gets its own
 * [Blocked] state without touching the exhaustive `when`s the rest
 * of the app already has over [MomentsOutcome].
 */
sealed interface AuthorMomentsOutcome {
    /** The permission gate said no — no moments query was issued at all. */
    data object Blocked : AuthorMomentsOutcome
    data class Ready(val data: MomentsFeedData) : AuthorMomentsOutcome
    data class Failed(val message: String) : AuthorMomentsOutcome
    data object NotConfigured : AuthorMomentsOutcome
    data object NeedsUpgrade : AuthorMomentsOutcome
}

/**
 * Moments (朋友圈) on top of the schema-v2 tables. Bodies are
 * plaintext on the server by design — visibility is enforced by the
 * RLS rules in schema-v2.sql (author + accepted friends only).
 * Every call degrades to [MomentsOutcome.NeedsUpgrade] when the
 * server has not run schema-v2 yet, instead of surfacing raw errors.
 */
class MomentsRepository {

    /**
     * Unified profile cache (§120), wired by the app; null until
     * then, and every read below falls back to the direct fetch.
     */
    var profileCache: ProfileCache? = null

    /**
     * Actor profiles for a feed/interaction load (§120): cached
     * first, missing ids fetched in the same foreground load (the
     * feed is already waiting on the network), stale rows refreshed
     * in the background. Without a cache this is the direct select
     * the four call sites used to inline.
     */
    private suspend fun actorProfiles(ids: Collection<String>): Map<String, Profile> {
        val wanted = ids.filter { it.isNotBlank() }.distinct()
        if (wanted.isEmpty()) return emptyMap()
        val cache = profileCache ?: return fetchActorRows(wanted)
        return cache.resolve(wanted) { fetchActorRows(it) }.rows
    }

    /** One profiles select; empty when the backend is not configured or the fetch failed. */
    private suspend fun fetchActorRows(ids: List<String>): Map<String, Profile> {
        val client = Backend.client ?: return emptyMap()
        return try {
            client.from("profiles").select {
                filter { isIn("id", ids) }
            }.decodeList<Profile>().associateBy { it.id }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            com.tuxunchat.android.util.CrashGuard.backgroundHandler
    )

    private val _incomingMoments = MutableSharedFlow<Moment>(extraBufferCapacity = 16)

    /**
     * New moments as Realtime delivers them (design card §11.6). The
     * event is only a trigger: the Discover dot is still decided by
     * the fourth bat's watermark rules, never by the event alone.
     */
    val incomingMoments: SharedFlow<Moment> = _incomingMoments

    private val _incomingInteractions = MutableSharedFlow<Unit>(extraBufferCapacity = 16)

    /**
     * A new like, comment, or "remind me" on MY moment (§104.2):
     * only a trigger, carrying no data — the feed badge and the
     * interaction inbox re-read for themselves when it fires.
     * Nothing here writes any read/unread state.
     */
    val incomingInteractions: SharedFlow<Unit> = _incomingInteractions

    /** Parent moment ids already proven to be mine this session (§60 F14). */
    private val myMomentIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * True only when the parent moment ([id]) is authored by [me]
     * (§104.2, same rule as InteractionWatcher.parentIsMine): a
     * check that cannot be completed fails closed — no tick.
     * Positive answers are cached (authorship never changes).
     */
    private suspend fun isMyMoment(id: String, me: String): Boolean {
        if (id in myMomentIds) return true
        val client = Backend.client ?: return false
        val authorId = runCatching {
            client.from("moments").select {
                filter { eq("id", id) }
            }.decodeList<Moment>().firstOrNull()?.authorId
        }.getOrNull() ?: return false
        if (authorId != me) return false
        myMomentIds += id
        return true
    }

    @Volatile
    private var watching = false

    /** The watch collect job and channel, kept so [stopWatching] can end both (audit D1). */
    private var watchJob: kotlinx.coroutines.Job? = null
    private var watchChannel: io.github.jan.supabase.realtime.RealtimeChannel? = null

    /** Starts the moments INSERT subscription for the bound account. */
    fun startWatching() {
        if (watching) return
        val client = Backend.client ?: return
        watching = true
        watchJob = scope.launch {
            runCatching { client.realtime.connect() }
                .onFailure { AppLog.record("moments-watch-connect", it) }
            val me = myId()
            // Flow creation stays inside the guard (§27.2): on an
            // already-joined channel postgresChangeFlow throws, and
            // that must degrade to "no live dot", never to a crash
            // record.
            val flows = runCatching {
                val channel = client.channel("moments-watch")
                val flow = channel.postgresChangeFlow<PostgresAction.Insert>("public") {
                    table = "moments"
                }
                // §104.2: likes and comments on my moments are a
                // second trigger on the same channel — the feed
                // badge and the inbox reload from it. The parent
                // check (§60 F14) runs per event below; without a
                // session there is nothing that can be mine.
                val likeFlow = if (me != null) {
                    channel.postgresChangeFlow<PostgresAction.Insert>("public") {
                        table = "moment_likes"
                    }
                } else {
                    null
                }
                val commentFlow = if (me != null) {
                    channel.postgresChangeFlow<PostgresAction.Insert>("public") {
                        table = "moment_comments"
                    }
                } else {
                    null
                }
                runCatching { channel.subscribe() }
                    .onFailure { AppLog.record("moments-watch-subscribe", it) }
                watchChannel = channel
                Triple(flow, likeFlow, commentFlow)
            }.getOrNull() ?: return@launch
            val (inserts, likeInserts, commentInserts) = flows
            // Interaction collectors run as children of this job,
            // so stopWatching() ends them with the moments watch.
            // My own likes/comments are not news to myself.
            if (me != null && likeInserts != null) {
                launch {
                    runCatching {
                        likeInserts.collect { action ->
                            val row = action.decodeRecordOrNull<MomentLike>()
                                ?: return@collect
                            if (row.userId == me) return@collect
                            if (isMyMoment(row.momentId, me)) {
                                _incomingInteractions.emit(Unit)
                            }
                        }
                    }.onFailure {
                        if (it is kotlinx.coroutines.CancellationException) throw it
                        AppLog.record("moments-watch-likes", it)
                    }
                }
            }
            if (me != null && commentInserts != null) {
                launch {
                    runCatching {
                        commentInserts.collect { action ->
                            val row = action.decodeRecordOrNull<MomentComment>()
                                ?: return@collect
                            if (row.authorId == me) return@collect
                            if (isMyMoment(row.momentId, me)) {
                                _incomingInteractions.emit(Unit)
                            }
                        }
                    }.onFailure {
                        if (it is kotlinx.coroutines.CancellationException) throw it
                        AppLog.record("moments-watch-comments", it)
                    }
                }
            }
            runCatching {
                inserts.collect { action ->
                    val moment = action.decodeRecordOrNull<Moment>() ?: return@collect
                    _incomingMoments.emit(moment)
                    // §104.2: a new moment that reminds me is an
                    // interaction too — the same tick wakes the badge.
                    if (me != null && me in moment.remindUserIds) {
                        _incomingInteractions.emit(Unit)
                    }
                }
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                AppLog.record("moments-watch-collect", it)
            }
        }
    }

    /**
     * Stops the moments watch (audit D1, design card §32.4): the
     * old code set the watching flag once and never reset it, so
     * the subscription outlived every account on the device. The
     * collect job is cancelled, the channel is unsubscribed AND
     * removed (a cached, already-joined channel would refuse the
     * next account's flow creation), and the flag is reset so the
     * next account's startWatching — fired by its MainScreen —
     * subscribes afresh.
     */
    fun stopWatching() {
        watching = false
        watchJob?.cancel()
        watchJob = null
        val channel = watchChannel
        watchChannel = null
        if (channel != null) {
            scope.launch {
                runCatching { channel.unsubscribe() }
                runCatching {
                    Backend.client?.realtime?.removeChannel(channel)
                }
            }
        }
    }

    fun myId(): String? =
        Backend.client?.auth?.currentUserOrNull()?.id

    suspend fun loadFeed(friendships: List<Friendship>): MomentsOutcome<MomentsFeedData> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            val moments = client.from("moments").select {
                order("created_at", Order.DESCENDING)
                limit(FEED_LIMIT)
            }.decodeList<Moment>()
            if (moments.isEmpty()) {
                return MomentsOutcome.Ok(MomentsFeedData(emptyList(), emptyMap()))
            }
            val ids = moments.map { it.id }
            val likes = client.from("moment_likes").select {
                filter { isIn("moment_id", ids) }
            }.decodeList<MomentLike>()
            val comments = client.from("moment_comments").select {
                filter { isIn("moment_id", ids) }
            }.decodeList<MomentComment>()
            // §28.7: profiles for EVERY actor (authors + likers +
            // commenters), fetched in the same load — a liker who is
            // not an author must have a real name on the first frame,
            // not a generic stand-in that corrects itself later.
            val actorIds = MomentsLogic.feedActorIds(moments, likes, comments)
            val profiles = actorProfiles(actorIds.toList())
            // §59.7 second layer: each author's own time range
            // filters their moments out of MY feed (the v15 RLS
            // already gated the read; this keeps a stale server
            // honest too). My own moments are never filtered.
            val nowMs = System.currentTimeMillis()
            val rangedMoments = moments.filter { moment ->
                moment.authorId == me || MomentsRangeLogic.visible(
                    ChatLogic.parseIsoMs(moment.createdAt),
                    profiles[moment.authorId]?.momentsRange,
                    nowMs
                )
            }
            MomentsOutcome.Ok(
                MomentsFeedData(
                    items = MomentsLogic.buildFeed(me, friendships, rangedMoments, likes, comments),
                    profiles = profiles
                )
            )
        } catch (e: Exception) {
            classify(e, Str.get(R.string.moments_load_failed))
        }
    }

    /**
     * One author's moments for the friend-moments page (§37.3).
     * The permission gate runs FIRST: when
     * [MomentsLogic.canSeeMoment] says no, this returns
     * [AuthorMomentsOutcome.Blocked] without issuing a single
     * moments query — the blocked page cannot leak whether the
     * author ever posted. The v14 RLS policies gate the same reads
     * server-side, and [MomentsLogic.buildFeed] filters once more
     * while assembling.
     */
    suspend fun loadAuthorMoments(
        authorId: String,
        friendships: List<Friendship>
    ): AuthorMomentsOutcome {
        val client = Backend.client ?: return AuthorMomentsOutcome.NotConfigured
        val me = myId() ?: return AuthorMomentsOutcome.Failed(
            Str.get(R.string.repo_session_lost)
        )
        // §37.4: the client gate decides before any moments query.
        if (!MomentsLogic.canSeeMoment(me, authorId, friendships)) {
            return AuthorMomentsOutcome.Blocked
        }
        return try {
            val moments = client.from("moments").select {
                filter { eq("author_id", authorId) }
                order("created_at", Order.DESCENDING)
                limit(FEED_LIMIT)
            }.decodeList<Moment>()
            if (moments.isEmpty()) {
                return AuthorMomentsOutcome.Ready(
                    MomentsFeedData(emptyList(), emptyMap())
                )
            }
            val ids = moments.map { it.id }
            val likes = client.from("moment_likes").select {
                filter { isIn("moment_id", ids) }
            }.decodeList<MomentLike>()
            val comments = client.from("moment_comments").select {
                filter { isIn("moment_id", ids) }
            }.decodeList<MomentComment>()
            val actorIds = MomentsLogic.feedActorIds(moments, likes, comments)
            val profiles = actorProfiles(actorIds.toList())
            // §59.7 second layer, same as the feed.
            val nowMs = System.currentTimeMillis()
            val rangedMoments = moments.filter { moment ->
                moment.authorId == me || MomentsRangeLogic.visible(
                    ChatLogic.parseIsoMs(moment.createdAt),
                    profiles[moment.authorId]?.momentsRange,
                    nowMs
                )
            }
            AuthorMomentsOutcome.Ready(
                MomentsFeedData(
                    items = MomentsLogic.buildFeed(me, friendships, rangedMoments, likes, comments),
                    profiles = profiles
                )
            )
        } catch (e: Exception) {
            when (val classified = classify<MomentsFeedData>(
                e, Str.get(R.string.moments_load_failed)
            )) {
                is MomentsOutcome.Failed -> AuthorMomentsOutcome.Failed(classified.message)
                MomentsOutcome.NotConfigured -> AuthorMomentsOutcome.NotConfigured
                MomentsOutcome.NeedsUpgrade -> AuthorMomentsOutcome.NeedsUpgrade
                is MomentsOutcome.Ok -> AuthorMomentsOutcome.NeedsUpgrade
            }
        }
    }

    /**
     * Up to [limit] image paths from the author's newest moments,
     * for the profile page's moments row (§37.1). Decorative and
     * best-effort: the same permission gate runs first, and any
     * failure simply yields no thumbnails — the row never invents
     * placeholders.
     */
    suspend fun authorThumbPaths(
        authorId: String,
        friendships: List<Friendship>,
        limit: Int = 4
    ): List<String> {
        val client = Backend.client ?: return emptyList()
        val me = myId() ?: return emptyList()
        // §37.4: thumbnails pass the same gate — no side door.
        if (!MomentsLogic.canSeeMoment(me, authorId, friendships)) {
            return emptyList()
        }
        return try {
            val moments = client.from("moments").select {
                filter { eq("author_id", authorId) }
                order("created_at", Order.DESCENDING)
                limit(limit.toLong())
            }.decodeList<Moment>()
            // §70 F5: the same client-side range layer the feed
            // and the author page apply (§59.7) — this row used
            // to ride on RLS alone, so on a pre-v15 server it
            // would show thumbnails the author page then hides.
            // Newest-first + limit-first loses nothing: out-of-
            // range moments are always the oldest, at the tail.
            // An unreadable profile degrades to 'all' (no
            // filtering), the feed's fail-soft shape.
            val authorRange = if (authorId == me) {
                null
            } else {
                actorProfiles(listOf(authorId))[authorId]?.momentsRange
            }
            val nowMs = System.currentTimeMillis()
            val rangedMoments = moments.filter { moment ->
                moment.authorId == me || MomentsRangeLogic.visible(
                    ChatLogic.parseIsoMs(moment.createdAt),
                    authorRange,
                    nowMs
                )
            }
            rangedMoments.flatMap { it.imagePaths }.take(limit)
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * My interaction inbox (design card §12.5): likes and comments
     * other people left on MY moments. The read policies in
     * schema-v2.sql grant visibility to everyone who can see the
     * moment — the author included — so querying by my own moment
     * ids works without any extra SQL.
     */
    suspend fun loadInteractions(): MomentsOutcome<MomentsInteractionsData> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            val myMoments = client.from("moments").select {
                filter { eq("author_id", me) }
                order("created_at", Order.DESCENDING)
                limit(FEED_LIMIT)
            }.decodeList<Moment>()
            var items: List<MomentsLogic.Interaction> = emptyList()
            if (myMoments.isNotEmpty()) {
                val ids = myMoments.map { it.id }
                val likes = client.from("moment_likes").select {
                    filter { isIn("moment_id", ids) }
                    order("created_at", Order.DESCENDING)
                    limit(INTERACTION_LIMIT)
                }.decodeList<MomentLike>()
                val comments = client.from("moment_comments").select {
                    filter { isIn("moment_id", ids) }
                    order("created_at", Order.DESCENDING)
                    limit(INTERACTION_LIMIT)
                }.decodeList<MomentComment>()
                items = MomentsLogic.buildInteractions(me, myMoments, likes, comments)
            }
            // §23.1: moments whose author reminded ME to look. The
            // read policy (schema-v6 §9) lets the reminded user read
            // the moment itself, so this query works for any author.
            // On a server without schema-v6 the column is missing —
            // that one failure degrades to "no reminders" instead of
            // taking the whole inbox down with it.
            val reminded = try {
                client.from("moments").select {
                    filter { contains("remind_user_ids", listOf(me)) }
                    order("created_at", Order.DESCENDING)
                    limit(INTERACTION_LIMIT)
                }.decodeList<Moment>()
            } catch (e: Exception) {
                val rest = e as? RestException
                if (MomentsLogic.isSchemaMissing(rest?.error, rest?.description ?: e.message)) {
                    emptyList()
                } else {
                    throw e
                }
            }
            // §29.4: a reminder never bypasses the Moments
            // permission gate — if I hid the author, or the author
            // blocked me, their reminder does not appear either.
            // The friendships read is best-effort: without it the
            // gate falls back to "accepted friends" rows being
            // absent, which fails closed for reminders only.
            val friendships = runCatching {
                client.from("friendships").select().decodeList<Friendship>()
            }.onFailure { AppLog.record("moments-friendships", it) }
                .getOrDefault(emptyList())
            val gatedReminded = reminded.filter {
                MomentsLogic.canSeeMoment(me, it.authorId, friendships)
            }
            items = MomentsLogic.sortInteractions(
                items + MomentsLogic.buildReminders(me, gatedReminded)
            )
            val actorIds = items.map { it.actorId }.distinct()
            val profiles = actorProfiles(actorIds)
            MomentsOutcome.Ok(MomentsInteractionsData(items, profiles))
        } catch (e: Exception) {
            classify(e, Str.get(R.string.moments_interactions_failed))
        }
    }

    /**
     * The newest visible moment BY SOMEONE ELSE, for the Discover
     * dot and the entry-row avatar (§11.6: the dot means "someone
     * else posted", decided over other people's newest — §70 F4).
     * The old shape took the single newest row overall, so my own
     * fresh post sat on top and hid a friend's slightly older
     * unseen post beneath it: the dot never lit. When there is no
     * session the unfiltered newest is returned and the callers'
     * own author checks apply, exactly as before.
     */
    suspend fun latestMoment(): MomentsOutcome<Moment?> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId()
        return try {
            val rows = client.from("moments").select {
                if (me != null) {
                    filter { neq("author_id", me) }
                }
                order("created_at", Order.DESCENDING)
                limit(1)
            }.decodeList<Moment>()
            MomentsOutcome.Ok(rows.firstOrNull())
        } catch (e: Exception) {
            classify(e, Str.get(R.string.moments_load_failed))
        }
    }

    /**
     * The newest moment I may actually see (§128.2): same question
     * as [latestMoment], but through the two gates the feed applies
     * — the §29.4 permission gate and the author's time range
     * (§59.7). The raw newest row used to decide the Discover dot
     * and the entry-row avatar even when the feed hid it (a friend
     * who blocked me still lit my dot and showed their avatar).
     * Twenty rows are fetched so a blocked author's fresh post
     * cannot hide a visible older one beneath it (§70 F4, same
     * shape as the old fix). Fail-soft, the feed's shape: when the
     * friendships read fails, the unfiltered newest is returned
     * instead of an empty answer.
     */
    suspend fun latestVisibleMoment(): MomentsOutcome<Moment?> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId()
        return try {
            val rows = client.from("moments").select {
                if (me != null) {
                    filter { neq("author_id", me) }
                }
                order("created_at", Order.DESCENDING)
                limit(20)
            }.decodeList<Moment>()
            if (me == null || rows.isEmpty()) {
                return MomentsOutcome.Ok(rows.firstOrNull())
            }
            val friendships = runCatching {
                client.from("friendships").select().decodeList<Friendship>()
            }.onFailure { AppLog.record("moments-friendships", it) }.getOrNull() ?: return MomentsOutcome.Ok(rows.firstOrNull())
            val profiles = actorProfiles(rows.map { it.authorId })
            MomentsOutcome.Ok(
                MomentsLogic.newestVisible(
                    me, friendships, rows, profiles, System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
            classify(e, Str.get(R.string.moments_load_failed))
        }
    }

    /**
     * Whether one incoming moment may light the Discover dot
     * (§128.2): the realtime trigger used to light it for ANY
     * author's post, while the feed hides blocked/hidden/out-of-
     * range authors. Same two gates as [latestVisibleMoment],
     * same fail-soft: unreadable friendships or profile → visible.
     */
    suspend fun mayShowMoment(moment: Moment): Boolean {
        val me = myId() ?: return true
        if (moment.authorId == me) return true
        val client = Backend.client ?: return true
        return try {
            val friendships = runCatching {
                client.from("friendships").select().decodeList<Friendship>()
            }.onFailure { AppLog.record("moments-friendships", it) }.getOrNull() ?: return true
            val range =
                actorProfiles(listOf(moment.authorId))[moment.authorId]?.momentsRange
            MomentsLogic.isVisibleToMe(
                me,
                moment.authorId,
                ChatLogic.parseIsoMs(moment.createdAt),
                friendships,
                range,
                System.currentTimeMillis()
            )
        } catch (e: Exception) {
            true
        }
    }

    /** Uploads one (already compressed) JPEG; returns its bucket path. */
    suspend fun uploadImage(jpeg: ByteArray): MomentsOutcome<String> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.repo_session_lost))
        val path = "$me/${UUID.randomUUID()}.jpg"
        return try {
            client.storage.from(BUCKET).upload(path, jpeg)
            MomentsOutcome.Ok(path)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.moments_image_upload_failed))
        }
    }

    /** Downloads one moment image (plaintext JPEG bytes), or null. */
    suspend fun downloadImage(path: String): ByteArray? {
        val client = Backend.client ?: return null
        return runCatching {
            client.storage.from(BUCKET).downloadAuthenticated(path)
        }.onFailure { AppLog.record("moments-download", it) }.getOrNull()
    }

    /** Uploads one moment video (already size-checked); returns its bucket path. */
    suspend fun uploadVideo(bytes: ByteArray): MomentsOutcome<String> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.repo_session_lost))
        val path = "$me/${UUID.randomUUID()}.mp4"
        return try {
            client.storage.from(BUCKET).upload(path, bytes)
            MomentsOutcome.Ok(path)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.moments_video_upload_failed))
        }
    }

    /** Downloads one moment video (plaintext MP4 bytes), or null. */
    suspend fun downloadVideo(path: String): ByteArray? {
        val client = Backend.client ?: return null
        return runCatching {
            client.storage.from(BUCKET).downloadAuthenticated(path)
        }.onFailure { AppLog.record("moments-download", it) }.getOrNull()
    }

    /**
     * Best-effort delete of uploaded files (§135 F1): a publish
     * that failed after uploading must not leave its images /
     * video behind as orphans — the server cron only sweeps
     * moments media after 7 days, and the status page already
     * cleans its own upload on the same failure shape.
     */
    suspend fun deleteFiles(paths: List<String>) {
        val client = Backend.client ?: return
        if (paths.isEmpty()) return
        runCatching { client.storage.from(BUCKET).delete(paths) }
    }

    suspend fun publish(
        body: String,
        imagePaths: List<String>,
        visibility: String = Moment.VISIBILITY_PUBLIC,
        videoPath: String? = null,
        videoDurationSec: Int = 0,
        remindUserIds: List<String> = emptyList(),
        spoiler: Boolean = false
    ): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            client.from("moments").insert(
                MomentInsert(
                    authorId = me,
                    body = body.trim(),
                    imagePaths = imagePaths,
                    visibility = visibility,
                    videoPath = videoPath,
                    videoDurationSec = videoDurationSec,
                    remindUserIds = remindUserIds.distinct().take(10),
                    spoiler = spoiler
                )
            )
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.moments_post_failed))
        }
    }

    suspend fun setLiked(momentId: String, liked: Boolean): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            if (liked) {
                client.from("moment_likes").insert(MomentLike(momentId = momentId, userId = me))
            } else {
                client.from("moment_likes").delete {
                    filter {
                        eq("moment_id", momentId)
                        eq("user_id", me)
                    }
                }
            }
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            // A duplicate like (double tap racing) is success in disguise.
            val raw = rawMessage(e)
            if (liked && (raw.contains("duplicate") || raw.contains("unique"))) {
                MomentsOutcome.Ok(Unit)
            } else {
                classify(e, Str.get(R.string.moments_action_failed))
            }
        }
    }

    suspend fun addComment(momentId: String, body: String): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            client.from("moment_comments").insert(
                MomentCommentInsert(momentId = momentId, authorId = me, body = body.trim())
            )
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.moments_comment_send_failed))
        }
    }

    suspend fun deleteComment(commentId: String): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        return try {
            client.from("moment_comments").delete {
                filter { eq("id", commentId) }
            }
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.moments_delete_failed))
        }
    }

    /**
     * Deletes my moment; its bucket images AND its video are
     * removed best-effort. §128.1: the video used to be left
     * behind — an orphaned MP4 counting against my server quota
     * forever after the moment was gone.
     */
    suspend fun deleteMoment(moment: Moment): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        return try {
            client.from("moments").delete {
                filter { eq("id", moment.id) }
            }
            if (moment.imagePaths.isNotEmpty()) {
                runCatching { client.storage.from(BUCKET).delete(moment.imagePaths) }
            }
            if (moment.videoPath != null) {
                runCatching { client.storage.from(BUCKET).delete(listOf(moment.videoPath)) }
            }
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.moments_delete_failed))
        }
    }

    // ---- error classification ----

    private fun <T> classify(e: Exception, fallback: String): MomentsOutcome<T> {
        val rest = e as? RestException
        val code = rest?.error
        val text = ((rest?.description ?: e.message) ?: "")
        // §68 F1: one shared ruler (WriteErrorLogic). A 42501 is
        // the server missing a setup step — its own honest line,
        // NOT the NeedsUpgrade page state (that state is reserved
        // for a table/column that genuinely does not exist).
        return when (WriteErrorLogic.kind(code, text, NetErrorLogic.isNetworkError(e))) {
            WriteErrorKind.PERMISSION_DENIED ->
                MomentsOutcome.Failed(Str.get(R.string.write_permission_denied))
            WriteErrorKind.SCHEMA_MISSING -> MomentsOutcome.NeedsUpgrade
            WriteErrorKind.NETWORK ->
                MomentsOutcome.Failed(Str.get(R.string.common_network_error))
            else -> MomentsOutcome.Failed(fallback)
        }
    }

    private fun rawMessage(e: Exception): String =
        ((e as? RestException)?.description ?: e.message ?: "").lowercase()


    companion object {
        const val BUCKET = "moments"
        const val FEED_LIMIT = 100L
        const val INTERACTION_LIMIT = 100L
    }
}
