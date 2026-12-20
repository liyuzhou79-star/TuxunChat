package com.tuxunchat.android.data

import android.content.Context
import com.tuxunchat.android.R
import com.tuxunchat.android.util.Str
import com.tuxunchat.android.crypto.GroupKeyVault
import com.tuxunchat.android.crypto.KeyVault
import com.tuxunchat.android.crypto.MessageCrypto
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.decodeRecordOrNull
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Result of a groups-backend call, with plain-language failures. */
sealed interface GroupsOutcome<out T> {
    data class Ok<T>(val value: T) : GroupsOutcome<T>
    data class Failed(val message: String) : GroupsOutcome<Nothing>
    data object NotConfigured : GroupsOutcome<Nothing>

    /** The v3 tables are not on the server yet ("还差一步" state). */
    data object NeedsUpgrade : GroupsOutcome<Nothing>
}

/**
 * Group orchestration (design card §10): groups + members + wrapped
 * group keys + group messages, on top of schema-v3.sql.
 *
 * The server only ever sees ciphertext and wrapped key copies. The
 * group key is generated on a member's device, wrapped per member
 * with crypto_box, and re-wrapped (rotated) by the owner after a
 * kick. Plaintext group keys live only in memory and in the
 * Keystore-wrapped [GroupKeyVault].
 */
class GroupRepository(
    private val store: GroupStore,
    private val keyVault: GroupKeyVault,
    private val vault: KeyVault,
    private val crypto: MessageCrypto,
    private val friends: FriendsRepository,
    context: Context,
    private val notifier: com.tuxunchat.android.util.MessageNotifier? = null,
    private val settings: com.tuxunchat.android.settings.SettingsStore? = null,
    private val remarksProvider: () -> Map<String, String> = { emptyMap() },
    private val isForeground: () -> Boolean = { true },
    /** §71 F3: true while a call owns the screen (wired to the call controller). */
    private val callActiveProvider: () -> Boolean = { false }
) {

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            com.tuxunchat.android.util.CrashGuard.backgroundHandler
    )
    private val imageCacheDir = File(context.applicationContext.filesDir, "imgcache")
        .apply { mkdirs() }

    private val _myGroups = MutableStateFlow<List<GroupRow>>(emptyList())
    val myGroups: StateFlow<List<GroupRow>> = _myGroups

    private val _totalGroupUnread = MutableStateFlow(0)
    val totalGroupUnread: StateFlow<Int> = _totalGroupUnread

    /**
     * §139.2 F2: the group twin of [ChatRepository.notifyGatesFor]
     * — the FCM data-message path reads the group's (muted,
     * strongReminder) gates from the in-memory conversation
     * states. Unbound store reads (false, false): fail open, as
     * the ungated FCM path behaved before.
     */
    fun notifyGatesFor(groupId: String): Pair<Boolean, Boolean> {
        val state = store.convStates.value[groupId]
        return (state?.muted == true) to (state?.strongReminder == true)
    }

    /**
     * Join-application activity, as a millisecond tick (§93.3):
     * bumped whenever a `group_join_requests` insert/update
     * arrives on the realtime channel, and locally after a
     * successful approve/reject. Review screens collect this
     * and re-read their own group's list; the tick carries no
     * group id on purpose — one light re-read per event is the
     * whole cost, and a screen never trusts the tick alone
     * (it re-checks `canReview` on every reload). The 20 s
     * in-page poll (§93.4) covers the tick never arriving
     * (schema-v24 not run yet, or the socket down).
     */
    private val _joinRequestsChanged = MutableStateFlow(0L)
    val joinRequestsChanged: StateFlow<Long> = _joinRequestsChanged

    fun bumpJoinRequestsChanged() {
        _joinRequestsChanged.value = System.currentTimeMillis()
    }

    /**
     * §97.4: my own group-member row changed server-side (a mute
     * or unmute landed on me, or my role moved). The open chat
     * page collects this and re-reads its members, so the muted
     * input bar flips without re-entering the page; the tick
     * carries no group id on purpose — one light re-read per
     * event is the whole cost. The expiry itself needs no event:
     * the page re-reads once more when its own mute deadline
     * passes (a timer that only triggers a re-read — the mute
     * state always comes from the server row).
     */
    private val _myMembershipChanged = MutableStateFlow(0L)
    val myMembershipChanged: StateFlow<Long> = _myMembershipChanged

    fun bumpMyMembershipChanged() {
        _myMembershipChanged.value = System.currentTimeMillis()
    }

    /**
     * The latest background heal failure, worded by the §84.6
     * classification (step + server code), for the group chat
     * page to surface once. Consumed via [consumeHealFailure] so
     * the same failure never pops twice.
     */
    private val _healFailure = MutableStateFlow<String?>(null)
    val healFailure: StateFlow<String?> = _healFailure

    fun consumeHealFailure(): String? {
        val message = _healFailure.value
        _healFailure.value = null
        return message
    }

    /** Group whose chat page is on screen right now, if any. */
    @Volatile
    var openGroupId: String? = null
        private set

    private val pubKeyCache = ConcurrentHashMap<String, ByteArray>()
    private val plainCache = ConcurrentHashMap<String, String>()
    private val pendingImageBytes = ConcurrentHashMap<String, ByteArray>()
    private val pendingVoiceBytes = ConcurrentHashMap<String, ByteArray>()
    private val pendingVideoBytes = ConcurrentHashMap<String, ByteArray>()
    private val pendingVideoThumbBytes = ConcurrentHashMap<String, ByteArray>()
    private val membersCache = ConcurrentHashMap<String, List<GroupMemberRow>>()

    /**
     * §172.3: bot member ids per group, refreshed by
     * [loadMembers] through txbot_group_bots (schema-v32).
     * Empty while the server has not run v32 — the marker
     * honestly does not show instead of guessing.
     */
    private val _botMemberIds =
        MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    val botMemberIds: StateFlow<Map<String, Set<String>>> = _botMemberIds

    /** Bot member ids of [groupId] from the latest member load (§172.3). */
    fun botMembersOf(groupId: String): Set<String> =
        _botMemberIds.value[groupId] ?: emptySet()

    /** §172.2: one pending-key rotation at a time, across groups. */
    private val rotationMutex = Mutex()

    @Volatile
    private var syncStartedFor: String? = null

    /** The startSync launch, so [stopSync] can cancel it (audit D1). */
    private var syncJob: Job? = null

    /** Realtime collect jobs, tracked for [stopSync] (audit D1). */
    private val realtimeJobs = mutableListOf<Job>()

    /** The group inbox channel, kept so [stopSync] can remove it. */
    private var inboxChannel: RealtimeChannel? = null

    private val outboxMutex = Mutex()

    /** §168 F1: group twin of the 1:1 retry guard — one retry per row at a time. */
    private val retryInFlight =
        java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** §173.4: group twin of the 1:1 already-rang set. */
    private val alertedIds = com.tuxunchat.android.util.AlertedIds()

    /**
     * Why the most recent group send failed (§62 F7): the group
     * twin of ChatRepository's lastSendFailure, classified by the
     * same [SendFailureLogic] so the outbox flush can tell a
     * permanent rejection (skippable for the round) from a dead
     * network (stop the round). Null after a successful send.
     */
    @Volatile
    var lastSendFailureKind: SendFailureKind? = null
        private set

    init {
        scope.launch {
            store.messages.collect { recomputeUnread() }
        }
        scope.launch {
            store.lastReadMs.collect { recomputeUnread() }
        }
        scope.launch {
            store.convStates.collect { recomputeUnread() }
        }
        // §147 F2b: a data row is recognised after the merge (the
        // decrypt pass records it), so the badge must re-derive
        // when the set grows — otherwise a vote's +1 would sit
        // until the next message or watermark change.
        scope.launch {
            store.dataRowIds.collect { recomputeUnread() }
        }
    }

    private fun recomputeUnread() {
        val me = myId()
        // The nav badge leaves muted groups out (§11.4), same as peers.
        _totalGroupUnread.value = if (me == null) {
            0
        } else {
            // §147 F2b: poll votes / chain rows / group edits are not
            // new messages.
            GroupLogic.totalGroupUnreadBadge(
                store.messages.value, me, store.lastReadMs.value,
                store.convStates.value, store.dataRowIds.value
            )
        }
    }

    fun myId(): String? = Backend.client?.auth?.currentUserOrNull()?.id

    // ---- public keys ----

    /**
     * A member's public key. Cached after the first fetch; wrap
     * operations pass [forceRefresh] because sealing a group key to
     * a STALE public key locks that member out silently (audit C2).
     */
    suspend fun publicKeyOf(userId: String, forceRefresh: Boolean = false): ByteArray? {
        if (!forceRefresh) pubKeyCache[userId]?.let { return it }
        // §120: the forceRefresh passes straight through to the
        // profile read — sealing to a stale public key locks that
        // member out silently (audit C2).
        val outcome = friends.profileById(userId, forceRefresh = forceRefresh)
        val profile = (outcome as? RepoOutcome.Ok)?.value ?: return pubKeyCache[userId]
        if (profile.publicKey.isBlank()) return pubKeyCache[userId]
        val decoded = try {
            Base64.getDecoder().decode(profile.publicKey)
        } catch (e: IllegalArgumentException) {
            return pubKeyCache[userId]
        }
        if (decoded.size != 32) return pubKeyCache[userId]
        pubKeyCache[userId] = decoded
        return decoded
    }

    // ---- group list & membership ----

    /**
     * Reloads the groups I belong to, then for each of them pulls my
     * wrapped key copies into the local vault and merges recent
     * messages, so the conversation list is complete.
     */
    suspend fun refreshMyGroups(): GroupsOutcome<List<GroupRow>> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        val me = myId() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            val memberRows = client.from("group_members").select {
                filter { eq("user_id", me) }
            }.decodeList<GroupMemberRow>()
            val ids = memberRows.map { it.groupId }.distinct()
            val groups = if (ids.isEmpty()) {
                emptyList()
            } else {
                client.from("groups").select {
                    filter { isIn("id", ids) }
                }.decodeList<GroupRow>()
            }
            // §62 F3: this refresh captured its account at entry;
            // if the binding moved on while the queries were in
            // flight, publishing the old account's group list (and
            // merging its rows into the newly bound store) would
            // leak it into the new account's session — the group
            // collectors take their membership gate from this very
            // list. Abort silently instead: the new account's own
            // startSync refreshes for itself.
            if (!SyncOwnership.isCurrent(me, AccountScope.currentUid)) {
                return GroupsOutcome.Ok(groups)
            }
            _myGroups.value = groups.sortedBy { it.name }
            for (group in groups) {
                if (!SyncOwnership.isCurrent(me, AccountScope.currentUid)) break
                runCatching { ensureMyKeys(group.id) }
                    .onFailure { com.tuxunchat.android.util.AppLog.record("group-keys", it) }
                runCatching { fetchAndMergeMessages(group.id) }
                    .onFailure { com.tuxunchat.android.util.AppLog.record("group-fetch", it) }
            }
            // §72 F3: reconcile the local store against the
            // membership this refresh just proved. The realtime
            // member-delete flow only fires while this device is
            // subscribed; a kick or a dissolution that landed
            // while the app was away left the group's local rows,
            // read watermark, conversation state and keys behind
            // as a zombie — still listed, still counted in the
            // badge. The member query above succeeded, so any
            // locally known group outside its id set is one I no
            // longer belong to: clear it through the same exit
            // as the live path. A failed refresh never reaches
            // here, so nothing is cleared on a guess.
            if (SyncOwnership.isCurrent(me, AccountScope.currentUid)) {
                val knownLocally = store.messages.value.map { it.groupId }.toSet() +
                    store.lastReadMs.value.keys + store.convStates.value.keys
                val stale = GroupLogic.staleLocalGroups(knownLocally, ids.toSet())
                for (staleGroupId in stale) {
                    if (!SyncOwnership.isCurrent(me, AccountScope.currentUid)) break
                    clearLocalGroup(staleGroupId)
                }
            }
            recomputeUnread()
            GroupsOutcome.Ok(groups)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.groups_load_failed))
        }
    }

    fun groupById(groupId: String): GroupRow? = _myGroups.value.firstOrNull { it.id == groupId }

    /**
     * §168 P0: re-read one group row and fold it into the cache.
     * My member row changing server-side (ownership transfer,
     * admin grant/revoke, mute) arrives as a group_members
     * UPDATE, but the owner truth lives on groups.owner_id —
     * the tick alone left the new owner judged by the stale
     * cached owner. Lightweight twin of [refreshMyGroups]: one
     * row, no key/message pull. False when the row cannot be
     * read (the tick still fires; pages re-read members and a
     * later full refresh heals the cache).
     */
    suspend fun refreshGroupRow(groupId: String): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val fresh = try {
            client.from("groups").select {
                filter { eq("id", groupId) }
            }.decodeList<GroupRow>().firstOrNull()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            com.tuxunchat.android.util.AppLog.record("group-row", e)
            null
        } ?: return false
        if (!SyncOwnership.isCurrent(me, AccountScope.currentUid)) return false
        _myGroups.value = GroupLogic.mergeRefreshedGroup(_myGroups.value, fresh)
        return true
    }

    suspend fun loadMembers(groupId: String): GroupsOutcome<List<GroupMemberRow>> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        return try {
            val rows = client.from("group_members").select {
                filter { eq("group_id", groupId) }
            }.decodeList<GroupMemberRow>()
            membersCache[groupId] = rows
            // §172.3: one batched txbot_group_bots call feeds
            // the bot markers. Best-effort: while schema-v32
            // has not run the RPC is missing and the marker set
            // simply stays as it was (empty at first) — no
            // error spam on a page that otherwise loaded fine.
            refreshBotMembers(groupId)
            GroupsOutcome.Ok(rows)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.group_members_load_failed))
        }
    }

    fun cachedMembers(groupId: String): List<GroupMemberRow>? = membersCache[groupId]

    /**
     * §172.3: re-reads which members of [groupId] are
     * registered bots (txbot_group_bots, schema-v32) into
     * [botMemberIds]. A failed call keeps the previous set —
     * a missing RPC (v32 not run yet) must not blank markers
     * that were already proven, and at first load the set is
     * empty, which is the honest pre-v32 state.
     */
    private suspend fun refreshBotMembers(groupId: String) {
        val client = Backend.client ?: return
        val ids = try {
            val response = client.postgrest.rpc(
                "txbot_group_bots",
                GroupRpcParams.txbotGroupBots(groupId)
            )
            response.decodeAsOrNull<List<String>>()
                ?: (kotlinx.serialization.json.Json
                    .parseToJsonElement(response.data) as? JsonArray)
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
        } catch (e: Exception) {
            null
        } ?: return
        _botMemberIds.value = _botMemberIds.value + (groupId to ids.toSet())
    }

    /**
     * §172.3: is [userId] a registered bot (txbot_is_bot,
     * schema-v32)? Boolean only, no owner revealed. False on
     * any failure — while v32 has not run, no bot-join notice
     * is posted and nothing pretends otherwise.
     */
    suspend fun isBot(userId: String): Boolean {
        val client = Backend.client ?: return false
        return try {
            val response = client.postgrest.rpc(
                "txbot_is_bot",
                GroupRpcParams.txbotIsBot(userId)
            )
            response.decodeAsOrNull<Boolean>()
                ?: (response.data.trim() == "true")
        } catch (e: Exception) {
            false
        }
    }

    /**
     * §172.3: posts the bot-join informed-consent system line
     * through the same sealed-envelope road as the mute line
     * ([postMuteNotice]). Best-effort: the invite already
     * landed, a failed line never overturns it.
     */
    suspend fun postBotJoinNotice(groupId: String, botName: String): Boolean =
        sendGroupEnvelope(groupId, TextEnvelope.encodeBotJoin(botName))

    /**
     * §172.3: after [userIds] just joined [groupId] through
     * this device (direct invite, group creation, or an
     * approved join application), post one bot-join line per
     * new member who is a registered bot. The name snapshot
     * comes from the profile; a profile that will not load
     * still gets its line with a blank name (the renderer
     * falls back to the bot badge word).
     */
    private suspend fun postBotJoinNotices(
        groupId: String,
        userIds: List<String>
    ) {
        for (userId in userIds) {
            runCatching {
                if (isBot(userId)) {
                    val name = (friends.profileById(userId)
                        as? RepoOutcome.Ok)?.value?.shownName ?: ""
                    postBotJoinNotice(groupId, name)
                }
            }
        }
    }

    /**
     * Every group [peerId] belongs to, as one batched query (§37.2)
     * — the common-groups assembly never fans out per group.
     */
    suspend fun peerGroupIds(peerId: String): GroupsOutcome<Set<String>> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        return try {
            val rows = client.from("group_members").select {
                filter { eq("user_id", peerId) }
            }.decodeList<GroupMemberRow>()
            GroupsOutcome.Ok(rows.map { it.groupId }.toSet())
        } catch (e: Exception) {
            classify(e, Str.get(R.string.groups_load_failed))
        }
    }

    /**
     * The groups I share with [peerId] (§37.2): my group list comes
     * from the in-memory state (refreshed once when it was never
     * loaded), the peer's membership and the shared groups' member
     * rows are ONE batched query each — the request count never
     * grows with the number of groups.
     */
    suspend fun commonGroupsWith(peerId: String): GroupsOutcome<List<GroupLogic.CommonGroup>> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        myId() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            if (_myGroups.value.isEmpty()) {
                val refreshed = refreshMyGroups()
                if (refreshed !is GroupsOutcome.Ok) return refreshed.mapCommonFailure()
            }
            val mine = _myGroups.value
            if (mine.isEmpty()) return GroupsOutcome.Ok(emptyList())
            val peerIds = when (val outcome = peerGroupIds(peerId)) {
                is GroupsOutcome.Ok -> outcome.value
                else -> return outcome.mapCommonFailure()
            }
            val sharedIds = mine.map { it.id }.filter { it in peerIds }.take(100)
            if (sharedIds.isEmpty()) return GroupsOutcome.Ok(emptyList())
            val memberRows = client.from("group_members").select {
                filter { isIn("group_id", sharedIds) }
            }.decodeList<GroupMemberRow>()
            GroupsOutcome.Ok(GroupLogic.commonGroups(mine, peerIds, memberRows))
        } catch (e: Exception) {
            classify(e, Str.get(R.string.groups_load_failed))
        }
    }

    /** Narrows a failed groups outcome to the common-groups result type. */
    private fun GroupsOutcome<*>.mapCommonFailure(): GroupsOutcome<List<GroupLogic.CommonGroup>> =
        when (this) {
            is GroupsOutcome.Failed -> GroupsOutcome.Failed(message)
            GroupsOutcome.NotConfigured -> GroupsOutcome.NotConfigured
            GroupsOutcome.NeedsUpgrade -> GroupsOutcome.NeedsUpgrade
            is GroupsOutcome.Ok -> GroupsOutcome.Ok(emptyList())
        }

    // ---- keys: fetch mine, unwrap, heal gaps ----

    /**
     * Key rows of one group. [userId] narrows the read server-side
     * (§46 F3): [ensureMyKeys] only ever uses my own rows, and in a
     * large group the unfiltered read pulls every member's copy of
     * every version just to drop all but a few client-side. Callers
     * that genuinely need the whole set (heal / version discovery)
     * keep passing null.
     */
    private suspend fun loadKeyRows(groupId: String, userId: String? = null): List<GroupKeyRow> {
        val client = Backend.client ?: return emptyList()
        return try {
            client.from("group_keys").select {
                filter {
                    eq("group_id", groupId)
                    if (userId != null) eq("user_id", userId)
                }
            }.decodeList<GroupKeyRow>()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            // §173.3: a failed read must not masquerade as
            // "no key rows" for heal/ensure decisions.
            com.tuxunchat.android.util.AppLog.record("group-key-rows", e)
            emptyList()
        }
    }

    /** Unwraps every server copy addressed to me that I have not stored yet. */
    suspend fun ensureMyKeys(groupId: String): Set<Int> {
        val me = myId() ?: return emptySet()
        // §75.3: my current secret first, then every ring secret —
        // copies wrapped for a retired key of mine still open.
        val mySecrets = vault.allPairs().map { it.secretKey }
        if (mySecrets.isEmpty()) return emptySet()
        val held = keyVault.keysFor(groupId).keys.toMutableSet()
        // §46 F3: only my rows are used here — ask the server for
        // just those instead of filtering the group's whole set.
        val rows = loadKeyRows(groupId, me)
        for (row in rows) {
            if (row.keyVersion in held) continue
            var wrapperKey = publicKeyOf(row.wrappedBy) ?: continue
            var key = mySecrets.firstNotNullOfOrNull {
                crypto.unwrapGroupKey(row.wrappedKey, it, wrapperKey)
            }
            if (key == null) {
                // C2: the wrapper may have rotated keys since the
                // cache filled — one fresh fetch before giving up.
                wrapperKey = publicKeyOf(row.wrappedBy, forceRefresh = true) ?: continue
                key = mySecrets.firstNotNullOfOrNull {
                    crypto.unwrapGroupKey(row.wrappedKey, it, wrapperKey)
                } ?: continue
            }
            keyVault.putKey(groupId, row.keyVersion, key)
            held += row.keyVersion
        }
        return held
    }

    /**
     * Self-healing re-wrap: for every key version I hold, any member
     * missing a wrapped copy gets one from me. This covers interrupted
     * group creation, interrupted invites and interrupted rotations.
     *
     * §84.6: the outcome is reported, not swallowed — a failed top-up
     * used to vanish into per-row runCatching, so a member could stay
     * keyless forever with nobody told. The first failure is kept and
     * classified with its step and server code, same as create.
     */
    suspend fun healWraps(groupId: String): GroupsOutcome<Unit> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        val me = myId() ?: return GroupsOutcome.Ok(Unit)
        val mySecret = vault.loadKeyPair()?.secretKey ?: return GroupsOutcome.Ok(Unit)
        val held = ensureMyKeys(groupId)
        if (held.isEmpty()) return GroupsOutcome.Ok(Unit)
        val members = when (val loaded = loadMembers(groupId)) {
            is GroupsOutcome.Ok -> loaded.value
            is GroupsOutcome.Failed -> return GroupsOutcome.Failed(loaded.message)
            GroupsOutcome.NotConfigured -> return GroupsOutcome.NotConfigured
            GroupsOutcome.NeedsUpgrade -> return GroupsOutcome.NeedsUpgrade
        }
        val rows = loadKeyRows(groupId)
        var wrapFailure: Exception? = null
        val inserts = mutableListOf<GroupKeyInsert>()
        for (version in held.sorted()) {
            val key = keyVault.keyFor(groupId, version) ?: continue
            val missing = GroupLogic.membersMissingWrap(
                members.map { it.userId }, rows, version
            )
            for (memberId in missing) {
                val pub = publicKeyOf(memberId, forceRefresh = true) ?: continue
                val wrapped = try {
                    crypto.wrapGroupKey(key, mySecret, pub)
                } catch (e: Exception) {
                    // §173.3: same rule as the insert loop below —
                    // remember and report, never silently skip a
                    // member who stays keyless.
                    if (wrapFailure == null) wrapFailure = e
                    continue
                }
                inserts += GroupKeyInsert(
                    groupId = groupId,
                    userId = memberId,
                    keyVersion = version,
                    wrappedKey = wrapped,
                    wrappedBy = me
                )
            }
        }
        // Audit D4: insert row by row. The batch form was all-or-
        // nothing — one row conflicting with an existing copy (a
        // racing peer healing the same gap) failed the whole batch,
        // and the members who still lacked a copy stayed keyless
        // until the next heal pass. Per-row, a conflict costs only
        // that row; the next heal pass tops up whatever is left.
        // §84.6: per-row still, but the first failure is remembered
        // and reported instead of dropped.
        var firstFailure: Exception? = null
        for (row in inserts) {
            try {
                client.from("group_keys").insert(row)
            } catch (e: Exception) {
                if (firstFailure == null) firstFailure = e
            }
        }
        val failure = firstFailure ?: wrapFailure
            ?: return GroupsOutcome.Ok(Unit)
        return classifyHealFailure(failure)
    }

    // ---- create / invite / kick / leave / dissolve / rename ----

    /**
     * Creates a group (§119): the server's
     * create_group_with_members SECURITY DEFINER function
     * (schema-v25) inserts the group row and the member rows
     * in one call — the old two direct inserts died on the
     * group_members RLS policy (the owner's real-device report
     * of 2026-12-03). The wrapped key copies are still written
     * by the client afterwards, exactly as before.
     */
    suspend fun createGroup(memberIds: List<String>): GroupsOutcome<String> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        val me = myId() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_session_lost))
        val keys = vault.loadKeyPair() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_no_local_key))
        val invitees = memberIds.filter { it != me }.distinct()
        if (invitees.size < 2) return GroupsOutcome.Failed(Str.get(R.string.group_create_min_members))
        val groupKey = crypto.generateGroupKey()
        // §83: remember which leg of the chain we are on, so a
        // failure can say WHERE it stopped as well as why — the
        // generic classify() used to flatten every refusal into
        // a causeless "try again later".
        var step = GroupCreateLogic.Step.CREATE_RPC
        return try {
            val response = client.postgrest.rpc(
                "create_group_with_members",
                GroupCreateRpcParams.createGroup(
                    Str.get(R.string.group_title_default),
                    invitees
                )
            )
            val groupId = response.decodeAsOrNull<String>()
                ?: response.data.trim().trim('"')
            if (groupId.isBlank()) {
                return GroupsOutcome.Failed(
                    Str.get(
                        R.string.group_create_unknown,
                        createStepText(step),
                        GroupCreateLogic.detailOf(null, null)
                    )
                )
            }
            step = GroupCreateLogic.Step.KEY_ROWS
            val memberRows = listOf(
                GroupMemberRow(groupId = groupId, userId = me, role = GroupMemberRow.ROLE_OWNER)
            ) + invitees.map {
                GroupMemberRow(groupId = groupId, userId = it, role = GroupMemberRow.ROLE_MEMBER)
            }
            keyVault.putKey(groupId, 1, groupKey)
            val keyRows = mutableListOf<GroupKeyInsert>()
            for (memberId in memberRows.map { it.userId }) {
                val pub = if (memberId == me) {
                    keys.publicKey
                } else {
                    publicKeyOf(memberId, forceRefresh = true)
                } ?: continue
                keyRows += GroupKeyInsert(
                    groupId = groupId,
                    userId = memberId,
                    keyVersion = 1,
                    wrappedKey = crypto.wrapGroupKey(groupKey, keys.secretKey, pub),
                    wrappedBy = me
                )
            }
            if (keyRows.isNotEmpty()) {
                client.from("group_keys").insert(keyRows)
            }
            membersCache[groupId] = memberRows
            refreshMyGroups()
            // §172.3: a bot brought in at creation gets the
            // same informed-consent line as an invited one.
            postBotJoinNotices(groupId, invitees)
            GroupsOutcome.Ok(groupId)
        } catch (e: Exception) {
            classifyCreateFailure(e, step)
        }
    }

    /**
     * §83: create failures get the full classification — the
     * shared [WriteErrorLogic] kind, the leg of the chain from
     * [GroupCreateLogic], and the server's error code whenever
     * there is one. REFUSED in particular must never again
     * collapse into the bare fallback: a refusal is the server
     * stating a fact about the data (a member id that dangles,
     * a policy that says no), and retrying cannot change it.
     */
    private fun classifyCreateFailure(
        e: Exception,
        step: GroupCreateLogic.Step
    ): GroupsOutcome<String> = classifyGroupWriteFailure(
        e,
        createStepText(step),
        R.string.group_create_refused,
        R.string.group_create_unknown
    )

    /**
     * §84.6: the one classifier for every group WRITE chain —
     * create (§83) first, now invite / kick / heal too. Same five
     * kinds, same rule that REFUSED and UNKNOWN carry the step
     * name and the server's error code; only the lead-in wording
     * differs per operation.
     */
    private fun <T> classifyGroupWriteFailure(
        e: Exception,
        stepText: String,
        refusedRes: Int,
        unknownRes: Int
    ): GroupsOutcome<T> {
        // §173.3: one trace for every group write failure.
        com.tuxunchat.android.util.AppLog.record("group-write", e)
        val rest = e as? RestException
        val code = rest?.error
        val text = ((rest?.description ?: e.message) ?: "")
        val kind = WriteErrorLogic.kind(code, text, NetErrorLogic.isNetworkError(e))
        return when (GroupCreateLogic.explanationOf(kind)) {
            GroupCreateLogic.Explanation.PERMISSION ->
                GroupsOutcome.Failed(Str.get(R.string.write_permission_denied))
            GroupCreateLogic.Explanation.NEEDS_UPGRADE -> GroupsOutcome.NeedsUpgrade
            GroupCreateLogic.Explanation.NETWORK ->
                GroupsOutcome.Failed(Str.get(R.string.common_network_error))
            GroupCreateLogic.Explanation.REFUSED ->
                GroupsOutcome.Failed(
                    Str.get(
                        refusedRes,
                        stepText,
                        GroupCreateLogic.detailOf(code, text)
                    )
                )
            GroupCreateLogic.Explanation.UNKNOWN ->
                GroupsOutcome.Failed(
                    Str.get(
                        unknownRes,
                        stepText,
                        GroupCreateLogic.detailOf(code, e.message)
                    )
                )
        }
    }

    private fun classifyInviteFailure(
        e: Exception,
        step: GroupCreateLogic.InviteStep
    ): GroupsOutcome<Unit> {
        // §172.1: the owner blocked bots from joining — name
        // that fact, not the generic refused line.
        val text = ((e as? RestException)?.description ?: e.message) ?: ""
        if (GroupCreateLogic.isBotJoinBlocked(text)) {
            return GroupsOutcome.Failed(
                Str.get(R.string.group_bot_join_blocked_notice)
            )
        }
        return classifyGroupWriteFailure(
            e,
            inviteStepText(step),
            R.string.group_invite_refused,
            R.string.group_invite_unknown
        )
    }

    private fun classifyKickFailure(
        e: Exception,
        step: GroupCreateLogic.KickStep
    ): GroupsOutcome<Unit> = classifyGroupWriteFailure(
        e,
        kickStepText(step),
        R.string.group_kick_refused,
        R.string.group_kick_unknown
    )

    private fun classifyHealFailure(e: Exception): GroupsOutcome<Unit> =
        classifyGroupWriteFailure(
            e,
            healStepText(GroupCreateLogic.HealStep.KEY_ROWS),
            R.string.group_heal_refused,
            R.string.group_heal_unknown
        )

    private fun createStepText(step: GroupCreateLogic.Step): String = when (step) {
        GroupCreateLogic.Step.CREATE_RPC -> Str.get(R.string.group_create_step_rpc)
        GroupCreateLogic.Step.KEY_ROWS -> Str.get(R.string.group_create_step_keys)
    }

    private fun inviteStepText(step: GroupCreateLogic.InviteStep): String = when (step) {
        GroupCreateLogic.InviteStep.MEMBER_ROWS -> Str.get(R.string.group_write_step_members)
        GroupCreateLogic.InviteStep.KEY_ROWS -> Str.get(R.string.group_write_step_keys)
    }

    private fun kickStepText(step: GroupCreateLogic.KickStep): String = when (step) {
        GroupCreateLogic.KickStep.REMOVE_MEMBER -> Str.get(R.string.group_write_step_remove)
        GroupCreateLogic.KickStep.ROTATE_KEYS -> Str.get(R.string.group_write_step_rotate)
    }

    private fun healStepText(step: GroupCreateLogic.HealStep): String = when (step) {
        GroupCreateLogic.HealStep.KEY_ROWS -> Str.get(R.string.group_write_step_keys)
    }

    /**
     * Invites friends into a group I belong to: member rows first,
     * then a wrapped copy of EVERY key version I hold for each new
     * member, so they can read the full history (design card §10).
     */
    suspend fun inviteMembers(groupId: String, newMemberIds: List<String>): GroupsOutcome<Unit> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        val me = myId() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_session_lost))
        val mySecret = vault.loadKeyPair()?.secretKey
            ?: return GroupsOutcome.Failed(Str.get(R.string.repo_no_local_key))
        val members = (loadMembers(groupId) as? GroupsOutcome.Ok)?.value
            ?: return GroupsOutcome.Failed(Str.get(R.string.group_members_load_failed))
        if (!GroupLogic.canInvite(members, me)) {
            return GroupsOutcome.Failed(Str.get(R.string.group_not_member_anymore))
        }
        val fresh = newMemberIds.filter { id -> members.none { it.userId == id } }
        if (fresh.isEmpty()) return GroupsOutcome.Ok(Unit)
        // §84.6: step tracking, same as create (§83) — an invite
        // failure names its leg and the server code.
        var step = GroupCreateLogic.InviteStep.MEMBER_ROWS
        return try {
            client.from("group_members").insert(
                fresh.map {
                    GroupMemberInsert(
                        groupId = groupId, userId = it, role = GroupMemberRow.ROLE_MEMBER
                    )
                }
            )
            step = GroupCreateLogic.InviteStep.KEY_ROWS
            val held = ensureMyKeys(groupId)
            val keyRows = mutableListOf<GroupKeyInsert>()
            for (version in GroupLogic.versionsToWrapForNewMember(held)) {
                val key = keyVault.keyFor(groupId, version) ?: continue
                for (memberId in fresh) {
                    val pub = publicKeyOf(memberId, forceRefresh = true) ?: continue
                    keyRows += GroupKeyInsert(
                        groupId = groupId,
                        userId = memberId,
                        keyVersion = version,
                        wrappedKey = crypto.wrapGroupKey(key, mySecret, pub),
                        wrappedBy = me
                    )
                }
            }
            if (keyRows.isNotEmpty()) {
                client.from("group_keys").insert(keyRows)
            }
            loadMembers(groupId)
            // §172.3: bot-join informed-consent lines for any
            // new member who is a registered bot (best-effort,
            // never overturns the invite).
            postBotJoinNotices(groupId, fresh)
            GroupsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classifyInviteFailure(e, step)
        }
    }

    // ---- invite links & join requests (§92) ----

    /**
     * The group's current invite link, minting one when there is
     * none. The token is the whole secret: the link text is just
     * the `tuxunchat://group/<token>` wrapper around it, and the
     * server never sees a group key through this path (§92.0).
     */
    suspend fun loadInviteLink(
        groupId: String,
        regenerate: Boolean = false
    ): GroupsOutcome<GroupInviteLink> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        myId() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            val obj = parseRpcObject(
                client.postgrest.rpc(
                    "group_invite_link",
                    GroupInviteRpcParams.inviteLink(groupId, regenerate)
                )
            ) ?: return GroupsOutcome.Failed(
                Str.get(R.string.group_invite_link_failed)
            )
            val token = obj.text("token").orEmpty()
            if (token.isBlank()) {
                return GroupsOutcome.Failed(
                    Str.get(R.string.group_invite_link_failed)
                )
            }
            GroupsOutcome.Ok(
                GroupInviteLink(token = token, createdAt = obj.text("created_at"))
            )
        } catch (e: Exception) {
            classifyInviteLinkFailure(e)
        }
    }

    /**
     * What a link opener may know about the group (§92.2). A
     * null value is NOT an error: the preview function answers
     * JSON null for an unknown or regenerated-away token, and
     * the page turns that into "this link is wrong or expired".
     */
    suspend fun previewInvite(token: String): GroupsOutcome<GroupInvitePreview?> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        return try {
            val obj = parseRpcObject(
                client.postgrest.rpc(
                    "group_invite_preview",
                    GroupInviteRpcParams.invitePreview(token)
                )
            ) ?: return GroupsOutcome.Ok(null)
            GroupsOutcome.Ok(
                GroupInvitePreview(
                    groupId = obj.text("group_id").orEmpty(),
                    name = obj.text("name").orEmpty(),
                    memberCount = obj.int("member_count") ?: 0,
                    ownerName = obj.text("owner_name").orEmpty(),
                    isMember = obj.text("is_member") == "true",
                    myStatus = obj.text("my_status")
                )
            )
        } catch (e: Exception) {
            classify(e, Str.get(R.string.group_invite_preview_failed))
        }
    }

    /**
     * Applies to join through a link. Returns the server's
     * status word: pending (now waiting), member (already in),
     * or the revived pending after a rejected application.
     */
    suspend fun applyToJoin(token: String): GroupsOutcome<String> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        myId() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            val obj = parseRpcObject(
                client.postgrest.rpc(
                    "group_join_apply",
                    GroupInviteRpcParams.joinApply(token)
                )
            ) ?: return GroupsOutcome.Failed(
                Str.get(R.string.group_join_apply_failed)
            )
            GroupsOutcome.Ok(obj.text("status") ?: GroupJoinRequest.STATUS_PENDING)
        } catch (e: Exception) {
            classifyJoinApplyFailure(e)
        }
    }

    /**
     * The group's join requests, oldest first. The caller only
     * calls this when it may review them — the server only lets
     * the applicant themselves or the owner/admin read the rows,
     * so a plain member asking anyway would get an empty list.
     */
    suspend fun loadJoinRequests(groupId: String): GroupsOutcome<List<GroupJoinRequest>> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        return try {
            val rows = client.from("group_join_requests").select {
                filter { eq("group_id", groupId) }
                order("created_at", Order.ASCENDING)
            }.decodeList<GroupJoinRequest>()
            GroupsOutcome.Ok(rows)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.group_join_requests_failed))
        }
    }

    /** The outcome of one approve/reject tap (§92.4). */
    data class JoinDecideResult(
        val groupId: String,
        val userId: String,
        val status: String,
        /** False when the member row landed but the key wrap did not. */
        val keysReady: Boolean
    )

    /**
     * Approves or rejects one application. The server only adds
     * the member row — the wrapped key copies still come from
     * this device, through the existing self-heal ([healWraps]):
     * the new member is missing every version, so the heal tops
     * them all up. A failed heal does NOT undo the approval
     * (the member row is already in); it is reported once
     * through the shared [_healFailure] channel and retried the
     * next time the group opens.
     */
    suspend fun decideJoinRequest(
        requestId: String,
        approve: Boolean
    ): GroupsOutcome<JoinDecideResult> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        myId() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            val obj = parseRpcObject(
                client.postgrest.rpc(
                    "group_join_decide",
                    GroupInviteRpcParams.joinDecide(requestId, approve)
                )
            ) ?: return GroupsOutcome.Failed(
                Str.get(R.string.group_invite_decide_failed)
            )
            val groupId = obj.text("group_id").orEmpty()
            val userId = obj.text("user_id").orEmpty()
            val status = obj.text("status").orEmpty()
            if (groupId.isBlank() || status.isBlank()) {
                return GroupsOutcome.Failed(
                    Str.get(R.string.group_invite_decide_failed)
                )
            }
            var keysReady = true
            if (approve && status == GroupJoinRequest.STATUS_APPROVED) {
                // §172.3: an approved bot gets its join line
                // from the approver, same as a direct invite.
                if (userId.isNotBlank()) {
                    postBotJoinNotices(groupId, listOf(userId))
                }
                when (val healed = healWraps(groupId)) {
                    is GroupsOutcome.Ok -> keysReady = true
                    is GroupsOutcome.Failed -> {
                        keysReady = false
                        _healFailure.value = healed.message
                    }
                    GroupsOutcome.NotConfigured,
                    GroupsOutcome.NeedsUpgrade -> keysReady = false
                }
            }
            // §93.3: the decision changed the pending list — the
            // manage-page badge updates without waiting for the
            // realtime echo (or for the next page open).
            bumpJoinRequestsChanged()
            GroupsOutcome.Ok(JoinDecideResult(groupId, userId, status, keysReady))
        } catch (e: Exception) {
            classifyJoinDecideFailure(e)
        }
    }

    private fun classifyInviteLinkFailure(e: Exception): GroupsOutcome<GroupInviteLink> =
        classifyGroupWriteFailure(
            e,
            Str.get(R.string.group_invite_step_link),
            R.string.group_invite_refused,
            R.string.group_invite_unknown
        )

    private fun classifyJoinApplyFailure(e: Exception): GroupsOutcome<String> =
        classifyGroupWriteFailure(
            e,
            Str.get(R.string.group_invite_step_apply),
            R.string.group_invite_refused,
            R.string.group_invite_unknown
        )

    private fun classifyJoinDecideFailure(
        e: Exception
    ): GroupsOutcome<JoinDecideResult> {
        // §172.1: approving a bot into a bot-blocked group
        // hits the same join guard as a direct invite.
        val text = ((e as? RestException)?.description ?: e.message) ?: ""
        if (GroupCreateLogic.isBotJoinBlocked(text)) {
            return GroupsOutcome.Failed(
                Str.get(R.string.group_bot_join_blocked_notice)
            )
        }
        return classifyGroupWriteFailure(
            e,
            Str.get(R.string.group_invite_step_review),
            R.string.group_invite_refused,
            R.string.group_invite_unknown
        )
    }

    /**
     * Decodes a security-definer RPC's jsonb answer (same shape
     * as TcpayRepository.parseObject). A JSON null decodes to
     * null — the preview function uses exactly that to say
     * "unknown or expired link".
     */
    private fun parseRpcObject(
        result: io.github.jan.supabase.postgrest.result.PostgrestResult
    ): JsonObject? =
        result.decodeAsOrNull<JsonObject>()
            ?: runCatching {
                kotlinx.serialization.json.Json.parseToJsonElement(result.data)
                    as? JsonObject
            }.getOrNull()

    private fun JsonObject.text(key: String): String? =
        this[key]?.jsonPrimitive?.content?.takeIf { it != "null" }

    private fun JsonObject.int(key: String): Int? =
        this[key]?.jsonPrimitive?.intOrNull

    /** Outcome of one group-key rotation (§172.2 shared road). */
    private data class RotationResult(
        val rotated: Boolean,
        /** Someone remaining got no wrapped copy; a heal pass tops up. */
        val skippedMember: Boolean
    )

    /**
     * Rotates the group key for [remaining] (§172.2: extracted
     * from the kick path so the unbind-kick pending rotation
     * reuses the exact same road). Audit D5/D6: the old order
     * derived the version from a pre-delete local snapshot and
     * put the fresh key into the local vault BEFORE its wrapped
     * copies were inserted — a failed insert (or a version
     * another admin had already used) left this device
     * encrypting with a key nobody else held. Each attempt
     * re-reads the server key rows, derives the next version
     * from server union local, generates a FRESH key, inserts
     * the wrapped copies first and adopts the key locally only
     * once they have landed.
     */
    private suspend fun rotateGroupKey(
        groupId: String,
        remaining: List<GroupMemberRow>,
        me: String,
        mySecret: ByteArray
    ): RotationResult {
        val client = Backend.client ?: return RotationResult(false, false)
        var rotated = false
        var skippedMember = false
        var attempt = 0
        while (!rotated && attempt < 2) {
            attempt++
            val known = GroupLogic.knownVersions(loadKeyRows(groupId)) +
                keyVault.keysFor(groupId).keys
            val newVersion = GroupLogic.nextRotationVersion(known)
            val newKey = crypto.generateGroupKey()
            val keyRows = mutableListOf<GroupKeyInsert>()
            var wrapFailed = false
            for (member in remaining) {
                val pub = publicKeyOf(member.userId, forceRefresh = true)
                if (pub == null) {
                    skippedMember = true
                    continue
                }
                val wrapped = try {
                    crypto.wrapGroupKey(newKey, mySecret, pub)
                } catch (e: Exception) {
                    wrapFailed = true
                    break
                }
                keyRows += GroupKeyInsert(
                    groupId = groupId,
                    userId = member.userId,
                    keyVersion = newVersion,
                    wrappedKey = wrapped,
                    wrappedBy = me
                )
            }
            if (wrapFailed) break
            val inserted = keyRows.isEmpty() || runCatching {
                client.from("group_keys").insert(keyRows)
            }.isSuccess
            if (inserted) {
                keyVault.putKey(groupId, newVersion, newKey)
                rotated = true
            }
        }
        return RotationResult(rotated, skippedMember)
    }

    /**
     * §172.2: if [groupId] carries key_rotation_pending (a bot
     * was unbound/deleted out of it server-side) and I am the
     * owner or an admin, rotate the group key now and clear
     * the flag through group_clear_rotation_pending. Called
     * when the group chat or the manage page opens; plain
     * members are never disturbed. A failed rotation or a
     * failed clear leaves the flag in place for the next
     * entry — never pretend the key rotated. True only when
     * the flag was pending and is now cleared.
     */
    suspend fun maybeRotatePendingKey(groupId: String): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        if (!rotationMutex.tryLock()) return false
        try {
            // Judge by the server row, not a stale cache: the
            // unbind may have landed while this app was open.
            runCatching { refreshGroupRow(groupId) }
            val group = groupById(groupId) ?: return false
            if (!group.keyRotationPending) return false
            val members = (loadMembers(groupId)
                as? GroupsOutcome.Ok)?.value ?: return false
            val myRole = members.firstOrNull { it.userId == me }?.role
            if (myRole != GroupMemberRow.ROLE_OWNER &&
                myRole != GroupMemberRow.ROLE_ADMIN
            ) {
                return false
            }
            val mySecret = vault.loadKeyPair()?.secretKey ?: return false
            val rotation = rotateGroupKey(groupId, members, me, mySecret)
            if (!rotation.rotated) return false
            if (rotation.skippedMember) {
                scope.launch { runCatching { healWraps(groupId) }.onFailure { com.tuxunchat.android.util.AppLog.record("group-heal", it) } }
            }
            val cleared = try {
                client.postgrest.rpc(
                    "group_clear_rotation_pending",
                    GroupRpcParams.clearRotationPending(groupId)
                )
                true
            } catch (e: Exception) {
                false
            }
            if (!cleared) return false
            _myGroups.value = _myGroups.value.map {
                if (it.id == groupId) {
                    it.copy(keyRotationPending = false)
                } else {
                    it
                }
            }
            return true
        } finally {
            rotationMutex.unlock()
        }
    }

    /**
     * Kicks a member (owner, or an admin removing a plain member —
     * §93.2) and rotates the group key: the kicked member keeps
     * only the keys they already had (old history they had seen
     * anyway) and cannot read anything new.
     */
    suspend fun kickMember(groupId: String, targetId: String): GroupsOutcome<Unit> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        val me = myId() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_session_lost))
        val mySecret = vault.loadKeyPair()?.secretKey
            ?: return GroupsOutcome.Failed(Str.get(R.string.repo_no_local_key))
        val group = groupById(groupId) ?: return GroupsOutcome.Failed(Str.get(R.string.group_not_found))
        val members = (loadMembers(groupId) as? GroupsOutcome.Ok)?.value
            ?: return GroupsOutcome.Failed(Str.get(R.string.group_members_load_failed))
        if (!GroupLogic.canKick(group, members, me, targetId)) {
            // §93.2: two honest refusals instead of the old single
            // "only the owner" line, which stopped being true the
            // moment admins gained the kick.
            val myRole = members.firstOrNull { it.userId == me }?.role
            val targetRole = members.firstOrNull { it.userId == targetId }?.role
            return if (myRole == GroupMemberRow.ROLE_ADMIN &&
                targetRole != GroupMemberRow.ROLE_MEMBER
            ) {
                GroupsOutcome.Failed(Str.get(R.string.group_kick_admin_member_only))
            } else {
                GroupsOutcome.Failed(Str.get(R.string.group_kick_no_permission))
            }
        }
        // §84.6: step tracking — a kick failure names whether the
        // removal or the rotation leg died, with the server code.
        var step = GroupCreateLogic.KickStep.REMOVE_MEMBER
        return try {
            client.from("group_members").delete {
                filter {
                    eq("group_id", groupId)
                    eq("user_id", targetId)
                }
            }
            step = GroupCreateLogic.KickStep.ROTATE_KEYS
            runCatching {
                client.from("group_keys").delete {
                    filter {
                        eq("group_id", groupId)
                        eq("user_id", targetId)
                    }
                }
            }.onFailure {
                com.tuxunchat.android.util.AppLog.record("group-kick-keys", it)
            }
            // Rotate: a fresh key for everyone who stays.
            val remaining = members.filter { it.userId != targetId }
            val rotation = rotateGroupKey(groupId, remaining, me, mySecret)
            val rotated = rotation.rotated
            val skippedMember = rotation.skippedMember
            membersCache[groupId] = remaining
            if (!rotated) {
                // The member IS out — the deletes above landed. Only
                // the rotation failed; say so plainly instead of the
                // generic failure. The group keeps working on the
                // previous key version, which everyone remaining
                // still holds, and the next heal pass retries.
                return GroupsOutcome.Failed(
                    com.tuxunchat.android.util.Str.get(
                        com.tuxunchat.android.R.string.group_kick_rotation_pending
                    )
                )
            }
            if (skippedMember) {
                // Someone remaining got no wrapped copy (their
                // public key would not load); a heal pass tops up.
                // §84.6: the kick itself has already reported its
                // own outcome — this top-up stays silent by design.
                scope.launch { runCatching { healWraps(groupId) }.onFailure { com.tuxunchat.android.util.AppLog.record("group-heal", it) } }
            }
            GroupsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classifyKickFailure(e, step)
        }
    }

    /** Leaves a group: server rows for me go, local copies are wiped. No rotation (design card §10). */
    suspend fun leaveGroup(groupId: String): GroupsOutcome<Unit> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        val me = myId() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            client.from("group_members").delete {
                filter {
                    eq("group_id", groupId)
                    eq("user_id", me)
                }
            }
            runCatching {
                client.from("group_keys").delete {
                    filter {
                        eq("group_id", groupId)
                        eq("user_id", me)
                    }
                }
            }.onFailure {
                com.tuxunchat.android.util.AppLog.record("group-leave-keys", it)
            }
            clearLocalGroup(groupId)
            GroupsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.group_leave_failed))
        }
    }

    /** Dissolves a group (owner only): the group row cascades everything away server-side. */
    suspend fun dissolveGroup(groupId: String): GroupsOutcome<Unit> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        myId() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            client.from("groups").delete {
                filter { eq("id", groupId) }
            }
            clearLocalGroup(groupId)
            GroupsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.group_dissolve_failed))
        }
    }

    suspend fun renameGroup(groupId: String, newName: String): GroupsOutcome<Unit> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        return try {
            client.from("groups").update({
                set("name", newName)
            }) {
                filter { eq("id", groupId) }
            }
            _myGroups.value = _myGroups.value.map {
                if (it.id == groupId) it.copy(name = newName) else it
            }
            GroupsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.group_rename_failed))
        }
    }

    /**
     * Sets the group announcement (§17.6). The groups_update policy
     * only lets the owner write the row; members get a classified
     * failure, never a silent no-op.
     */
    suspend fun updateAnnouncement(groupId: String, text: String): GroupsOutcome<Unit> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        // Admins (not the owner) go through the schema-v6 definer RPC;
        // the groups row UPDATE policy itself stays owner-only.
        val me = myId()
        val iAmOwner = me != null &&
            _myGroups.value.firstOrNull { it.id == groupId }?.ownerId == me
        if (!iAmOwner) {
            return try {
                client.postgrest.rpc(
                    "group_set_announcement",
                    GroupRpcParams.announcement(groupId, text.trim())
                )
                val stamp = ChatLogic.nowIso()
                _myGroups.value = _myGroups.value.map {
                    if (it.id == groupId) {
                        it.copy(announcement = text.trim(), announcementAt = stamp)
                    } else {
                        it
                    }
                }
                GroupsOutcome.Ok(Unit)
            } catch (e: Exception) {
                classify(e, Str.get(R.string.group_announcement_failed))
            }
        }
        return try {
            val stamp = ChatLogic.nowIso()
            client.from("groups").update({
                set("announcement", text.trim())
                set("announcement_at", stamp)
            }) {
                filter { eq("id", groupId) }
            }
            _myGroups.value = _myGroups.value.map {
                if (it.id == groupId) {
                    it.copy(announcement = text.trim(), announcementAt = stamp)
                } else {
                    it
                }
            }
            GroupsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.group_announcement_save_failed))
        }
    }

    /**
     * Sets MY in-group nickname (§17.6): one column of my own
     * member row, the only member-row write the schema allows.
     */
    suspend fun setMyGroupNickname(groupId: String, nickname: String): GroupsOutcome<Unit> {
        val client = Backend.client ?: return GroupsOutcome.NotConfigured
        val me = myId() ?: return GroupsOutcome.Failed(Str.get(R.string.repo_session_lost))
        return try {
            client.from("group_members").update({
                set("nickname", nickname.trim())
            }) {
                filter {
                    eq("group_id", groupId)
                    eq("user_id", me)
                }
            }
            membersCache[groupId]?.let { rows ->
                membersCache[groupId] = rows.map {
                    if (it.userId == me) it.copy(nickname = nickname.trim()) else it
                }
            }
            GroupsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.group_nickname_failed))
        }
    }

    // ---- group management (§18.7): schema-v6 SECURITY DEFINER RPCs ----

    /**
     * Why the most recent group-management RPC failed (audit D2):
     * the four operations below used to swallow every error into a
     * bare false, which hid the parameter-name breakage for two
     * years. The manage UI reads this right after a false return
     * and tells the user the actual class of problem.
     */
    @Volatile
    var lastAdminFailure: GroupAdminFailure? = null
        private set

    private fun adminCallFailed(e: Throwable): Boolean {
        com.tuxunchat.android.util.AppLog.record("group-admin", e)
        lastAdminFailure = GroupAdminFailureLogic.classify(
            (e as? io.github.jan.supabase.exceptions.RestException)?.description
                ?: e.message,
            // §68 F1: the shared network ruler (cause-chain walk
            // included) — a bare `e is IOException` missed the
            // SDK-wrapped transport failures and filed them as
            // UNKNOWN instead of NETWORK.
            NetErrorLogic.isNetworkError(e)
        )
        return false
    }

    /** Owner appoints or removes a group admin. True on success. */
    suspend fun setMemberRole(
        groupId: String,
        userId: String,
        role: String
    ): Boolean {
        val client = Backend.client ?: return false
        return try {
            client.postgrest.rpc(
                "group_set_member_role",
                GroupRpcParams.memberRole(groupId, userId, role)
            )
            lastAdminFailure = null
            membersCache[groupId]?.let { rows ->
                membersCache[groupId] = rows.map {
                    if (it.userId == userId) it.copy(role = role) else it
                }
            }
            true
        } catch (e: Exception) {
            adminCallFailed(e)
        }
    }

    /** Mutes ([untilMs] epoch) or unmutes (null) a member. Owner/admin gated server-side. */
    suspend fun setMemberMute(
        groupId: String,
        userId: String,
        untilMs: Long?
    ): Boolean {
        val client = Backend.client ?: return false
        return try {
            client.postgrest.rpc(
                "group_set_member_mute",
                GroupRpcParams.memberMute(groupId, userId, untilMs)
            )
            lastAdminFailure = null
            membersCache[groupId]?.let { rows ->
                membersCache[groupId] = rows.map {
                    if (it.userId == userId) {
                        it.copy(
                            mutedUntil = untilMs?.let { ms ->
                                java.time.Instant.ofEpochMilli(ms).toString()
                            }
                        )
                    } else {
                        it
                    }
                }
            }
            true
        } catch (e: Exception) {
            adminCallFailed(e)
        }
    }

    /**
     * Posts the mute / unmute system line (§97.2) as a sealed
     * group envelope, the same road the burn-set line travels.
     * Best-effort by design: the mute itself already landed via
     * the RPC, so a failed line never overturns it — the caller
     * keeps its "updated" outcome and this returns false quietly.
     * The admin posting it is never muted, and owner/admin may
     * post under all-muted, so only a network failure can stop
     * the line.
     */
    suspend fun postMuteNotice(groupId: String, targetName: String, muted: Boolean): Boolean =
        sendGroupEnvelope(
            groupId,
            if (muted) TextEnvelope.encodeMuteSet(targetName)
            else TextEnvelope.encodeMuteLift(targetName)
        )

    /** Toggles all-member mute (owner/admin). True on success. */
    suspend fun setAllMuted(groupId: String, muted: Boolean): Boolean {
        val client = Backend.client ?: return false
        val ok = try {
            client.postgrest.rpc(
                "group_set_all_muted",
                GroupRpcParams.allMuted(groupId, muted)
            )
            lastAdminFailure = null
            true
        } catch (e: Exception) {
            adminCallFailed(e)
        }
        if (ok) {
            _myGroups.value = _myGroups.value.map {
                if (it.id == groupId) it.copy(allMuted = muted) else it
            }
        }
        return ok
    }

    /**
     * Toggles the owner switch "no AI bots may join" (§172.1,
     * schema-v32 group_set_bot_join_blocked; owner only
     * server-side). True on success; the local cache flips
     * only after the RPC lands, never optimistically. A
     * missing RPC classifies as
     * [GroupAdminFailure.RPC_MISSING] so the manage page can
     * say the server still needs one step.
     */
    suspend fun setBotJoinBlocked(groupId: String, blocked: Boolean): Boolean {
        val client = Backend.client ?: return false
        val ok = try {
            client.postgrest.rpc(
                "group_set_bot_join_blocked",
                GroupRpcParams.botJoinBlocked(groupId, blocked)
            )
            lastAdminFailure = null
            true
        } catch (e: Exception) {
            adminCallFailed(e)
        }
        if (ok) {
            _myGroups.value = _myGroups.value.map {
                if (it.id == groupId) it.copy(botJoinBlocked = blocked) else it
            }
        }
        return ok
    }

    /** Transfers ownership to [userId] (must be a member). True on success. */
    suspend fun transferOwnership(groupId: String, userId: String): Boolean {
        val client = Backend.client ?: return false
        val me = myId()
        val ok = try {
            client.postgrest.rpc(
                "group_transfer_ownership",
                GroupRpcParams.transferOwnership(groupId, userId)
            )
            lastAdminFailure = null
            true
        } catch (e: Exception) {
            adminCallFailed(e)
        }
        if (ok) {
            // Audit D17: swap the owner locally at once — the old
            // code left iAmOwner judging by the stale owner until
            // the next full refresh.
            _myGroups.value = _myGroups.value.map {
                if (it.id == groupId) it.copy(ownerId = userId) else it
            }
            membersCache[groupId]?.let { rows ->
                membersCache[groupId] = rows.map { row ->
                    when (row.userId) {
                        // §93.2: the old owner becomes an ordinary
                        // member after the transfer (schema-v24 §1
                        // redefines the server function the same
                        // way — v6 used to demote them to admin).
                        userId -> row.copy(role = GroupMemberRow.ROLE_OWNER)
                        me -> row.copy(role = GroupMemberRow.ROLE_MEMBER)
                        else -> row
                    }
                }
            }
        }
        return ok
    }

    /** In-group nicknames by user id, from the freshest member load available. */
    suspend fun memberNicknames(groupId: String): Map<String, String> {
        val rows = (loadMembers(groupId) as? GroupsOutcome.Ok)?.value
            ?: membersCache[groupId]
            ?: return emptyMap()
        return rows.mapNotNull { row ->
            row.nickname.trim().takeIf { it.isNotEmpty() }?.let { row.userId to it }
        }.toMap()
    }

    // ---- messages: sync ----

    fun startSync() {
        val client = Backend.client ?: return
        val me = myId() ?: return
        if (syncStartedFor == me) return
        syncStartedFor = me
        syncJob = scope.launch {
            runCatching { refreshMyGroups() }
                .onFailure { com.tuxunchat.android.util.AppLog.record("group-sync", it) }
            // A subscription failure degrades to pull-only; it must
            // never escape this launch (§27.2) — but §173.3 the
            // degradation itself leaves a trace.
            runCatching { subscribeRealtime(client, me) }
                .onFailure { com.tuxunchat.android.util.AppLog.record("group-realtime", it) }
            runCatching { flushOutbox() }
                .onFailure { com.tuxunchat.android.util.AppLog.record("group-outbox", it) }
        }
    }

    /**
     * Drops every piece of in-memory state this repository holds
     * for the outgoing account (audit D1/D19, design card §32.4):
     * the group list and unread total, member snapshots, public-key
     * and plaintext caches, pending attachment bytes, sender names
     * and the open-group pointer. Subscriptions are NOT touched
     * here — they live for the process (§27.2) and their collectors
     * gate on the group list, which this reset empties. Called by
     * the app container on every account bind, BEFORE the new
     * account's stores are bound.
     */
    fun resetSessionState() {
        _myGroups.value = emptyList()
        _totalGroupUnread.value = 0
        openGroupId = null
        pubKeyCache.clear()
        plainCache.clear()
        pendingImageBytes.clear()
        pendingVoiceBytes.clear()
        pendingVideoBytes.clear()
        pendingVideoThumbBytes.clear()
        membersCache.clear()
        _botMemberIds.value = emptyMap()
        senderNames.clear()
        lastAdminFailure = null
        lastSendFailureKind = null
    }

    /**
     * Stops every sync owned by the current account (audit D1):
     * the sync job and collect jobs are cancelled, the channel is
     * unsubscribed AND removed, the subscription registration is
     * released so the same account can subscribe afresh when it
     * returns, and the in-memory state is dropped via
     * [resetSessionState]. Mirrors the one-to-one repository.
     */
    fun stopSync() {
        val stoppedFor = syncStartedFor
        syncStartedFor = null
        syncJob?.cancel()
        syncJob = null
        synchronized(realtimeJobs) {
            realtimeJobs.forEach { it.cancel() }
            realtimeJobs.clear()
        }
        val channel = inboxChannel
        inboxChannel = null
        if (stoppedFor != null) {
            subscriptionRegistry.unregister(stoppedFor)
        }
        if (channel != null) {
            scope.launch {
                runCatching { channel.unsubscribe() }
                runCatching {
                    Backend.client?.realtime?.removeChannel(channel)
                }
            }
        }
        resetSessionState()
    }

    /**
     * Catch-up after a (re)connection (§23.2): the one-to-one
     * side's reconnect supervisor calls this through the app
     * container. Refreshes the group list (membership may have
     * changed while offline) and flushes the group outbox; message
     * history itself keeps flowing through the channel and the
     * open-group pulls, as before.
     */
    suspend fun catchUpAfterReconnect() {
        runCatching { refreshMyGroups() }
        runCatching { flushOutbox() }
    }

    /**
     * Group twin of the one-to-one outbox flush (§23.2): re-sends
     * this account's failed group rows, oldest first, through the
     * existing [retrySend] — client-generated ids plus the landed
     * re-check inside insertGroupMessage keep a re-send from ever
     * duplicating a row. Same guards: only my own rows, stop at
     * the round's first failure, stop if the account changes —
     * with the same §62 F7 exception as the one-to-one side: a
     * permanently rejected row is skipped for the round, its
     * group with it, instead of starving the rows behind it.
     */
    suspend fun flushOutbox() {
        val me = myId() ?: return
        if (AccountScope.currentUid != me) return
        if (!outboxMutex.tryLock()) return
        try {
            val candidates = store.messages.value
                .filter { it.failed && !it.pending && it.senderId == me }
                .map { OutboxLogic.Entry(it.id, it.senderId, it.createdMs) }
            // §62 F7: groups whose row failed permanently this
            // round — their later rows wait for the next round
            // rather than jumping the dead one.
            val blockedGroups = mutableSetOf<String>()
            for (entry in OutboxLogic.pickRetryable(candidates, me)) {
                if (AccountScope.currentUid != me || myId() != me) break
                val row = store.messages.value.firstOrNull { it.id == entry.id }
                    ?: continue
                if (!row.failed || row.pending) continue
                if (row.groupId in blockedGroups) continue
                val sent = runCatching { retrySend(row) }.getOrDefault(false)
                if (!sent) {
                    if (OutboxLogic.maySkipFailedRow(lastSendFailureKind)) {
                        blockedGroups += row.groupId
                        continue
                    }
                    break
                }
                delay(OutboxLogic.BETWEEN_SENDS_MS)
            }
        } finally {
            outboxMutex.unlock()
        }
    }

    /** Accounts this process already holds live subscriptions for (§27.2). */
    private val subscriptionRegistry =
        com.tuxunchat.android.util.SubscriptionRegistry()

    private suspend fun subscribeRealtime(
        client: io.github.jan.supabase.SupabaseClient,
        me: String
    ) {
        // Idempotent per account (§27.2): a joined channel refuses
        // postgresChangeFlow, so an account that is already
        // subscribed is never subscribed twice. The collectors
        // filter by group membership and current account, so a
        // reused subscription is safe.
        if (!subscriptionRegistry.register(me)) return
        try {
            subscribeRealtimeFresh(client, me)
        } catch (e: Exception) {
            subscriptionRegistry.unregister(me)
            throw e
        }
    }

    private suspend fun subscribeRealtimeFresh(
        client: io.github.jan.supabase.SupabaseClient,
        me: String
    ) {
        runCatching { client.realtime.connect() }
            .onFailure { com.tuxunchat.android.util.AppLog.record("group-realtime", it) }
        val channel = client.channel("group-inbox-$me")
        // §173.1: deliberately NO group_id filter on the two
        // group_messages flows. One channel serves every group
        // I am in; a single group_id EQ filter would drop the
        // other groups' unread/notify/recall events. This is
        // not a whole-table broadcast: the RLS select policy
        // (schema-v3, is_group_member) limits realtime
        // delivery to my groups, the collectors gate on the
        // cached membership again, and catch-up pulls
        // (startSync/reconnect/openGroup) cover anything a
        // dropped socket missed. Do not "optimize" a filter in.
        val messageInserts = channel.postgresChangeFlow<PostgresAction.Insert>("public") {
            table = "group_messages"
        }
        // Recalls arrive as UPDATEs (§17.6); merge them like inserts.
        val messageUpdates = channel.postgresChangeFlow<PostgresAction.Update>("public") {
            table = "group_messages"
        }
        val memberInserts = channel.postgresChangeFlow<PostgresAction.Insert>("public") {
            table = "group_members"
            filter("user_id", FilterOperator.EQ, me)
        }
        // Audit D14: my member row disappearing server-side means I
        // was kicked (or the group was dissolved under me). Without
        // this flow the group stayed in my list, holding keys for a
        // group I no longer belong to, until a manual refresh.
        val memberDeletes = channel.postgresChangeFlow<PostgresAction.Delete>("public") {
            table = "group_members"
            filter("user_id", FilterOperator.EQ, me)
        }
        // §97.4: my own member row changed — a mute or unmute
        // landed on me (or my role moved). INSERT/DELETE already
        // cover joining and leaving; UPDATE is the missing leg.
        // group_members is already in the realtime publication
        // (the INSERT/DELETE flows and audit D14 depend on it),
        // so no schema change is needed for this flow.
        val memberUpdates = channel.postgresChangeFlow<PostgresAction.Update>("public") {
            table = "group_members"
            filter("user_id", FilterOperator.EQ, me)
        }
        // §93.3: join applications — inserts (a new application)
        // and updates (approved/rejected elsewhere) on the groups
        // I may review. RLS only delivers rows I can read
        // (owner/admin of that group, or my own application), and
        // the screens re-check canReview on every reload, so an
        // extra bump is at most one light re-read. The table must
        // be in the supabase_realtime publication (schema-v24 §3);
        // until then the tick simply never fires and the in-page
        // 20 s poll (§93.4) carries the refresh.
        val joinRequestInserts = channel.postgresChangeFlow<PostgresAction.Insert>("public") {
            table = "group_join_requests"
        }
        val joinRequestUpdates = channel.postgresChangeFlow<PostgresAction.Update>("public") {
            table = "group_join_requests"
        }
        inboxChannel = channel
        runCatching { channel.subscribe() }
            .onFailure { com.tuxunchat.android.util.AppLog.record("group-realtime", it) }
        synchronized(realtimeJobs) {
            realtimeJobs += scope.launch {
            messageInserts.collect { action ->
                // §173.1: cheap raw gate before the full decode.
                val rawGroupId = (action.record["group_id"]
                    as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                if (rawGroupId != null &&
                    _myGroups.value.none { it.id == rawGroupId }
                ) return@collect
                val row = action.decodeRecordOrNull<GroupMessageRow>() ?: return@collect
                if (_myGroups.value.none { it.id == row.groupId }) return@collect
                store.mergeServerRows(listOf(row))
                var mentionsMe = false
                // §174.4: same background-read gate as 1:1.
                if (openGroupId == row.groupId && isForeground()) {
                    store.markRead(row.groupId)
                } else if (row.senderId != me) {
                    mentionsMe = detectMention(row, me)
                }
                recomputeUnread()
                maybeNotifyGroup(row, me, mentionsMe)
            }
            }
            realtimeJobs += scope.launch {
                messageUpdates.collect { action ->
                    val rawGroupId = (action.record["group_id"]
                        as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                    if (rawGroupId != null &&
                        _myGroups.value.none { it.id == rawGroupId }
                    ) return@collect
                    val row = action.decodeRecordOrNull<GroupMessageRow>()
                        ?: return@collect
                    if (_myGroups.value.none { it.id == row.groupId }) {
                        return@collect
                    }
                    store.mergeServerRows(listOf(row))
                    recomputeUnread()
                }
            }
            realtimeJobs += scope.launch {
                memberInserts.collect {
                    // I was added to a group: pull the group, its keys and history.
                    runCatching { refreshMyGroups() }
                        .onFailure { com.tuxunchat.android.util.AppLog.record("group-sync", it) }
                }
            }
            realtimeJobs += scope.launch {
                memberDeletes.collect { action ->
                    // DELETE carries only the old record; the group
                    // id is all the local cleanup needs. Idempotent:
                    // my own voluntary leave fires the same event
                    // after leaveGroup already cleaned up.
                    val groupId = (action.oldRecord["group_id"]
                        as? kotlinx.serialization.json.JsonPrimitive)
                        ?.contentOrNull ?: return@collect
                    if (_myGroups.value.none { it.id == groupId }) {
                        return@collect
                    }
                    clearLocalGroup(groupId)
                }
            }
            // §93.3: an application arrived or changed state
            // somewhere — tell the review screens to re-read.
            // The payload is deliberately ignored here: the tick
            // is the signal, the list re-read is the truth.
            realtimeJobs += scope.launch {
                joinRequestInserts.collect { bumpJoinRequestsChanged() }
            }
            realtimeJobs += scope.launch {
                joinRequestUpdates.collect { bumpJoinRequestsChanged() }
            }
            // §97.4: my own member row changed — tell the open
            // chat page to re-read its members (mute / unmute /
            // role). Same tick discipline as the join requests:
            // the payload is ignored, the re-read is the truth.
            realtimeJobs += scope.launch {
                memberUpdates.collect { action ->
                    // §168 P0: refresh the cached group row BEFORE
                    // the tick, so pages re-reading on the tick
                    // already judge ownership by the new owner.
                    val row = action.decodeRecordOrNull<GroupMemberRow>()
                    if (row != null) {
                        runCatching { refreshGroupRow(row.groupId) }
                    } else {
                        runCatching { refreshMyGroups() }
                    }
                    bumpMyMembershipChanged()
                }
            }
        }
    }

    /**
     * Drops every local trace of [groupId] (audit D14): held keys,
     * cached messages, the member cache and the group-list entry.
     * Shared by leave, dissolve and the realtime "you were removed"
     * event; safe to run twice.
     */
    /**
     * §55.3 F2: fired from [clearLocalGroup] so the app shell can
     * drop the group's draft — leaving / being removed / dissolution
     * must not leave a draft behind to resurrect on a later rejoin.
     * Wired by TuxunChatApp after the drafts store exists (the lazy
     * lambda pattern of chat.onReconnected).
     */
    var onGroupCleared: ((String) -> Unit)? = null

    private suspend fun clearLocalGroup(groupId: String) {
        // §53 F4: the group's posted notification goes with it —
        // tapping it would land in a group I no longer belong to.
        notifier?.cancelForGroup(groupId)
        onGroupCleared?.invoke(groupId)
        keyVault.removeGroup(groupId)
        store.clearGroup(groupId)
        membersCache.remove(groupId)
        _botMemberIds.value = _botMemberIds.value - groupId
        _myGroups.value = _myGroups.value.filterNot { it.id == groupId }
        recomputeUnread()
    }

    private val senderNames = ConcurrentHashMap<String, String>()

    /**
     * Group twin of the one-to-one notification path (§11.5): same
     * NotifyRules gates, text names the group and the sender only.
     */
    private suspend fun maybeNotifyGroup(
        row: GroupMessageRow,
        me: String,
        mentionsMe: Boolean = false
    ) {
        val notifier = notifier ?: return
        val enabled = settings?.let {
            runCatching { it.notificationsEnabled.first() }.getOrDefault(true)
        } ?: true
        val quiet = settings?.let {
            runCatching {
                it.quietHoursActiveNow(
                    java.util.Calendar.getInstance()
                        .get(java.util.Calendar.HOUR_OF_DAY)
                )
            }.getOrDefault(false)
        } ?: false
        val should = com.tuxunchat.android.util.NotifyRules.shouldNotifyGroup(
            appInForeground = isForeground(),
            openGroupId = openGroupId,
            groupId = row.groupId,
            senderId = row.senderId,
            myId = me,
            createdMs = ChatLogic.parseIsoMs(row.createdAt),
            nowMs = System.currentTimeMillis(),
            notificationsEnabled = enabled,
            permissionGranted = notifier.permissionGranted(),
            groupMuted = store.convStates.value[row.groupId]?.muted == true,
            quietHoursActive = quiet,
            mentionsMe = mentionsMe,
            inCall = callActiveProvider()
        )
        if (!should) return
        // §147 F2b: a data row (poll vote / chain row / group edit)
        // carries no new message, so it must not post a "群名：人名
        // 发来一条消息" notification. The realtime collector already
        // decrypted this row for mention detection (plainCache hit),
        // so this costs almost nothing. A row that cannot be opened
        // still notifies as today (fail open).
        val decoded = runCatching { decryptEnvelope(GroupLogic.toLocal(row)) }.getOrNull()
        if (decoded?.isGroupDataRow == true) return
        if (!alertedIds.firstTime(row.id)) return
        val rawSenderName = senderNames[row.senderId] ?: run {
            val outcome = friends.profileById(row.senderId)
            val shown = (outcome as? RepoOutcome.Ok)?.value?.shownName
            if (shown != null) senderNames[row.senderId] = shown
            shown
        }
        // My local remark wins over the nickname here too (§13.2).
        val senderName = rawSenderName?.let {
            DisplayNames.resolveName(it, remarksProvider()[row.senderId])
        }
        val groupName = _myGroups.value.firstOrNull { it.id == row.groupId }?.displayName
        notifier.notifyGroupIncoming(row.groupId, groupName, senderName)
    }

    private suspend fun fetchAndMergeMessages(groupId: String) {
        val client = Backend.client ?: return
        val rows = try {
            client.from("group_messages").select {
                filter { eq("group_id", groupId) }
                // B3: newest first, same reasoning as the 1:1 pull —
                // a bare limit can return the oldest rows and drop
                // the newest group messages past the cap.
                order("created_at", Order.DESCENDING)
                limit(FETCH_LIMIT)
            }.decodeList<GroupMessageRow>()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            com.tuxunchat.android.util.AppLog.record("group-fetch", e)
            emptyList()
        }
        store.mergeServerRows(rows)
        // §72 F4: merged rows never passed the realtime mention
        // check — scan the unread ones for a mention of me.
        if (rows.isNotEmpty()) {
            runCatching { detectMentionsInCatchUp(groupId, rows) }
        }
    }

    /**
     * @-mention detection (§17.6): a fresh group row from someone
     * else is decrypted on arrival; when its envelope names me, the
     * conversation row grows the red "[有人@我]" tag until I open
     * the group. Rows I cannot decrypt yet (key still in flight)
     * are skipped — the tag is a hint, never a guarantee.
     *
     * §53 F5: also returns whether THIS row mentions me, so the
     * notification gate can let a mention break a group's mute for
     * this one message (the sticky mentionAlert flag cannot be the
     * gate input — it stays set until the group is opened and
     * would un-mute every later message too).
     */
    private suspend fun detectMention(row: GroupMessageRow, me: String): Boolean {
        if (row.msgType != MessageRow.TYPE_TEXT || row.recalledAt != null) return false
        runCatching { ensureMyKeys(row.groupId) }
        val envelope = decryptEnvelope(GroupLogic.toLocal(row)) ?: return false
        if (me in envelope.mentions) {
            store.updateConvState(row.groupId) { it.copy(mentionAlert = true) }
            return true
        }
        // §59.4: @所有人 counts only from the owner/admins — a
        // member's ma flag is inert here exactly as the sender
        // side promises. The members cache is the role source.
        // §72 F2: a COLD cache must not fail-close a real
        // admin's @所有人 into silence (no tag, no mute break)
        // just because nobody opened the member list yet — load
        // the roster on the spot, which also fills the cache.
        // Only a roster that genuinely fails to load keeps the
        // flag inert.
        if (envelope.mentionAll && row.senderId != me) {
            val members = cachedMembers(row.groupId)
                ?: (loadMembers(row.groupId) as? GroupsOutcome.Ok)?.value
            if (members != null &&
                GroupLogic.senderMayMentionAll(members, row.senderId)
            ) {
                store.updateConvState(row.groupId) { it.copy(mentionAlert = true) }
                return true
            }
        }
        return false
    }

    /**
     * Catch-up twin of the live mention check (§72 F4): rows
     * that merged through [fetchAndMergeMessages] never passed
     * the realtime collector, so a mention that arrived while
     * this device was offline raised no tag. Scans the group's
     * still-unread text rows with the very same [detectMention]
     * rules and stops at the first hit. [openGroup] fetches
     * before it marks read and clears the tag, so a hit scored
     * for the group being opened is cleared again right away —
     * the reader is looking at it.
     */
    private suspend fun detectMentionsInCatchUp(
        groupId: String,
        rows: List<GroupMessageRow>
    ) {
        val me = myId() ?: return
        if (store.convStates.value[groupId]?.mentionAlert == true) return
        val lastRead = store.lastReadMs.value[groupId] ?: 0L
        val unread = rows.filter {
            it.senderId != me &&
                it.msgType == MessageRow.TYPE_TEXT &&
                it.recalledAt == null &&
                ChatLogic.parseIsoMs(it.createdAt) > lastRead
        }
        for (row in unread) {
            if (detectMention(row, me)) return
        }
    }

    /**
     * Marks a group read AND drops its posted notification (§53
     * F1): the conversation-list "mark read" actions call this, so
     * the tab badge and the notification shade can never disagree
     * about a group being read. (The 1:1 twin lives in
     * ChatRepository.markRead.)
     */
    suspend fun markRead(groupId: String) {
        store.markRead(groupId)
        notifier?.cancelForGroup(groupId)
        // §60 F1: the read stamp was just laid down — anything it
        // made due burns now, not at some later page entry.
        runCatching { sweepGroupBurns() }
    }

    /** Opens a group chat: pull history, fetch keys, heal wrap gaps, mark read. */
    suspend fun openGroup(groupId: String) {
        openGroupId = groupId
        fetchAndMergeMessages(groupId)
        markRead(groupId)
        store.updateConvState(groupId) { it.copy(mentionAlert = false) }
        recomputeUnread()
        scope.launch {
            runCatching { ensureMyKeys(groupId) }
            // §84.6: a failed heal is surfaced once through
            // healFailure (the group page snackbars it) instead of
            // vanishing into runCatching.
            val heal = runCatching { healWraps(groupId) }.getOrNull()
            if (heal is GroupsOutcome.Failed) {
                _healFailure.value = heal.message
            }
            // §172.2: a bot unbound out of this group left
            // key_rotation_pending behind — the owner/admin
            // opening the chat rotates and clears it. Plain
            // members return inside without any disturbance.
            runCatching { maybeRotatePendingKey(groupId) }
        }
    }

    fun closeGroup() {
        openGroupId = null
    }

    suspend fun refreshGroup(groupId: String) {
        fetchAndMergeMessages(groupId)
        runCatching { ensureMyKeys(groupId) }
    }

    // ---- messages: decrypt ----

    /** Plaintext for a group text row, or null when I hold no key for its version. */
    fun decryptText(message: LocalGroupMessage): String? {
        plainCache[message.id]?.let { return it }
        val parsed = crypto.parseGroupTextPayload(message.ciphertext) ?: return null
        val key = keyVault.keyFor(message.groupId, parsed.keyVersion) ?: return null
        val plain = crypto.decryptGroupText(message.ciphertext, key) ?: return null
        // C10: cap the memory-only plaintext cache like the 1:1 side.
        if (plainCache.size >= PLAIN_CACHE_MAX) plainCache.clear()
        plainCache[message.id] = plain
        return plain
    }

    /** The v2 envelope view of a group text row (design card §12.1). */
    fun decryptEnvelope(message: LocalGroupMessage): TextEnvelope.Decoded? {
        val decoded = decryptText(message)?.let { TextEnvelope.decode(it) }
        // §147 F2b: a data row (poll vote / chain row / group edit)
        // carries no new message — record its id so list aggregation
        // skips it for sorting and unread counting. The store dedups
        // and writes only on first sight, so repeat decrypts cost
        // nothing.
        if (decoded?.isGroupDataRow == true &&
            message.id !in store.dataRowIds.value
        ) {
            scope.launch { store.markDataRow(message.id) }
        }
        return decoded
    }

    /** Whether I hold any group key at all (drives the "key not here yet" placeholder). */
    fun hasAnyKey(groupId: String): Boolean = keyVault.keysFor(groupId).isNotEmpty()

    /**
     * How many key versions I hold for [groupId] (§36.1). Part of
     * the conversation-row preview token: when a key wrap lands
     * late, the count changes, the token changes, and rows that
     * could not open their last message re-run their preview
     * instead of sitting on "undecryptable" until some unrelated
     * recomposition. A map-size read — cheap enough for composition.
     */
    fun previewKeyEpoch(groupId: String): Int = keyVault.keysFor(groupId).size

    // ---- messages: send ----

    suspend fun sendText(
        groupId: String,
        text: String,
        quote: QuoteData? = null,
        forwarded: Boolean = false,
        mentions: List<String> = emptyList(),
        mentionAll: Boolean = false,
        spoilerRanges: List<IntRange> = emptyList()
    ): Boolean = sendGroupEnvelope(
        groupId,
        TextEnvelope.encode(
            text, quote, forwarded, mentions,
            mentionAll = mentionAll, spoilerRanges = spoilerRanges
        )
    )

    /**
     * Sends a pat in a group (§17.6): a gv1 text row with a pat
     * envelope. [suffix] is the target's current pat suffix,
     * snapshotted by the caller from the target's profile (§29.3).
     */
    suspend fun sendPat(
        groupId: String,
        fromName: String,
        toName: String,
        targetId: String,
        suffix: String? = null,
        verb: String? = null
    ): Boolean = sendGroupEnvelope(
        groupId,
        TextEnvelope.encodePat(fromName, toName, targetId, suffix, verb)
    )

    /** Sends a contact card in a group (§17.6). */
    suspend fun sendContactCard(groupId: String, card: ContactCard): Boolean =
        sendGroupEnvelope(groupId, TextEnvelope.encodeCard(card))

    /** Sends a location message in a group (§18.11). */
    suspend fun sendLocation(groupId: String, location: LocationData): Boolean =
        sendGroupEnvelope(groupId, TextEnvelope.encodeLocation(location))

    /** Shared body of every group text-row send: seal [plaintext] under the current group key. */
    // ---- polls & chains (§76.3/§76.4) ----
    // Structured rows on the same sealed envelope road as pats and
    // burn-sets: zero schema, tallies computed locally from the
    // decrypted rows (GroupFunLogic), identical on every device
    // holding the same rows.

    /** Opens a poll; returns the poll id on success. */
    suspend fun sendPoll(
        groupId: String,
        question: String,
        options: List<String>,
        multi: Boolean,
        expiresMs: Long?
    ): String? {
        val pollId = java.util.UUID.randomUUID().toString()
        val sent = sendGroupEnvelope(
            groupId,
            TextEnvelope.encodePoll(
                question, pollId, options, multi, expiresMs ?: 0L
            )
        )
        return if (sent) pollId else null
    }

    /** Casts or replaces my ballot (the tally keeps the latest). */
    suspend fun sendPollVote(
        groupId: String,
        pollId: String,
        selection: List<Int>
    ): Boolean = sendGroupEnvelope(
        groupId,
        TextEnvelope.encodePollVote(pollId, selection)
    )

    /** The initiator ends the poll early. */
    suspend fun sendPollClose(groupId: String, pollId: String): Boolean =
        sendGroupEnvelope(groupId, TextEnvelope.encodePollClose(pollId))

    /** Opens a chain; returns the chain id on success. */
    suspend fun sendChain(
        groupId: String,
        topic: String,
        format: String,
        description: String? = null
    ): String? {
        val chainId = java.util.UUID.randomUUID().toString()
        val sent = sendGroupEnvelope(
            groupId,
            TextEnvelope.encodeChain(topic, chainId, format, description)
        )
        return if (sent) chainId else null
    }

    /** Adds or replaces my line in a chain. */
    suspend fun sendChainJoin(
        groupId: String,
        chainId: String,
        text: String
    ): Boolean = sendGroupEnvelope(
        groupId,
        TextEnvelope.encodeChainJoin(chainId, text)
    )

    /**
     * Edits one of my group text messages (§113.1): the group
     * mirror of [ChatRepository.sendMsgEdit] — a data row naming
     * the target and carrying the replacement text.
     */
    suspend fun sendGroupMsgEdit(
        groupId: String,
        targetId: String,
        newText: String
    ): Boolean = sendGroupEnvelope(
        groupId,
        TextEnvelope.encodeMsgEdit(targetId, newText)
    )

    /** Leaves a chain (§111.1): my line is removed. */
    suspend fun sendChainLeave(groupId: String, chainId: String): Boolean =
        sendGroupEnvelope(groupId, TextEnvelope.encodeChainLeave(chainId))

    /** The initiator ends a chain early (§111.1). */
    suspend fun sendChainClose(groupId: String, chainId: String): Boolean =
        sendGroupEnvelope(groupId, TextEnvelope.encodeChainClose(chainId))

    /**
     * Sends a TCPay packet card into the group (§86.2): the server
     * packet id is the claim key — the card is only the visible
     * face of the packet row the RPC already minted. The caller
     * keeps the packet id so a failed card send can be retried
     * without re-charging.
     */
    suspend fun sendPacket(
        groupId: String,
        packetId: String,
        totalAmount: Long,
        totalCount: Int,
        kind: String,
        skin: String?,
        blessing: String?,
        hasPassword: Boolean = false
    ): Boolean = sendGroupEnvelope(
        groupId,
        TextEnvelope.encodePacket(
            packetId, totalAmount, totalCount, kind, skin, blessing, hasPassword
        )
    )

    /**
     * Sends a TCPay group-collection card (§121.9): the server
     * collection id is the key — the card is only the visible face
     * of the collection row the RPC already minted.
     */
    suspend fun sendCollection(
        groupId: String,
        collectionId: String,
        title: String,
        amountEach: Long
    ): Boolean = sendGroupEnvelope(
        groupId,
        TextEnvelope.encodeCollection(collectionId, title, amountEach)
    )

    private suspend fun sendGroupEnvelope(groupId: String, plaintext: String): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        lastSendFailureKind = null
        val held = ensureMyKeys(groupId)
        // §173.4: no group key = nothing was queued; say KEY so
        // the UI restores the typed text instead of losing it.
        val version = GroupLogic.pickEncryptVersion(held) ?: run {
            lastSendFailureKind = SendFailureKind.KEY
            return false
        }
        val key = keyVault.keyFor(groupId, version) ?: run {
            lastSendFailureKind = SendFailureKind.KEY
            return false
        }
        val payload = try {
            crypto.encryptGroupText(plaintext, key, version)
        } catch (e: Exception) {
            lastSendFailureKind = SendFailureKind.KEY
            return false
        }
        val now = System.currentTimeMillis()
        val local = LocalGroupMessage(
            id = UUID.randomUUID().toString(),
            groupId = groupId,
            senderId = me,
            msgType = MessageRow.TYPE_TEXT,
            ciphertext = payload,
            createdAt = ChatLogic.isoOf(now),
            createdMs = now,
            // Burn snapshot (§59.16): the group's current timer.
            burnSeconds = _myGroups.value.firstOrNull { it.id == groupId }?.burnSeconds,
            pending = true
        )
        store.addLocal(local)
        return insertGroupMessage(client, local)
    }

    /**
     * Recalls one of my group messages (§17.6, reworked §59.15):
     * no time window since schema-v15; carries my recall-note
     * decoration parts, with the same pre-v15 fallback as the
     * one-to-one side.
     */
    suspend fun recall(message: LocalGroupMessage): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        // §168: a failed row never landed — recalling it would
        // stamp the local copy while the outbox later sends the
        // original to the whole group (the 1:1 side is guarded
        // by its local- id prefix; the group side needs this).
        if (message.senderId != me || message.recalledAt != null ||
            message.pending || message.failed
        ) return false
        val stamp = ChatLogic.nowIso()
        val note = settings?.let {
            RecallNoteLogic.composeStored(
                it.recallPrefix.first(), it.recallSuffix.first()
            )
        }
        val withNote = note != null && runCatching {
            client.from("group_messages").update({
                set("recalled_at", stamp)
                set("recall_note", note)
            }) {
                filter { eq("id", message.id) }
            }
            true
        }.getOrDefault(false)
        val ok = withNote || runCatching {
            client.from("group_messages").update({
                set("recalled_at", stamp)
            }) {
                filter { eq("id", message.id) }
            }
            true
        }.getOrDefault(false)
        if (ok) {
            store.updateLocal(message.id) {
                it.copy(recalledAt = stamp, recallNote = note ?: it.recallNote)
            }
        }
        return ok
    }

    // ---- group burn-after-reading (§59.16) ----

    /**
     * Sets the group's burn timer through the definer RPC (the
     * groups row itself is owner-update-only), mirrors it into
     * the local group row, and posts the burnset system line.
     * False when v15 is not live yet.
     */
    suspend fun setGroupBurn(groupId: String, seconds: Int, myName: String): Boolean {
        val client = Backend.client ?: return false
        val ok = runCatching {
            client.postgrest.rpc(
                "set_group_burn",
                GroupRpcParams.setBurn(groupId, seconds)
            )
            true
        }.getOrDefault(false)
        if (!ok) return false
        _myGroups.value = _myGroups.value.map {
            if (it.id == groupId) {
                it.copy(burnSeconds = seconds.takeIf { s -> s > 0 }, burnUpdatedBy = myId())
            } else {
                it
            }
        }
        sendGroupEnvelope(groupId, TextEnvelope.encodeBurnSet(myName, seconds))
        return true
    }

    /**
     * Group burn sweep (§59.16, anchor corrected by §60 F1):
     * groups have no per-reader server receipts, so each device
     * counts down from when *I* read the message — my own from
     * creation, other people's from the burnSeenMs stamp that
     * GroupStore.markRead leaves (an unread message never
     * burns). Deletes locally and asks the server to drop the
     * row (the RPC keeps its own creation-based check, which is
     * the sender-side deletion rule).
     */
    suspend fun sweepGroupBurns() {
        val me = myId() ?: return
        val now = System.currentTimeMillis()
        val doomed = store.messages.value.filter { message ->
            GroupLogic.burnExpired(message, me, now)
        }
        if (doomed.isEmpty()) return
        // §64 F3: one batched local delete (one persist instead
        // of one per row), and the whole deletion + RPC run sits
        // on Default — this sweep is also called from the group
        // page (main thread), which must not carry N full-file
        // writes.
        withContext(Dispatchers.Default) {
            store.deleteLocalMany(doomed.mapTo(HashSet()) { it.id })
            val client = Backend.client
            if (client != null) {
                for (message in doomed) {
                    runCatching {
                        client.postgrest.rpc(
                            "burn_expire_group_message",
                            GroupRpcParams.burnExpire(message.id)
                        )
                    }.onFailure {
                        com.tuxunchat.android.util.AppLog.record("group-burn", it)
                    }
                }
            }
        }
    }

    /**
     * Sends a custom sticker in a group (§17.6): sealed under the
     * group key like a group image, gstk1: pointer, same bucket path.
     */
    suspend fun sendSticker(groupId: String, imageBytes: ByteArray): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val held = ensureMyKeys(groupId)
        val version = GroupLogic.pickEncryptVersion(held) ?: return false
        val key = keyVault.keyFor(groupId, version) ?: return false
        val fileName = UUID.randomUUID().toString() + ".bin"
        val path = "$me/group-$groupId/$fileName"
        val sealed = try {
            crypto.encryptGroupSticker(imageBytes, path, key, version)
        } catch (e: Exception) {
            return false
        }
        runCatching { File(imageCacheDir, fileName).writeBytes(sealed.fileBytes) }
        val now = System.currentTimeMillis()
        val local = LocalGroupMessage(
            id = UUID.randomUUID().toString(),
            groupId = groupId,
            senderId = me,
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = sealed.payload,
            createdAt = ChatLogic.isoOf(now),
            createdMs = now,
            burnSeconds = _myGroups.value.firstOrNull { it.id == groupId }?.burnSeconds,
            pending = true
        )
        pendingImageBytes[local.id] = imageBytes
        store.addLocal(local)
        val uploaded = runCatching {
            client.storage.from(ChatRepository.BUCKET).upload(path, sealed.fileBytes)
            true
        }.getOrDefault(false)
        if (!uploaded) {
            store.updateLocal(local.id) { it.copy(pending = false, failed = true) }
            return false
        }
        return insertGroupMessage(client, local)
    }

    /** Plaintext bytes of a group sticker: same pipeline as group images. */
    suspend fun stickerPlainBytes(message: LocalGroupMessage): ByteArray? = withContext(Dispatchers.Default) plainBytes@{
        pendingImageBytes[message.id]?.let { return@plainBytes it }
        val pointer = crypto.parseGroupStickerPayload(message.ciphertext) ?: return@plainBytes null
        val key = keyVault.keyFor(message.groupId, pointer.keyVersion) ?: return@plainBytes null
        val sealedBytes = loadGroupSealedFile(pointer.path) ?: return@plainBytes null
        return@plainBytes crypto.decryptGroupImage(sealedBytes, key)
    }

    suspend fun sendImage(
        groupId: String,
        jpegBytes: ByteArray,
        forwarded: Boolean = false
    ): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val held = ensureMyKeys(groupId)
        val version = GroupLogic.pickEncryptVersion(held) ?: return false
        val key = keyVault.keyFor(groupId, version) ?: return false
        val fileName = UUID.randomUUID().toString() + ".bin"
        val path = "$me/group-$groupId/$fileName"
        val sealed = try {
            crypto.encryptGroupImage(jpegBytes, path, key, version, forwarded)
        } catch (e: Exception) {
            return false
        }
        runCatching { File(imageCacheDir, fileName).writeBytes(sealed.fileBytes) }
        val now = System.currentTimeMillis()
        val local = LocalGroupMessage(
            id = UUID.randomUUID().toString(),
            groupId = groupId,
            senderId = me,
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = sealed.payload,
            createdAt = ChatLogic.isoOf(now),
            createdMs = now,
            burnSeconds = _myGroups.value.firstOrNull { it.id == groupId }?.burnSeconds,
            pending = true
        )
        pendingImageBytes[local.id] = jpegBytes
        store.addLocal(local)
        val uploaded = runCatching {
            client.storage.from(ChatRepository.BUCKET).upload(path, sealed.fileBytes)
            true
        }.getOrDefault(false)
        if (!uploaded) {
            store.updateLocal(local.id) { it.copy(pending = false, failed = true) }
            return false
        }
        return insertGroupMessage(client, local)
    }

    /**
     * Sends a group voice clip (§11.3): sealed under the group key
     * exactly like a group image, row stays msg_type 'image' with a
     * gaud1: pointer, file under `<me>/group-<groupId>/`.
     */
    suspend fun sendVoice(
        groupId: String,
        audioBytes: ByteArray,
        durationSec: Int,
        forwarded: Boolean = false
    ): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val held = ensureMyKeys(groupId)
        val version = GroupLogic.pickEncryptVersion(held) ?: return false
        val key = keyVault.keyFor(groupId, version) ?: return false
        val fileName = UUID.randomUUID().toString() + ".bin"
        val path = "$me/group-$groupId/$fileName"
        val sealed = try {
            crypto.encryptGroupVoice(audioBytes, path, durationSec, key, version, forwarded)
        } catch (e: Exception) {
            return false
        }
        runCatching { File(imageCacheDir, fileName).writeBytes(sealed.fileBytes) }
        val now = System.currentTimeMillis()
        val local = LocalGroupMessage(
            id = UUID.randomUUID().toString(),
            groupId = groupId,
            senderId = me,
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = sealed.payload,
            createdAt = ChatLogic.isoOf(now),
            createdMs = now,
            burnSeconds = _myGroups.value.firstOrNull { it.id == groupId }?.burnSeconds,
            pending = true
        )
        pendingVoiceBytes[local.id] = audioBytes
        store.addLocal(local)
        val uploaded = runCatching {
            client.storage.from(ChatRepository.BUCKET).upload(path, sealed.fileBytes)
            true
        }.getOrDefault(false)
        if (!uploaded) {
            store.updateLocal(local.id) { it.copy(pending = false, failed = true) }
            return false
        }
        val sent = insertGroupMessage(client, local)
        if (!sent) pendingVoiceBytes.remove(local.id)
        return sent
    }

    /**
     * Sends a group video (§13.1): the video file and its thumbnail
     * are both sealed directly under the group key; the row stays
     * msg_type 'image' with a gvid1: pointer, files under
     * `<me>/group-<groupId>/`.
     */
    suspend fun sendVideo(
        groupId: String,
        videoBytes: ByteArray,
        thumbBytes: ByteArray,
        durationSec: Int,
        forwarded: Boolean = false
    ): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val held = ensureMyKeys(groupId)
        val version = GroupLogic.pickEncryptVersion(held) ?: return false
        val key = keyVault.keyFor(groupId, version) ?: return false
        val stem = UUID.randomUUID().toString()
        val videoFileName = "$stem.mp4.bin"
        val thumbFileName = "$stem.thumb.bin"
        val videoPath = "$me/group-$groupId/$videoFileName"
        val thumbPath = "$me/group-$groupId/$thumbFileName"
        val sealed = try {
            crypto.encryptGroupVideo(
                videoBytes, thumbBytes, videoPath, thumbPath, durationSec,
                key, version, forwarded
            )
        } catch (e: Exception) {
            return false
        }
        runCatching { File(imageCacheDir, videoFileName).writeBytes(sealed.fileBytes) }
        runCatching { File(imageCacheDir, thumbFileName).writeBytes(sealed.thumbFileBytes) }
        val now = System.currentTimeMillis()
        val local = LocalGroupMessage(
            id = UUID.randomUUID().toString(),
            groupId = groupId,
            senderId = me,
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = sealed.payload,
            createdAt = ChatLogic.isoOf(now),
            createdMs = now,
            burnSeconds = _myGroups.value.firstOrNull { it.id == groupId }?.burnSeconds,
            pending = true
        )
        pendingVideoBytes[local.id] = videoBytes
        pendingVideoThumbBytes[local.id] = thumbBytes
        store.addLocal(local)
        val uploaded = runCatching {
            client.storage.from(ChatRepository.BUCKET).upload(videoPath, sealed.fileBytes)
            client.storage.from(ChatRepository.BUCKET).upload(thumbPath, sealed.thumbFileBytes)
            true
        }.getOrDefault(false)
        if (!uploaded) {
            store.updateLocal(local.id) { it.copy(pending = false, failed = true) }
            pendingVideoBytes.remove(local.id)
            pendingVideoThumbBytes.remove(local.id)
            return false
        }
        val sent = insertGroupMessage(client, local)
        if (!sent) {
            pendingVideoBytes.remove(local.id)
            pendingVideoThumbBytes.remove(local.id)
        }
        return sent
    }

    /** Sends a merged-forward record (§112.1): a pre-encoded envelope plaintext. */
    suspend fun sendMergeRecord(groupId: String, plaintext: String): Boolean =
        sendGroupEnvelope(groupId, plaintext)

    /**
     * Merged forwarding (§112.1): seals [jpegBytes] under the group
     * key and uploads it, returning the `gimg2:` pointer payload to
     * embed in the record — no message row is built. Null when the
     * group key is missing, the seal fails or the upload fails.
     */
    suspend fun uploadGroupImagePointer(groupId: String, jpegBytes: ByteArray): String? {
        val client = Backend.client ?: return null
        val me = myId() ?: return null
        val held = ensureMyKeys(groupId)
        val version = GroupLogic.pickEncryptVersion(held) ?: return null
        val key = keyVault.keyFor(groupId, version) ?: return null
        val fileName = UUID.randomUUID().toString() + ".bin"
        val path = "$me/group-$groupId/$fileName"
        val sealed = try {
            crypto.encryptGroupImage(jpegBytes, path, key, version, forwarded = true)
        } catch (e: Exception) {
            return null
        }
        runCatching { File(imageCacheDir, fileName).writeBytes(sealed.fileBytes) }
        val uploaded = runCatching {
            client.storage.from(ChatRepository.BUCKET).upload(path, sealed.fileBytes)
            true
        }.getOrDefault(false)
        return if (uploaded) sealed.payload else null
    }

    /** Merged forwarding (§112.1): the voice twin of [uploadGroupImagePointer]. */
    suspend fun uploadGroupVoicePointer(
        groupId: String,
        audioBytes: ByteArray,
        durationSec: Int
    ): String? {
        val client = Backend.client ?: return null
        val me = myId() ?: return null
        val held = ensureMyKeys(groupId)
        val version = GroupLogic.pickEncryptVersion(held) ?: return null
        val key = keyVault.keyFor(groupId, version) ?: return null
        val fileName = UUID.randomUUID().toString() + ".bin"
        val path = "$me/group-$groupId/$fileName"
        val sealed = try {
            crypto.encryptGroupVoice(
                audioBytes, path, durationSec, key, version, forwarded = true
            )
        } catch (e: Exception) {
            return null
        }
        runCatching { File(imageCacheDir, fileName).writeBytes(sealed.fileBytes) }
        val uploaded = runCatching {
            client.storage.from(ChatRepository.BUCKET).upload(path, sealed.fileBytes)
            true
        }.getOrDefault(false)
        return if (uploaded) sealed.payload else null
    }

    /**
     * Merged forwarding (§112.1): the video twin of
     * [uploadGroupImagePointer]. Returns the `gvid2:` payload — it
     * already carries the thumbnail path, so the record embeds
     * this one pointer for both the video and its thumbnail.
     */
    suspend fun uploadGroupVideoPointer(
        groupId: String,
        videoBytes: ByteArray,
        thumbBytes: ByteArray,
        durationSec: Int
    ): String? {
        val client = Backend.client ?: return null
        val me = myId() ?: return null
        val held = ensureMyKeys(groupId)
        val version = GroupLogic.pickEncryptVersion(held) ?: return null
        val key = keyVault.keyFor(groupId, version) ?: return null
        val stem = UUID.randomUUID().toString()
        val videoFileName = "$stem.mp4.bin"
        val thumbFileName = "$stem.thumb.bin"
        val videoPath = "$me/group-$groupId/$videoFileName"
        val thumbPath = "$me/group-$groupId/$thumbFileName"
        val sealed = try {
            crypto.encryptGroupVideo(
                videoBytes, thumbBytes, videoPath, thumbPath, durationSec,
                key, version, forwarded = true
            )
        } catch (e: Exception) {
            return null
        }
        runCatching { File(imageCacheDir, videoFileName).writeBytes(sealed.fileBytes) }
        runCatching { File(imageCacheDir, thumbFileName).writeBytes(sealed.thumbFileBytes) }
        val uploaded = runCatching {
            client.storage.from(ChatRepository.BUCKET).upload(videoPath, sealed.fileBytes)
            client.storage.from(ChatRepository.BUCKET).upload(thumbPath, sealed.thumbFileBytes)
            true
        }.getOrDefault(false)
        return if (uploaded) sealed.payload else null
    }

    /**
     * Retries a failed bubble; the client-generated id makes a
     * duplicate insert detectable. Attachments first make sure the
     * sealed file is actually in the bucket (audit C1, same fix as
     * the one-to-one side): when the original failure was the
     * UPLOAD, re-inserting the row alone sends a dead pointer.
     */
    suspend fun retrySend(local: LocalGroupMessage): Boolean {
        if (!retryInFlight.add(local.id)) return true
        try {
            return retrySendInner(local)
        } finally {
            retryInFlight.remove(local.id)
        }
    }

    private suspend fun retrySendInner(local: LocalGroupMessage): Boolean {
        val client = Backend.client ?: return false
        lastSendFailureKind = null
        store.updateLocal(local.id) { it.copy(pending = true, failed = false) }
        if (local.msgType == MessageRow.TYPE_IMAGE && !ensureAttachmentUploaded(client, local)) {
            store.updateLocal(local.id) { it.copy(pending = false, failed = true) }
            // §168 F4: an attachment that cannot be re-upped
            // must not starve the whole outbox — the flush skips
            // past it this round (its group waits with it).
            lastSendFailureKind = SendFailureKind.ATTACHMENT_UNAVAILABLE
            return false
        }
        return insertGroupMessage(client, local.copy(pending = true, failed = false))
    }

    /** Bucket paths a group attachment row points at (empty for text rows). */
    private fun groupAttachmentPaths(ciphertext: String): List<String> {
        crypto.parseGroupStickerPayload(ciphertext)?.let { return listOf(it.path) }
        crypto.parseGroupImagePayload(ciphertext)?.let { return listOf(it.path) }
        crypto.parseGroupVoicePayload(ciphertext)?.let { return listOf(it.path) }
        crypto.parseGroupVideoPayload(ciphertext)?.let { return listOf(it.videoPath, it.thumbPath) }
        return emptyList()
    }

    /** Group twin of the one-to-one ensure-uploaded check (audit C1). */
    private suspend fun ensureAttachmentUploaded(
        client: io.github.jan.supabase.SupabaseClient,
        local: LocalGroupMessage
    ): Boolean {
        for (path in groupAttachmentPaths(local.ciphertext)) {
            val present = runCatching {
                client.storage.from(ChatRepository.BUCKET).downloadAuthenticated(path)
                true
            }.getOrDefault(false)
            if (present) continue
            val cacheFile = File(imageCacheDir, path.substringAfterLast('/'))
            if (!cacheFile.exists()) return false
            val bytes = runCatching { cacheFile.readBytes() }.getOrNull() ?: return false
            val uploaded = runCatching {
                client.storage.from(ChatRepository.BUCKET).upload(path, bytes) { upsert = true }
                true
            }.getOrDefault(false)
            if (!uploaded) return false
        }
        return true
    }

    private suspend fun insertGroupMessage(
        client: io.github.jan.supabase.SupabaseClient,
        local: LocalGroupMessage
    ): Boolean {
        // §173.4: deleted while sending/retrying — do not post
        // it to the group after all.
        if (store.messages.value.none { it.id == local.id }) return true
        return try {
            if (local.burnSeconds != null) {
                client.from("group_messages").insert(
                    GroupMessageInsertV15(
                        id = local.id,
                        groupId = local.groupId,
                        senderId = local.senderId,
                        ciphertext = local.ciphertext,
                        msgType = local.msgType,
                        burnSeconds = local.burnSeconds
                    )
                )
            } else {
                client.from("group_messages").insert(
                    GroupMessageInsert(
                        id = local.id,
                        groupId = local.groupId,
                        senderId = local.senderId,
                        ciphertext = local.ciphertext,
                        msgType = local.msgType
                    )
                )
            }
            store.updateLocal(local.id) { it.copy(pending = false, failed = false) }
            pendingImageBytes.remove(local.id)
            lastSendFailureKind = null
            true
        } catch (e: Exception) {
            // A retry after an insert that actually landed hits the PK:
            // confirm by reading the row back before calling it failed.
            val landed = try {
                client.from("group_messages").select {
                    filter { eq("id", local.id) }
                }.decodeList<GroupMessageRow>().isNotEmpty()
            } catch (e2: Exception) {
                false
            }
            if (landed) {
                store.updateLocal(local.id) { it.copy(pending = false, failed = false) }
                pendingImageBytes.remove(local.id)
                lastSendFailureKind = null
                true
            } else {
                store.updateLocal(local.id) { it.copy(pending = false, failed = true) }
                // §62 F7: classify for the outbox flush (same
                // classifier as the one-to-one side).
                val rest = e as? RestException
                lastSendFailureKind = SendFailureLogic.classify(
                    errorCode = rest?.error,
                    errorText = rest?.description ?: e.message,
                    isIoError = e is java.io.IOException
                )
                false
            }
        }
    }

    // ---- images (download / decrypt) ----

    suspend fun imagePlainBytes(message: LocalGroupMessage): ByteArray? = withContext(Dispatchers.Default) plainBytes@{
        pendingImageBytes[message.id]?.let { return@plainBytes it }
        return@plainBytes groupImageBytesFromPointer(message.ciphertext, message.groupId)
    }

    /**
     * Plaintext bytes of a group image sealed under a pointer
     * payload (§112.1): cipher cache first, then the bucket
     * (cached on the way), opened under the group key version the
     * pointer names. The merged-record detail screen loads through
     * here — a record item carries only its pointer, not a row.
     */
    suspend fun groupImageBytesFromPointer(payload: String, groupId: String): ByteArray? =
        withContext(Dispatchers.Default) {
            val pointer = crypto.parseGroupImagePayload(payload) ?: return@withContext null
            val key = keyVault.keyFor(groupId, pointer.keyVersion) ?: return@withContext null
            val fileBytes = loadGroupSealedFile(pointer.path) ?: return@withContext null
            crypto.decryptGroupImage(fileBytes, key)
        }

    /** Plaintext bytes of a group voice message: same pipeline as group images. */
    suspend fun voicePlainBytes(message: LocalGroupMessage): ByteArray? = withContext(Dispatchers.Default) plainBytes@{
        pendingVoiceBytes[message.id]?.let { return@plainBytes it }
        return@plainBytes groupVoiceBytesFromPointer(message.ciphertext, message.groupId)
    }

    /** The voice twin of [groupImageBytesFromPointer] (§112.1). */
    suspend fun groupVoiceBytesFromPointer(payload: String, groupId: String): ByteArray? =
        withContext(Dispatchers.Default) {
            val pointer = crypto.parseGroupVoicePayload(payload) ?: return@withContext null
            val key = keyVault.keyFor(groupId, pointer.keyVersion) ?: return@withContext null
            val fileBytes = loadGroupSealedFile(pointer.path) ?: return@withContext null
            crypto.decryptGroupVoice(fileBytes, key)
        }

    /** Plaintext bytes of a group video message: same pipeline as group images. */
    suspend fun videoPlainBytes(message: LocalGroupMessage): ByteArray? = withContext(Dispatchers.Default) plainBytes@{
        pendingVideoBytes[message.id]?.let { return@plainBytes it }
        return@plainBytes groupVideoBytesFromPointer(message.ciphertext, message.groupId)
    }

    /** The video twin of [groupImageBytesFromPointer] (§112.1). */
    suspend fun groupVideoBytesFromPointer(payload: String, groupId: String): ByteArray? =
        withContext(Dispatchers.Default) {
            val pointer = crypto.parseGroupVideoPayload(payload) ?: return@withContext null
            val key = keyVault.keyFor(groupId, pointer.keyVersion) ?: return@withContext null
            val sealedBytes = loadGroupSealedFile(pointer.videoPath) ?: return@withContext null
            crypto.decryptGroupVideo(sealedBytes, key)
        }

    /** Plaintext bytes of a group video's first-frame thumbnail: same pipeline. */
    suspend fun videoThumbBytes(message: LocalGroupMessage): ByteArray? = withContext(Dispatchers.Default) plainBytes@{
        pendingVideoThumbBytes[message.id]?.let { return@plainBytes it }
        return@plainBytes groupVideoThumbBytesFromPointer(message.ciphertext, message.groupId)
    }

    /**
     * The thumbnail twin of [groupVideoBytesFromPointer] (§112.1):
     * the thumbnail is a separate file sealed under the same group
     * key, so the video payload alone opens it.
     */
    suspend fun groupVideoThumbBytesFromPointer(payload: String, groupId: String): ByteArray? =
        withContext(Dispatchers.Default) {
            val pointer = crypto.parseGroupVideoPayload(payload) ?: return@withContext null
            val key = keyVault.keyFor(groupId, pointer.keyVersion) ?: return@withContext null
            val sealedBytes = loadGroupSealedFile(pointer.thumbPath) ?: return@withContext null
            crypto.decryptGroupVideo(sealedBytes, key)
        }

    /** A sealed group attachment file: cipher cache first, then the bucket (cached on the way). */
    private suspend fun loadGroupSealedFile(path: String): ByteArray? {
        val fileName = path.substringAfterLast('/')
        val cacheFile = File(imageCacheDir, fileName)
        if (cacheFile.exists()) {
            runCatching { cacheFile.readBytes() }.getOrNull()?.let { return it }
        }
        val client = Backend.client ?: return null
        val downloaded = runCatching {
            client.storage.from(ChatRepository.BUCKET).downloadAuthenticated(path)
        }.getOrNull() ?: return null
        runCatching { cacheFile.writeBytes(downloaded) }
        return downloaded
    }

    // ---- error classification (same口径 as Moments) ----

    private fun <T> classify(e: Exception, fallback: String): GroupsOutcome<T> {
        com.tuxunchat.android.util.AppLog.record("group", e)
        val rest = e as? RestException
        val code = rest?.error
        val text = ((rest?.description ?: e.message) ?: "")
        // §68 F1: one shared ruler (WriteErrorLogic), same as
        // Moments — a 42501 is the server missing a setup step
        // (its own honest line), NeedsUpgrade is reserved for a
        // table/column that genuinely does not exist.
        return when (WriteErrorLogic.kind(code, text, NetErrorLogic.isNetworkError(e))) {
            WriteErrorKind.PERMISSION_DENIED ->
                GroupsOutcome.Failed(Str.get(R.string.write_permission_denied))
            WriteErrorKind.SCHEMA_MISSING -> GroupsOutcome.NeedsUpgrade
            WriteErrorKind.NETWORK ->
                GroupsOutcome.Failed(Str.get(R.string.common_network_error))
            else -> GroupsOutcome.Failed(fallback)
        }
    }

    private fun rawMessage(e: Exception): String =
        ((e as? RestException)?.description ?: e.message ?: "").lowercase()


    companion object {
        const val FETCH_LIMIT = 300L
        const val PLAIN_CACHE_MAX = 512
    }
}
