package com.tuxunchat.android.data

import kotlinx.serialization.json.put
import android.content.Context
import com.tuxunchat.android.crypto.IdentityKeyPair
import com.tuxunchat.android.util.AppLog
import com.tuxunchat.android.crypto.KeyVault
import com.tuxunchat.android.crypto.MessageCrypto
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.decodeRecordOrNull
import io.github.jan.supabase.realtime.postgresChangeFlow
import io.github.jan.supabase.realtime.realtime
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Chat orchestration: local store + PostgREST sync + Realtime +
 * receipts + encrypted image files in the chat-images bucket.
 *
 * The server only ever sees ciphertext (see schema.sql): text bodies
 * are crypto_box payloads, images are secretbox-sealed files whose
 * one-time key is box-wrapped for the peer.
 */
class ChatRepository(
    private val store: LocalChatStore,
    private val vault: KeyVault,
    private val crypto: MessageCrypto,
    private val friends: FriendsRepository,
    context: Context,
    private val notifier: com.tuxunchat.android.util.MessageNotifier? = null,
    private val settings: com.tuxunchat.android.settings.SettingsStore? = null,
    private val remarksProvider: () -> Map<String, String> = { emptyMap() },
    /** §118.1: the unclaimed-transfer store (null in tests that never wire it). */
    private val pendingTransfersProvider: () -> PendingTransfersStore? = { null },
    private val isForeground: () -> Boolean = { true },
    /** §71 F3: true while a call owns the screen (wired to the call controller). */
    private val callActiveProvider: () -> Boolean = { false }
) {

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            com.tuxunchat.android.util.CrashGuard.backgroundHandler
    )

    /** §79: share-request notices ride the interaction channel (see maybeNotify). */
    private val interactionNotifier =
        com.tuxunchat.android.util.InteractionNotifier(context)
    private val imageCacheDir = File(context.applicationContext.filesDir, "imgcache")
        .apply { mkdirs() }

    private val _totalUnread = MutableStateFlow(0)
    val totalUnread: StateFlow<Int> = _totalUnread

    /**
     * §139.2 F2: the FCM data-message path reads the same two
     * per-conversation gates the Realtime path already uses
     * (muted, strongReminder) without a round trip — a plain
     * read of the in-memory conversation states. When the
     * account is not bound yet (a just-woken process) the store
     * is empty and this returns (false, false): the gates fail
     * open, exactly as the ungated FCM path behaved before.
     */
    fun notifyGatesFor(peerId: String): Pair<Boolean, Boolean> {
        val state = store.convStates.value[peerId]
        return (state?.muted == true) to (state?.strongReminder == true)
    }

    /**
     * Bumped whenever a friendship row addressed to me lands
     * server-side (audit C11): the main screen observes it to refresh
     * the contacts badge and lists without waiting for a tab switch.
     */
    val friendshipChanges = MutableStateFlow(0)

    /** Peer whose conversation is on screen right now, if any. */
    @Volatile
    var openPeerId: String? = null
        private set

    private val peerKeys = ConcurrentHashMap<String, ByteArray>()
    private val plainCache = ConcurrentHashMap<String, String>()

    /** Every public key ever seen per peer + authorization state (§75.3). */
    val peerArchive = PeerKeyArchive(context)
    private val pendingImageBytes = ConcurrentHashMap<String, ByteArray>()
    private val pendingVoiceBytes = ConcurrentHashMap<String, ByteArray>()
    private val pendingVideoBytes = ConcurrentHashMap<String, ByteArray>()
    private val pendingVideoThumbBytes = ConcurrentHashMap<String, ByteArray>()

    @Volatile
    private var syncStartedFor: String? = null

    @Volatile
    private var reconnectWatchFor: String? = null

    private var initialSyncJob: Job? = null
    private var reconnectJob: Job? = null
    private var inboxChannel: io.github.jan.supabase.realtime.RealtimeChannel? = null
    private var friendChannel: io.github.jan.supabase.realtime.RealtimeChannel? = null
    private val realtimeJobs = mutableListOf<Job>()

    private val outboxMutex = Mutex()

    /**
     * §168 F1: rows with a retry already in flight. The 1:1
     * insert carries no client id, so two concurrent retries of
     * the same failed row (double-tap on the red mark, or a
     * manual retry racing the outbox flush) both passed the
     * landed-row read-back and both inserted — the peer got the
     * message twice. The second caller now returns at once;
     * the first retry's outcome stands.
     */
    // §175.8: one send at a time per peer (order), peers never
    // block each other; retry callers share one Deferred.
    private val peerSendMutexes = ConcurrentHashMap<String, Mutex>()
    private val retryDeferreds =
        ConcurrentHashMap<String, kotlinx.coroutines.Deferred<Boolean>>()
    private val lastOutcomeByPeer = ConcurrentHashMap<String, SendOutcome>()

    private fun peerSendMutex(peerId: String): Mutex =
        peerSendMutexes.getOrPut(peerId) { Mutex() }

    /** §175.8: the typed outcome of the last send to [peerId]. */
    fun lastSendOutcomeFor(peerId: String): SendOutcome? =
        lastOutcomeByPeer[peerId]

    fun lastSendFailureFor(peerId: String): SendFailureKind? =
        lastOutcomeByPeer[peerId]?.failureKind

    private suspend fun queuedSend(
        peerId: String,
        block: suspend () -> Boolean
    ): Boolean {
        val accountAtEnqueue = myId()
        return peerSendMutex(peerId).withLock {
            // A send queued under one account must never leave
            // under the next account after a switch.
            if (accountAtEnqueue != null && myId() != accountAtEnqueue) {
                val outcome = SendOutcome.Failed(SendFailureKind.UNKNOWN)
                lastOutcomeByPeer[peerId] = outcome
                lastSendFailure = outcome.kind
                return@withLock false
            }
            val ok = block()
            val outcome = if (ok) {
                SendOutcome.Ok
            } else {
                SendOutcome.Failed(
                    lastSendFailure ?: SendFailureKind.UNKNOWN
                )
            }
            lastOutcomeByPeer[peerId] = outcome
            ok
        }
    }

    /** §173.4: rows that already rang; duplicate delivery stays silent. */
    private val alertedIds = com.tuxunchat.android.util.AlertedIds()

    /**
     * Runs on every (re)connection (§23.2), after this repository's
     * own catch-up pull and outbox flush. Wired by the app container
     * to the group side's catch-up; null in tests.
     */
    @Volatile
    var onReconnected: (suspend () -> Unit)? = null

    /**
     * Fired with a peer id whenever a two-way wipe (§59.14) is
     * newly applied for that pair — by me or observed from the
     * peer (§60 F2: a wipe also clears the pair's draft, which
     * lives in a store this repository does not own). Wired by
     * the app container, same pattern as GroupRepository's
     * onGroupCleared; null in tests.
     */
    @Volatile
    var onConversationWiped: ((String) -> Unit)? = null

    init {
        scope.launch {
            kotlinx.coroutines.flow.combine(
                store.messages, store.convStates, store.dataRowIds
            ) { list, states, dataRows ->
                Triple(list, states, dataRows)
            }.collect { (list, states, dataRows) ->
                val me = myId()
                // The nav badge leaves muted conversations out (§11.4).
                _totalUnread.value = if (me == null) {
                    0
                } else {
                    // §147 F2b: edit rows are not new messages.
                    ChatLogic.totalUnreadBadge(list, me, states, dataRows)
                }
            }
        }
    }

    fun myId(): String? = Backend.client?.auth?.currentUserOrNull()?.id

    private fun myKeyPair(): IdentityKeyPair? = vault.loadKeyPair()

    /**
     * Why the most recent send failed (§19.2); the chat page reads
     * this right after a `false` return to pick its wording, so a
     * server rejection no longer masquerades as a network problem.
     * Reset at the top of every send entry point; null after a
     * successful send.
     */
    @Volatile
    var lastSendFailure: SendFailureKind? = null
        private set

    private fun sendFail(kind: SendFailureKind): Boolean {
        lastSendFailure = kind
        return false
    }

    private fun classifySendError(e: Throwable): SendFailureKind {
        // §174.3: one log point covers every 1:1 send failure.
        AppLog.record("chat-send", e)
        val rest = e as? RestException
        return SendFailureLogic.classify(
            errorCode = rest?.error,
            errorText = rest?.description ?: e.message,
            isIoError = e is java.io.IOException
        )
    }

    // ---- peer keys & decryption (memory only) ----

    /** When each cached peer key was fetched (§74.13 freshness window). */
    private val peerKeyFetchedAt = ConcurrentHashMap<String, Long>()

    /**
     * The peer's current public key.
     *
     * §74.13 rework. The cache used to be write-once: filled at
     * first fetch and trusted for the rest of the account
     * session, so after the peer adopted a new identity every
     * send kept sealing to their OLD key — deliverable-looking
     * messages the peer's new private key could never open, with
     * no recovery short of an account switch. Now the cache
     * carries a fetch stamp and [PeerKeyLogic] decides: inside
     * the freshness window the cache answers; past it (or on
     * [forceRefresh], the decrypt-failure path) the server's
     * current key is fetched and adopted. A failed revalidation
     * falls back to the cached key — offline never makes things
     * worse than the old behaviour. A fetch that replaces a
     * different existing key is a rotation: it is stamped onto
     * the conversation state, and the chat renders the "peer
     * changed their key" system line at that moment.
     */
    suspend fun peerPublicKey(peerId: String, forceRefresh: Boolean = false): ByteArray? {
        val cached = peerKeys[peerId]
        val fetchedAt = peerKeyFetchedAt[peerId] ?: 0L
        if (!PeerKeyLogic.shouldRevalidate(
                hasCached = cached != null,
                fetchedAtMs = fetchedAt,
                nowMs = System.currentTimeMillis(),
                forceRefresh = forceRefresh
            )
        ) {
            return cached
        }
        // §120: the key itself is always read live — a cached
        // publicKey from before a rotation would seal to a dead key.
        val outcome = friends.profileById(peerId, forceRefresh = true)
        val profile = (outcome as? RepoOutcome.Ok)?.value ?: return cached
        if (profile.publicKey.isBlank()) return cached
        val decoded = try {
            Base64.getDecoder().decode(profile.publicKey)
        } catch (e: IllegalArgumentException) {
            return cached
        }
        if (decoded.size != 32) return cached
        val now = System.currentTimeMillis()
        peerKeyFetchedAt[peerId] = now
        // §75.3/§75.6: every observed key is archived. The SEND key
        // (what this function returns) is the last AUTHORIZED key:
        // a never-seen key opens the authorization gate instead of
        // being silently adopted, and a roll-back to a known
        // authorized key is adopted at once with no gate at all.
        val pubB64 = Base64.getEncoder().encodeToString(decoded)
        val rotation = PeerKeyLogic.isRotation(cached, decoded)
        when (peerArchive.record(peerId, pubB64, now)) {
            PeerKeyArchive.RecordOutcome.BASELINE -> {
                peerKeys[peerId] = decoded
            }
            PeerKeyArchive.RecordOutcome.KNOWN -> {
                if (peerArchive.isAuthorized(peerId, pubB64)) {
                    peerKeys[peerId] = decoded
                    if (rotation) {
                        scope.launch {
                            runCatching {
                                store.updateConvState(peerId) {
                                    it.copy(pendingKeyMs = 0L)
                                }
                            }
                        }
                    }
                }
                // Known but still unauthorized: the gate is already
                // open for this era; the send key stays where it was.
            }
            PeerKeyArchive.RecordOutcome.NEW_UNAUTHORIZED -> {
                scope.launch {
                    runCatching {
                        store.updateConvState(peerId) { state ->
                            state.copy(
                                keyRotationMs = now,
                                pendingKeyMs = if (state.pendingKeyMs == 0L) {
                                    now
                                } else {
                                    state.pendingKeyMs
                                },
                                keyGateCardMs = if (state.pendingKeyMs == 0L) {
                                    state.keyGateCardMs + now
                                } else {
                                    state.keyGateCardMs
                                },
                                keyGateHeldAtLastCard = if (state.pendingKeyMs == 0L) {
                                    0
                                } else {
                                    state.keyGateHeldAtLastCard
                                }
                            )
                        }
                    }
                }
            }
        }
        if (rotation && peerArchive.isAuthorized(peerId, pubB64)) {
            scope.launch {
                runCatching {
                    store.updateConvState(peerId) {
                        it.copy(keyRotationMs = now)
                    }
                }
            }
        }
        return peerKeys[peerId]
    }

    /** When the identity key this device holds was born here (§74.9); 0 = original/unknown. */
    fun myKeyBornMs(): Long = vault.keyBornMs()

    // ---- keyring-era decryption (§75.3/§75.6) ----

    /**
     * (mySecret, theirPublic) candidate pairs in try order,
     * AUTHORIZED eras only: the passed [peerKey] (the send key)
     * first, then every authorized archived public, crossed with
     * my current secret first and my ring secrets after. Frozen
     * (pending-era) pairs are never in this list — that is what
     * keeps unauthorized-era content sealed in the UI.
     */
    private fun authorizedCandidates(
        peerId: String,
        peerKey: ByteArray
    ): List<Pair<ByteArray, ByteArray>> {
        val myPairs = vault.allPairs()
        if (myPairs.isEmpty()) return emptyList()
        val pubs = mutableListOf<ByteArray>()
        fun addPub(bytes: ByteArray) {
            if (pubs.none { it.contentEquals(bytes) }) pubs += bytes
        }
        addPub(peerKey)
        for (pubB64 in peerArchive.authorizedPubs(peerId)) {
            PeerKeyArchive.decodeKey(pubB64)?.let { addPub(it) }
        }
        val out = mutableListOf<Pair<ByteArray, ByteArray>>()
        for (pair in myPairs) {
            for (pub in pubs) {
                out += pair.secretKey to pub
            }
        }
        return out
    }

    /** Candidate pairs under the peer's not-yet-authorized keys (frozen check only). */
    private fun pendingCandidates(peerId: String): List<Pair<ByteArray, ByteArray>> {
        val pend = peerArchive.pendingPubs(peerId)
        if (pend.isEmpty()) return emptyList()
        val myPairs = vault.allPairs()
        val out = mutableListOf<Pair<ByteArray, ByteArray>>()
        for (pubB64 in pend) {
            val pub = PeerKeyArchive.decodeKey(pubB64) ?: continue
            for (pair in myPairs) {
                out += pair.secretKey to pub
            }
        }
        return out
    }

    /** Whether this conversation's key gate is open (§75.6). */
    fun gatePending(peerId: String): Boolean =
        peerArchive.pendingPubs(peerId).isNotEmpty()

    enum class OpenState { OPEN, FROZEN, LOCKED }

    /**
     * Classifies one row without surfacing plaintext: OPEN under
     * an authorized era, FROZEN when only the peer's unauthorized
     * new key opens it, LOCKED otherwise.
     */
    fun openState(message: LocalMessage, peerKey: ByteArray): OpenState {
        val me = myId() ?: return OpenState.LOCKED
        val peerId = message.peerId(me)
        for ((secret, pub) in authorizedCandidates(peerId, peerKey)) {
            if (crypto.canOpenPayload(message.ciphertext, secret, pub)) {
                return OpenState.OPEN
            }
        }
        for ((secret, pub) in pendingCandidates(peerId)) {
            if (crypto.canOpenPayload(message.ciphertext, secret, pub)) {
                return OpenState.FROZEN
            }
        }
        return OpenState.LOCKED
    }

    /** Counts this peer's incoming rows currently held by the gate. */
    fun countFrozen(peerId: String, messages: List<LocalMessage>, peerKey: ByteArray): Int =
        messages.count {
            it.senderId == peerId && it.ciphertext.isNotBlank() &&
                openState(it, peerKey) == OpenState.FROZEN
        }

    /**
     * Feeds the latest held count into the gate's card cadence
     * (§75.6): every five further held messages stamp one more
     * authorization card into the timeline.
     */
    suspend fun noteGateHeld(peerId: String, heldCount: Int) {
        store.updateConvState(peerId) { state ->
            if (state.pendingKeyMs == 0L) {
                state
            } else if (KeyGateLogic.shouldStampCard(
                    heldCount, state.keyGateHeldAtLastCard,
                    state.keyGateCardMs.isNotEmpty()
                )
            ) {
                state.copy(
                    keyGateCardMs = state.keyGateCardMs + System.currentTimeMillis(),
                    keyGateHeldAtLastCard = heldCount
                )
            } else {
                state
            }
        }
    }

    /** Plaintext for a text row, or null when it cannot be opened. Memory-cached only. */
    fun decryptText(message: LocalMessage, peerKey: ByteArray): String? {
        plainCache[message.id]?.let { return it }
        val me = myId()
        val candidates = if (me != null) {
            authorizedCandidates(message.peerId(me), peerKey)
        } else {
            val secret = myKeyPair()?.secretKey ?: return null
            listOf(secret to peerKey)
        }
        var plain: String? = null
        for ((secret, pub) in candidates) {
            plain = crypto.decryptText(message.ciphertext, secret, pub)
            if (plain != null) break
        }
        plain ?: return null
        // C10: the cache is memory-only convenience; cap it so a long
        // session cannot grow it without bound.
        if (plainCache.size >= PLAIN_CACHE_MAX) plainCache.clear()
        plainCache[message.id] = plain
        return plain
    }

    /** Media open under the authorized candidate pairs; null when none fits. */
    private fun openMediaWithCandidates(
        message: LocalMessage,
        peerKey: ByteArray,
        open: (secret: ByteArray, pub: ByteArray) -> ByteArray?
    ): ByteArray? {
        val me = myId() ?: return null
        for ((secret, pub) in authorizedCandidates(message.peerId(me), peerKey)) {
            open(secret, pub)?.let { return it }
        }
        return null
    }

    /**
     * The v2 envelope view of a text row (design card §12.1): body,
     * optional quote and the forwarded flag, split from the decrypted
     * plaintext. Null when the row cannot be opened at all.
     */
    fun decryptEnvelope(message: LocalMessage, peerKey: ByteArray): TextEnvelope.Decoded? {
        val decoded = decryptText(message, peerKey)?.let { TextEnvelope.decode(it) }
        // §147 F2b: an edit row carries no new message — record its
        // id so list aggregation skips it for sorting and unread
        // counting. Temp-room rows never reach the ordinary list, so
        // they are not recorded. The store dedups and writes only on
        // first sight, so repeat decrypts cost nothing.
        if (decoded?.isMsgEdit == true && message.tempId == null &&
            message.id !in store.dataRowIds.value
        ) {
            scope.launch { store.markDataRow(message.id) }
        }
        return decoded
    }

    // ---- the authorization gate's approval + history re-share (§75.6/§75.7) ----

    /** Outcome of one history re-share sweep; counts are reported to the user as-is. */
    data class ReshareReport(
        val updated: Int,
        val failed: Int,
        /** True when the reshare RPC is not on the server yet (schema-v16 not run). */
        val rpcMissing: Boolean
    )

    /**
     * Authorizes every pending-era key of [peerId] and re-shares
     * this conversation's history to the peer's current key:
     * each row I can open is re-sealed under (their new public,
     * my current secret) and its ciphertext replaced through the
     * reshare_message RPC (schema-v16 — the messages guard makes
     * ciphertext immutable to direct updates, RPC included in the
     * count when it is missing). Rows in temp rooms, recalled
     * rows and synthetic rows are never re-shared. Local rows are
     * updated only for rows the server confirmed.
     */
    suspend fun authorizePeerKey(peerId: String): ReshareReport {
        val client = Backend.client ?: return ReshareReport(0, 0, rpcMissing = true)
        val me = myId() ?: return ReshareReport(0, 0, rpcMissing = false)
        peerArchive.authorizeAll(peerId)
        // Adopt the server's current key as the send key now that
        // every era of this peer is authorized.
        val newPub = peerPublicKey(peerId, forceRefresh = true)
            ?: peerArchive.authorizedPubs(peerId).lastOrNull()
                ?.let { PeerKeyArchive.decodeKey(it) }
            ?: return ReshareReport(0, 0, rpcMissing = false)
        store.updateConvState(peerId) {
            it.copy(pendingKeyMs = 0L, keyGateCardMs = emptyList(), keyGateHeldAtLastCard = 0)
        }
        val myPair = vault.loadKeyPair() ?: return ReshareReport(0, 0, rpcMissing = false)
        plainCache.clear()
        var updated = 0
        var failed = 0
        var rpcMissing = false
        val rows = store.messages.value.filter {
            it.peerId(me) == peerId && it.tempId == null &&
                it.recalledAt == null && it.ciphertext.isNotBlank() &&
                !it.isFriendNotice() && !it.isWipeNotice() &&
                !it.isKeyRotationNotice() && !it.isKeyGateCard() &&
                !it.id.startsWith(LocalChatStore.LOCAL_ID_PREFIX)
        }
        for (row in rows) {
            val sealed = resealRow(row, newPub, myPair) ?: continue
            if (sealed == row.ciphertext) continue
            val result = runCatching {
                val response = client.postgrest.rpc(
                    "reshare_message",
                    kotlinx.serialization.json.buildJsonObject {
                        put("p_message_id", row.id)
                        put("p_ciphertext", sealed)
                    }
                )
                response.decodeAsOrNull<Boolean>()
                    ?: (response.data.trim().trim('"') == "true")
            }
            when {
                result.getOrNull() == true -> {
                    store.updateLocal(row.id) { it.copy(ciphertext = sealed) }
                    updated++
                }
                result.isFailure -> {
                    failed++
                    val text = result.exceptionOrNull()?.message.orEmpty()
                    if (text.contains("reshare_message") &&
                        (text.contains("404") || text.contains("PGRST202"))
                    ) {
                        rpcMissing = true
                    }
                }
                else -> failed++
            }
        }
        return ReshareReport(updated, failed, rpcMissing)
    }

    /**
     * Re-seals one row under (peer's new public, my current pair):
     * text rows re-encrypt their decrypted envelope string; media
     * rows re-wrap their one-time key. Null when no authorized
     * candidate pair opens the row (its era is not ours to give).
     */
    private fun resealRow(
        row: LocalMessage,
        newPub: ByteArray,
        myPair: IdentityKeyPair
    ): String? {
        val me = myId() ?: return null
        val peerId = row.peerId(me)
        val sendKey = peerKeys[peerId] ?: newPub
        if (MessageCrypto.isTextPayload(row.ciphertext)) {
            val plain = decryptText(row, sendKey) ?: return null
            return runCatching {
                crypto.encryptText(plain, myPair.secretKey, newPub)
            }.getOrNull()
        }
        for ((secret, pub) in authorizedCandidates(peerId, sendKey)) {
            val rewrapped = crypto.rewrapMediaPayload(
                row.ciphertext, secret, pub, myPair.secretKey, newPub
            )
            if (rewrapped != null) return rewrapped
        }
        return null
    }

    // ---- sync ----

    /** Starts the initial pull + realtime subscription once per account. */
    fun startSync() {
        val client = Backend.client ?: return
        val me = myId() ?: return
        // The reconnect watch stands outside the once-per-account
        // guard: its loop exits when the account unbinds, and a
        // later login of the same account (same process) must be
        // able to start it again.
        startReconnectWatch(client, me)
        if (syncStartedFor == me) {
            // §174.4: startSync doubles as the foreground-return
            // outbox trigger (MainActivity ON_START calls it).
            scope.launch {
                runCatching { flushOutbox() }.onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    AppLog.record("chat-outbox", it)
                }
            }
            return
        }
        syncStartedFor = me
        initialSyncJob = scope.launch {
            runCatching { fetchAndMerge(client, me) }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                AppLog.record("chat-sync", it)
            }
            if (SyncOwnership.isCurrent(me, AccountScope.currentUid)) {
                // A subscription failure degrades to pull-only; it
                // must never escape this launch (§27.2).
                runCatching { subscribeRealtime(client, me) }.onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    AppLog.record("chat-realtime", it)
                }
            }
            runCatching { flushOutbox() }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                AppLog.record("chat-outbox", it)
            }
        }
    }

    /**
     * Drops every piece of in-memory state this repository holds
     * for the outgoing account (audit D1/D19, design card §32.4):
     * decrypted plaintext, peer keys, pending attachment bytes,
     * sender names, the open-conversation pointer and the unread
     * total. Subscriptions are NOT touched here — they live for
     * the process (§27.2) and their collectors drop rows that do
     * not belong to the currently bound account. Called by the app
     * container on every account bind, BEFORE the new account's
     * stores are bound, so nothing of the old account can bleed
     * into the new one's session.
     */
    fun resetSessionState() {
        openPeerId = null
        peerKeys.clear()
        peerKeyFetchedAt.clear()
        plainCache.clear()
        pendingImageBytes.clear()
        pendingVoiceBytes.clear()
        pendingVideoBytes.clear()
        pendingVideoThumbBytes.clear()
        senderNames.clear()
        lastSendFailure = null
        _totalUnread.value = 0
    }

    /**
     * Stops every sync owned by the current account (audit D1):
     * collect jobs are cancelled, channels are unsubscribed AND
     * removed, the subscription registration is released (so the
     * same account can subscribe afresh when it returns — the old
     * version unsubscribed without unregistering, which muted a
     * returning account for the rest of the process), and the
     * in-memory state is dropped via [resetSessionState].
     */
    fun stopSync() {
        val stoppedFor = syncStartedFor
        syncStartedFor = null
        reconnectWatchFor = null
        initialSyncJob?.cancel()
        initialSyncJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        synchronized(realtimeJobs) {
            realtimeJobs.forEach { it.cancel() }
            realtimeJobs.clear()
        }
        val channels = listOfNotNull(inboxChannel, friendChannel)
        inboxChannel = null
        friendChannel = null
        if (stoppedFor != null) {
            subscriptionRegistry.unregister(stoppedFor)
        }
        if (channels.isNotEmpty()) {
            scope.launch {
                channels.forEach { channel ->
                    runCatching { channel.unsubscribe() }
                    runCatching {
                        Backend.client?.realtime?.removeChannel(channel)
                    }
                }
            }
        }
        resetSessionState()
    }

    /** Pull-to-refresh: re-pull both directions and merge. */
    suspend fun syncNow() {
        val client = Backend.client ?: return
        val me = myId() ?: return
        fetchAndMerge(client, me)
        runCatching { flushOutbox() }
    }

    /**
     * The reconnect supervisor (§23.2): one loop per account that
     * watches the realtime socket. While it is down, the loop waits
     * out the [OutboxLogic] backoff ladder and asks realtime to
     * connect again; every arrival at CONNECTED (first connect
     * included) runs the catch-up — pull what was missed, flush the
     * outbox, then let the group side catch up too. The loop serves
     * only the account it started for: once another account binds
     * (or none does), it exits instead of working for a stranger —
     * the audit-D1 trap.
     */
    private fun startReconnectWatch(
        client: io.github.jan.supabase.SupabaseClient,
        me: String
    ) {
        if (reconnectWatchFor == me) return
        reconnectWatchFor = me
        reconnectJob = scope.launch {
            var attempt = 0
            var wasConnected =
                client.realtime.status.value == Realtime.Status.CONNECTED
            while (true) {
                if (syncStartedFor != me || AccountScope.currentUid != me) break
                if (client.realtime.status.value == Realtime.Status.CONNECTED) {
                    if (!wasConnected) {
                        wasConnected = true
                        runCatching { fetchAndMerge(client, me) }
                        runCatching { flushOutbox() }
                        runCatching { onReconnected?.invoke() }
                    }
                    attempt = 0
                    delay(RECONNECT_POLL_MS)
                } else {
                    wasConnected = false
                    delay(OutboxLogic.backoffMs(attempt))
                    attempt++
                    if (syncStartedFor != me || AccountScope.currentUid != me) break
                    runCatching { client.realtime.connect() }
                }
            }
            // Allow a later login of this same account to start a
            // fresh watch (see startSync).
            if (reconnectWatchFor == me) reconnectWatchFor = null
        }
    }

    /**
     * Re-sends this account's failed rows, oldest first (§23.2).
     * The queue is the store itself: rows still marked failed. A
     * row only leaves the failed state through a real send — until
     * then it keeps its red mark and never pretends to be sent.
     * Stops at the round's first failure (order is preserved and a
     * dead server is not hammered) and the moment the account
     * changes under it — with one exception (§62 F7): a row the
     * server permanently rejects is skipped for the round, its
     * conversation with it, so it cannot starve the rows behind
     * it forever.
     */
    suspend fun flushOutbox() {
        val me = myId() ?: return
        if (AccountScope.currentUid != me) return
        if (!outboxMutex.tryLock()) return
        try {
            val candidates = store.messages.value
                .filter { it.failed && !it.pending && it.senderId == me }
                .map { OutboxLogic.Entry(it.id, it.senderId, it.createdMs) }
            // §62 F7: conversations whose row failed permanently
            // this round — their later rows wait for the next
            // round rather than jumping the dead one.
            val blockedPeers = mutableSetOf<String>()
            for (entry in OutboxLogic.pickRetryable(candidates, me)) {
                if (AccountScope.currentUid != me || myId() != me) break
                val row = store.messages.value.firstOrNull { it.id == entry.id }
                    ?: continue
                if (!row.failed || row.pending) continue
                if (row.peerId(me) in blockedPeers) continue
                val sent = runCatching { retrySend(row) }.getOrDefault(false)
                if (!sent) {
                    if (OutboxLogic.maySkipFailedRow(
                            lastSendFailureFor(row.peerId(me)) ?: lastSendFailure
                        )) {
                        blockedPeers += row.peerId(me)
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

    private suspend fun fetchAndMerge(client: io.github.jan.supabase.SupabaseClient, me: String) {
        val rows = mutableListOf<MessageRow>()
        rows += selectMessages(client) { eq("recipient_id", me) }
        rows += selectMessages(client) { eq("sender_id", me) }
        if (!SyncOwnership.isCurrent(me, AccountScope.currentUid)) return
        val ownedRows = rows.filter {
            SyncOwnership.ownsDirectRow(me, AccountScope.currentUid, it.senderId, it.recipientId)
        }
        // §174.4: capture local stamps BEFORE the merge so a
        // read/delivered stamp that never reached the server
        // (offline markRead, swallowed failure) can be re-sent.
        // The old code only ever stamped readAt==null rows, so a
        // lost stamp was lost forever and the peer saw "unread"
        // (and burn timers never started) permanently.
        val localStamps = store.messages.value.associate {
            it.id to (it.readAt to it.deliveredAt)
        }
        store.mergeServerRows(ownedRows)
        runCatching { reconcileReceipts(client, me, ownedRows, localStamps) }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                AppLog.record("chat-receipt-reconcile", it)
            }
        // §59.14/§59.16 housekeeping rides the same pull: apply
        // any two-way wipe a peer started, then burn what expired.
        runCatching { applyWipes(client, me) }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            AppLog.record("chat-wipe", it)
        }
        runCatching { sweepBurns() }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            AppLog.record("chat-burn", it)
        }
        // Anything that reached this device gets its delivered stamp.
        markDeliveredBatch(
            ownedRows.filter { it.recipientId == me && it.deliveredAt == null }
        )
        // §174.4: an open conversation in the BACKGROUND is not
        // being read — no read receipt until foreground return.
        if (isForeground()) openPeerId?.let { markRead(it) }
    }

    /**
     * §174.4: re-send read/delivered stamps that exist locally
     * but not on the server rows just pulled. Read stamps honour
     * the receipts switch (fail-closed); delivered always travels.
     */
    private suspend fun reconcileReceipts(
        client: io.github.jan.supabase.SupabaseClient,
        me: String,
        serverRows: List<MessageRow>,
        localStamps: Map<String, Pair<String?, String?>>
    ) {
        val readIds = mutableListOf<String>()
        val deliveredIds = mutableListOf<String>()
        for (row in serverRows) {
            if (row.recipientId != me || row.senderId == me) continue
            val local = localStamps[row.id] ?: continue
            if (row.readAt == null && local.first != null && row.tempId == null) {
                readIds += row.id
            }
            if (row.deliveredAt == null && local.second != null) {
                deliveredIds += row.id
            }
        }
        if (readIds.isEmpty() && deliveredIds.isEmpty()) return
        val receiptsOn = settings?.let {
            runCatching { it.sendReadReceipts.first() }
                .getOrDefault(false)
        } ?: true
        val stamp = ChatLogic.nowIso()
        if (receiptsOn) {
            for (chunk in ReceiptStampPlan.chunked(readIds)) {
                runCatching {
                    client.from("messages").update({
                        set("read_at", stamp)
                    }) {
                        filter {
                            isIn("id", chunk)
                            filter("read_at", FilterOperator.IS, "null")
                        }
                    }
                }.onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    AppLog.record("chat-receipt", it)
                }
            }
        }
        for (chunk in ReceiptStampPlan.chunked(deliveredIds)) {
            runCatching {
                client.from("messages").update({
                    set("delivered_at", stamp)
                }) {
                    filter {
                        isIn("id", chunk)
                        filter("delivered_at", FilterOperator.IS, "null")
                    }
                }
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                AppLog.record("chat-receipt", it)
            }
        }
    }

    private suspend fun selectMessages(
        client: io.github.jan.supabase.SupabaseClient,
        buildFilter: io.github.jan.supabase.postgrest.query.filter.PostgrestFilterBuilder.() -> Unit
    ): List<MessageRow> = try {
        client.from("messages").select {
            filter(buildFilter)
            // B3: newest first. With a bare limit the database is
            // free to return the OLDEST rows, silently dropping the
            // newest messages once a pair passes the cap.
            order("created_at", Order.DESCENDING)
            limit(FETCH_LIMIT)
        }.decodeList<MessageRow>()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // §174.3: a failed pull must at least leave a trace —
        // it used to be indistinguishable from "no messages".
        AppLog.record("chat-fetch", e)
        emptyList()
    }

    /** Accounts this process already holds live subscriptions for (§27.2). */
    private val subscriptionRegistry =
        com.tuxunchat.android.util.SubscriptionRegistry()

    private suspend fun subscribeRealtime(
        client: io.github.jan.supabase.SupabaseClient,
        me: String
    ) {
        // Idempotent per account (§27.2): supabase-kt caches channels
        // by name and a joined channel refuses postgresChangeFlow —
        // re-running this for an account that is already subscribed
        // threw exactly that IllegalStateException into the crash
        // record. The collectors below drop events for accounts that
        // are not current, so a reused subscription is safe.
        if (!subscriptionRegistry.register(me)) return
        try {
            subscribeRealtimeFresh(client, me)
        } catch (e: Exception) {
            // Roll the registration back so a later startSync can
            // retry instead of leaving this account muted forever.
            subscriptionRegistry.unregister(me)
            throw e
        }
    }

    private suspend fun subscribeRealtimeFresh(
        client: io.github.jan.supabase.SupabaseClient,
        me: String
    ) {
        runCatching { client.realtime.connect() }
        val channel = client.channel("chat-inbox-$me")
        val inserts = channel.postgresChangeFlow<PostgresAction.Insert>("public") {
            table = "messages"
            filter("recipient_id", FilterOperator.EQ, me)
        }
        val updates = channel.postgresChangeFlow<PostgresAction.Update>("public") {
            table = "messages"
            filter("sender_id", FilterOperator.EQ, me)
        }
        // Recalls land as UPDATEs on rows I received (§17.6): without
        // this second subscription the recipient only learns about a
        // recall on the next manual pull.
        val updatesForMe = channel.postgresChangeFlow<PostgresAction.Update>("public") {
            table = "messages"
            filter("recipient_id", FilterOperator.EQ, me)
        }
        inboxChannel = channel
        runCatching { channel.subscribe() }
        synchronized(realtimeJobs) {
            realtimeJobs += scope.launch {
                inserts.collect { action ->
                    // §174.3: one bad row must not kill the collector.
                    runCatching {
                        val row = action.decodeRecordOrNull<MessageRow>()
                            ?: return@runCatching
                        if (SyncOwnership.ownsDirectRow(
                                me, AccountScope.currentUid, row.senderId, row.recipientId
                            )
                        ) {
                            onIncomingRow(row)
                        }
                    }.onFailure {
                        if (it is kotlinx.coroutines.CancellationException) throw it
                        AppLog.record("chat-realtime-row", it)
                    }
                }
            }
            realtimeJobs += scope.launch {
                updates.collect { action ->
                    val row = action.decodeRecordOrNull<MessageRow>()
                        ?: return@collect
                    if (SyncOwnership.ownsDirectRow(
                            me, AccountScope.currentUid, row.senderId, row.recipientId
                        )
                    ) {
                        store.mergeServerRows(listOf(row))
                    }
                }
            }
            realtimeJobs += scope.launch {
                updatesForMe.collect { action ->
                    val row = action.decodeRecordOrNull<MessageRow>()
                        ?: return@collect
                    if (SyncOwnership.ownsDirectRow(
                            me, AccountScope.currentUid, row.senderId, row.recipientId
                        )
                    ) {
                        store.mergeServerRows(listOf(row))
                    }
                }
            }
        }
        // C11: friend requests had no realtime path at all — a new
        // request only surfaced on the next manual refresh. The
        // friendships table joins the realtime publication in
        // schema-v5; until it runs, this subscription simply never
        // fires and the tab-switch refresh still covers it.
        val friendChannelRef = client.channel("friendships-$me")
        val friendInserts = friendChannelRef.postgresChangeFlow<PostgresAction.Insert>("public") {
            table = "friendships"
            filter("addressee_id", FilterOperator.EQ, me)
        }
        // §28.8: the mirror image — an UPDATE on a row I requested
        // is the other side accepting me. It bumps the same counter,
        // so the list reloads friendships and the establishment
        // observer in the store can stamp the new-friend notice.
        val friendUpdates = friendChannelRef.postgresChangeFlow<PostgresAction.Update>("public") {
            table = "friendships"
            filter("requester_id", FilterOperator.EQ, me)
        }
        // §136.1 F1: a withdrawal or a rejection is a DELETE, not
        // an UPDATE — without this leg the open request list (and
        // the tab badge) only refreshed on re-entry for those two
        // cases, while inserts/updates already bumped live (C11).
        // Same shape as audit D14's member-delete flow on
        // group_members; the payload is never read, only the bump.
        // If the server never delivers deletes, the page still
        // refreshes on entry and accepting a withdrawn row fails
        // honestly (65 F3 verify), so this leg can only help.
        val friendDeletes = friendChannelRef.postgresChangeFlow<PostgresAction.Delete>("public") {
            table = "friendships"
            filter("addressee_id", FilterOperator.EQ, me)
        }
        val friendDeletesMine = friendChannelRef.postgresChangeFlow<PostgresAction.Delete>("public") {
            table = "friendships"
            filter("requester_id", FilterOperator.EQ, me)
        }
        friendChannel = friendChannelRef
        runCatching { friendChannelRef.subscribe() }
        synchronized(realtimeJobs) {
            realtimeJobs += scope.launch {
                friendInserts.collect {
                    if (SyncOwnership.isCurrent(me, AccountScope.currentUid)) {
                        friendshipChanges.value += 1
                    }
                }
            }
            realtimeJobs += scope.launch {
                friendUpdates.collect {
                    if (SyncOwnership.isCurrent(me, AccountScope.currentUid)) {
                        friendshipChanges.value += 1
                    }
                }
            }
            realtimeJobs += scope.launch {
                friendDeletes.collect {
                    if (SyncOwnership.isCurrent(me, AccountScope.currentUid)) {
                        friendshipChanges.value += 1
                    }
                }
            }
            realtimeJobs += scope.launch {
                friendDeletesMine.collect {
                    if (SyncOwnership.isCurrent(me, AccountScope.currentUid)) {
                        friendshipChanges.value += 1
                    }
                }
            }
        }
    }

    private val senderNames = ConcurrentHashMap<String, String>()

    private suspend fun onIncomingRow(row: MessageRow) {
        val me = myId() ?: return
        // Verify BEFORE the merge (audit D1): the old code merged
        // first and checked the recipient afterwards, which is how
        // an old account's row could be persisted under a new one.
        if (!SyncOwnership.ownsDirectRow(
                me, AccountScope.currentUid, row.senderId, row.recipientId
            )
        ) {
            return
        }
        if (row.recipientId != me) return
        store.mergeServerRows(listOf(row))
        // Self-chat rows (§17.6) are mine on both ends: no receipts,
        // no notification, no unread — the merge above is all they need.
        if (row.senderId == me) return
        markDelivered(row)
        // §62 F1: a temp-room row is discreet by design (§59.17) —
        // it never raises an ordinary notification (the tap would
        // land in the ordinary conversation, where this row is not
        // shown) and it is never marked read from here, not even
        // when the ordinary conversation with its sender is open;
        // the room screen stamps its own rows (markTempRoomRead).
        // The delivered stamp above stays: arrival is a fact.
        if (row.tempId != null) return
        // §174.4: background + chat page still open used to send
        // a read receipt AND ring the notification. The receipt
        // waits for foreground; the notification stays.
        if (openPeerId == row.senderId && isForeground()) {
            markRead(row.senderId)
        }
        maybeNotify(row, me)
    }

    /**
     * Posts the local notification for a fresh incoming row when the
     * rules say so (see NotifyRules): never for the conversation that
     * is on screen in the foreground, never with any content in it.
     */
    private suspend fun maybeNotify(row: MessageRow, me: String) {
        val notifier = notifier ?: return
        val enabled = settings?.let {
            // §174.3: unreadable setting fails closed, not open.
            runCatching { it.notificationsEnabled.first() }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    AppLog.record("chat-notify-setting", it)
                }.getOrDefault(false)
        } ?: true
        val quiet = settings?.let {
            runCatching {
                it.quietHoursActiveNow(
                    java.util.Calendar.getInstance()
                        .get(java.util.Calendar.HOUR_OF_DAY)
                )
            }.getOrDefault(false)
        } ?: false
        val should = com.tuxunchat.android.util.NotifyRules.shouldNotify(
            appInForeground = isForeground(),
            openPeerId = openPeerId,
            senderId = row.senderId,
            recipientId = row.recipientId,
            myId = me,
            alreadyRead = row.readAt != null,
            createdMs = ChatLogic.parseIsoMs(row.createdAt),
            nowMs = System.currentTimeMillis(),
            notificationsEnabled = enabled,
            permissionGranted = notifier.permissionGranted(),
            conversationMuted = store.convStates.value[row.senderId]?.muted == true,
            quietHoursActive = quiet,
            inCall = callActiveProvider(),
            strongReminder =
                store.convStates.value[row.senderId]?.strongReminder == true
        )
        if (!should) return
        // §147 F2b: decrypt the row BEFORE notifying — an edit row
        // carries no new message, so it must not post a "X 发来一条
        // 消息" notification. The same decoded value feeds the
        // share-request / transfer notes below, so this is not a
        // second decrypt. A row that cannot be opened still
        // notifies as today (fail open).
        val opened = runCatching {
            val local = store.messages.value.firstOrNull { it.id == row.id }
                ?: return@runCatching null
            // §120: the sender's key for decrypting a share request
            // is read live, never from the profile cache.
            val profile = (friends.profileById(row.senderId, forceRefresh = true) as? RepoOutcome.Ok)?.value
                ?: return@runCatching null
            val keyBytes = runCatching {
                java.util.Base64.getDecoder().decode(profile.publicKey)
            }.getOrNull() ?: return@runCatching null
            local to decryptEnvelope(local, keyBytes)
        }.getOrNull()
        val decoded = opened?.second
        if (decoded?.isMsgEdit == true) return
        // §173.4: same row delivered twice rings once.
        if (!alertedIds.firstTime(row.id)) return
        val strong =
            store.convStates.value[row.senderId]?.strongReminder == true
        val rawName = senderNames[row.senderId] ?: run {
            val outcome = friends.profileById(row.senderId)
            val shown = (outcome as? RepoOutcome.Ok)?.value?.shownName
            if (shown != null) senderNames[row.senderId] = shown
            shown
        }
        // My local remark wins over the nickname here too (§13.2);
        // resolved per notification so a remark edit takes effect
        // immediately instead of sticking to the cached nickname.
        val name = rawName?.let {
            DisplayNames.resolveName(it, remarksProvider()[row.senderId])
        }
        // §76.1: a strong-reminder peer posts on the loud channel.
        if (strong) {
            notifier.notifyStrongIncoming(row.senderId, name)
        } else {
            notifier.notifyIncoming(row.senderId, name)
        }
        // §79: a screen-share request ALSO raises the interaction
        // notice — the same treatment a friend request gets — so it
        // is findable outside the conversation. Same gates as the
        // message notification above (this runs only after
        // shouldNotify passed); the notice names the requester and
        // the kind, never any content. Reuses the decrypt above:
        // an edit row never reaches here (returned above), and it
        // can be neither a share request nor a transfer.
        val local = opened?.first
        if (decoded != null && local != null) {
            runCatching {
                if (decoded.isShareReq) {
                    interactionNotifier.notify(
                        com.tuxunchat.android.util.InteractionNotifier.Kind.SHARE_REQUEST,
                        row.senderId,
                        name
                    )
                }
                // §118.1: an unclaimed transfer is noted for the list
                // flag — same decrypt, zero extra crypto. Only the
                // arrival is noted; the cache decides whether it is
                // still pending (claim / refund end it there).
                if (decoded.isTransfer && decoded.transferId != null) {
                    pendingTransfersProvider()?.noteTransfer(
                        row.senderId, decoded.transferId, local.createdMs
                    )
                }
            }
        }
    }

    // ---- opening a conversation ----

    suspend fun openConversation(peerId: String) {
        openPeerId = peerId
        notifier?.cancelFor(peerId)
        val client = Backend.client ?: return
        val me = myId() ?: return
        val rows = mutableListOf<MessageRow>()
        rows += selectMessages(client) {
            eq("sender_id", me)
            eq("recipient_id", peerId)
        }
        rows += selectMessages(client) {
            eq("sender_id", peerId)
            eq("recipient_id", me)
        }
        if (!SyncOwnership.isCurrent(me, AccountScope.currentUid)) return
        val ownedRows = rows.filter {
            SyncOwnership.ownsDirectRow(me, AccountScope.currentUid, it.senderId, it.recipientId)
        }
        store.mergeServerRows(ownedRows)
        markDeliveredBatch(
            ownedRows.filter { it.recipientId == me && it.deliveredAt == null }
        )
        markRead(peerId)
    }

    /** §174.4: foreground gate shared with the chat page. */
    fun foregroundNow(): Boolean = isForeground()

    fun closeConversation() {
        openPeerId = null
    }

    // ---- receipts ----

    private suspend fun markDelivered(row: MessageRow) {
        val client = Backend.client ?: return
        val stamp = ChatLogic.nowIso()
        store.updateLocal(row.id) {
            it.copy(deliveredAt = it.deliveredAt ?: stamp)
        }
        runCatching {
            client.from("messages").update({
                set("delivered_at", stamp)
            }) {
                filter {
                    eq("id", row.id)
                    // Audit D18: only stamp rows that have no stamp
                    // yet — a second device (or a replayed realtime
                    // event) must not push delivered_at backwards or
                    // forwards over the first device's stamp.
                    filter("delivered_at", FilterOperator.IS, "null")
                }
            }
        }
    }

    /**
     * Batch delivered stamps for a set of freshly merged rows
     * (§46 F4): one local batch write and one server update per
     * chunk, instead of a full-store rewrite and a round trip per
     * row. The IS-null filter keeps audit D18's rule — a stamp
     * another device already wrote is never overwritten. Single
     * realtime arrivals still use [markDelivered].
     */
    private suspend fun markDeliveredBatch(rows: List<MessageRow>) {
        if (rows.isEmpty()) return
        val client = Backend.client ?: return
        val stamp = ChatLogic.nowIso()
        val ids = rows.map { it.id }
        store.updateLocalMany(ids.toSet()) {
            it.copy(deliveredAt = it.deliveredAt ?: stamp)
        }
        for (chunk in ReceiptStampPlan.chunked(ids)) {
            runCatching {
                client.from("messages").update({
                    set("delivered_at", stamp)
                }) {
                    filter {
                        isIn("id", chunk)
                        filter("delivered_at", FilterOperator.IS, "null")
                    }
                }
            }
        }
    }

    /** Stamps every unread incoming message from [peerId] as read, locally first. */
    suspend fun markRead(peerId: String) {
        // §99.1: a mark-read clears the marked-unread flag first,
        // ahead of the client guard — opening the chat offline
        // still counts as read on this device. The gate keeps the
        // store write out of the common path (updateConvState
        // persists the whole file on every call).
        if (store.convStates.value[peerId]?.markedUnread == true) {
            store.updateConvState(peerId) { it.copy(markedUnread = false) }
        }
        val client = Backend.client ?: return
        val me = myId() ?: return
        val stamp = ChatLogic.nowIso()
        // §31.3.2: with read receipts off, my side still marks the
        // rows read locally (my UI behaves as always) but the read
        // stamp never goes back to the server, so the sender never
        // sees "read". The delivered stamp still goes — it is a
        // different signal and the setting only covers read.
        val receiptsOn = settings?.let {
            // §174.3: privacy fail-closed — an unreadable switch
            // must not send receipts the user may have turned off.
            runCatching { it.sendReadReceipts.first() }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    AppLog.record("chat-receipt-setting", it)
                }.getOrDefault(false)
        } ?: true
        val targets = store.messages.value.filter {
            it.senderId == peerId && it.recipientId == me && it.readAt == null &&
                // §62 F1: temp-room rows are read by entering the
                // room (markTempRoomRead), never as a side effect
                // of opening the ordinary conversation — the peer
                // must not see a read receipt for room messages
                // this device has not actually shown.
                it.tempId == null &&
                !it.id.startsWith(LocalChatStore.LOCAL_ID_PREFIX)
        }
        // §53 F1: being marked read drops the conversation's posted
        // notification in the same breath — the badge and the shade
        // must never disagree about this conversation being read.
        // (Runs even when targets is empty: a notification posted
        // for already-stamped rows is stale by definition.)
        notifier?.cancelFor(peerId)
        if (targets.isEmpty()) return
        // §46 F4: the stamps land as a batch — ONE local write for
        // all targets and ONE server update per stamp kind per
        // chunk. The old per-row loop rewrote the whole store file
        // and made a round trip for every unread row, so opening a
        // conversation with a few hundred unread cost hundreds of
        // both. The end state per row is unchanged, and the IS-null
        // filters keep audit D18's rule per stamp kind.
        store.updateLocalMany(targets.map { it.id }.toSet()) {
            it.copy(
                readAt = it.readAt ?: stamp,
                deliveredAt = it.deliveredAt ?: stamp
            )
        }
        val plan = ReceiptStampPlan.plan(targets)
        if (receiptsOn) {
            for (chunk in ReceiptStampPlan.chunked(plan.needsReadStamp)) {
                runCatching {
                    client.from("messages").update({
                        set("read_at", stamp)
                    }) {
                        filter {
                            isIn("id", chunk)
                            filter("read_at", FilterOperator.IS, "null")
                        }
                    }
                }
            }
        }
        for (chunk in ReceiptStampPlan.chunked(plan.needsDeliveredStamp)) {
            runCatching {
                client.from("messages").update({
                    set("delivered_at", stamp)
                }) {
                    filter {
                        isIn("id", chunk)
                        filter("delivered_at", FilterOperator.IS, "null")
                    }
                }
            }
        }
    }

    /**
     * Stamps the temp room's incoming rows as read (§62 F1): the
     * room's twin of [markRead], called by the room screen while
     * it is showing. Same discipline — local batch first, server
     * stamps chunked behind IS-null filters, and the read stamp
     * stays on this device when read receipts are off (the
     * delivered stamp still travels).
     */
    suspend fun markTempRoomRead(roomId: String, peerId: String) {
        val client = Backend.client ?: return
        val me = myId() ?: return
        val stamp = ChatLogic.nowIso()
        val receiptsOn = settings?.let {
            runCatching { it.sendReadReceipts.first() }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    AppLog.record("chat-receipt-setting", it)
                }.getOrDefault(false)
        } ?: true
        val targets = store.messages.value.filter {
            it.tempId == roomId && it.senderId == peerId &&
                it.recipientId == me && it.readAt == null &&
                !it.id.startsWith(LocalChatStore.LOCAL_ID_PREFIX)
        }
        if (targets.isEmpty()) return
        store.updateLocalMany(targets.map { it.id }.toSet()) {
            it.copy(
                readAt = it.readAt ?: stamp,
                deliveredAt = it.deliveredAt ?: stamp
            )
        }
        val plan = ReceiptStampPlan.plan(targets)
        if (receiptsOn) {
            for (chunk in ReceiptStampPlan.chunked(plan.needsReadStamp)) {
                runCatching {
                    client.from("messages").update({
                        set("read_at", stamp)
                    }) {
                        filter {
                            isIn("id", chunk)
                            filter("read_at", FilterOperator.IS, "null")
                        }
                    }
                }
            }
        }
        for (chunk in ReceiptStampPlan.chunked(plan.needsDeliveredStamp)) {
            runCatching {
                client.from("messages").update({
                    set("delivered_at", stamp)
                }) {
                    filter {
                        isIn("id", chunk)
                        filter("delivered_at", FilterOperator.IS, "null")
                    }
                }
            }
        }
    }

    /** Outcome of a server-side destruction pass (§31.4). */
    data class DestroyServerResult(
        val serverRowsDeleted: Int,
        val serverRowsFailed: Int,
        val filesDeleted: Int
    )

    /**
     * The server half of an export-and-destroy execution (§31.4):
     * deletes the message rows I SENT among [rows] (the only rows
     * the schema-v12 policy lets me delete) and the storage files
     * I uploaded for them; the sealed on-device cache file of every
     * attachment row in [rows] goes too, whichever direction it
     * travelled. Rows the peer sent are never touched server-side —
     * they are the peer's rows; the local store handles my copies.
     * Failures are counted, never hidden: before schema-v12 runs,
     * every row delete fails and lands in [DestroyServerResult.serverRowsFailed].
     */
    suspend fun destroyServerCopies(rows: List<LocalMessage>): DestroyServerResult {
        val me = myId()
        val client = Backend.client
        val myRows = rows.filter {
            it.senderId == me &&
                !it.id.startsWith(LocalChatStore.LOCAL_ID_PREFIX)
        }
        if (client == null || me == null) {
            return DestroyServerResult(0, myRows.size, 0)
        }
        var deleted = 0
        var failed = 0
        for (batch in myRows.chunked(100)) {
            val ok = runCatching {
                client.from("messages").delete {
                    filter { isIn("id", batch.map { it.id }) }
                }
                true
            }.getOrDefault(false)
            if (ok) deleted += batch.size else failed += batch.size
        }
        var files = 0
        val paths = rows.flatMap { attachmentPaths(it.ciphertext) }.distinct()
        for (path in paths) {
            runCatching {
                File(imageCacheDir, path.substringAfterLast('/')).delete()
            }
            // Only files under my own folder are mine to delete
            // (the storage policy enforces the same line).
            if (path.substringBefore('/') == me) {
                val ok = runCatching {
                    client.storage.from(BUCKET).delete(listOf(path))
                    true
                }.getOrDefault(false)
                if (ok) files++
            }
        }
        return DestroyServerResult(deleted, failed, files)
    }

    // ---- sending ----

    suspend fun sendText(
        peerId: String,
        text: String,
        quote: QuoteData? = null,
        forwarded: Boolean = false,
        mentions: List<String> = emptyList(),
        spoilerRanges: List<IntRange> = emptyList(),
        tempId: String? = null,
        // §74.8: a temp room's own burn choice, overriding the
        // (for temp rows, inapplicable) conversation snapshot.
        burnOverride: Int? = null
    ): Boolean = sendEnvelopePlaintext(
        peerId,
        TextEnvelope.encode(text, quote, forwarded, mentions, spoilerRanges = spoilerRanges),
        tempId = tempId,
        burnOverride = burnOverride
    )

    /**
     * Sends a pat (§17.6): a text row whose envelope carries who
     * patted whom. [suffix] is the target's current pat suffix,
     * snapshotted by the caller from the target's profile (§29.3).
     */
    suspend fun sendPat(
        peerId: String,
        fromName: String,
        toName: String,
        targetId: String,
        suffix: String? = null,
        verb: String? = null
    ): Boolean = sendEnvelopePlaintext(
        peerId,
        TextEnvelope.encodePat(fromName, toName, targetId, suffix, verb)
    )

    /** Sends a contact card (§17.6): a text row whose envelope carries the profile snapshot. */
    suspend fun sendContactCard(peerId: String, card: ContactCard): Boolean =
        sendEnvelopePlaintext(peerId, TextEnvelope.encodeCard(card))

    /** Sends the temp-session invite line (§59.17) into the ordinary conversation. */
    suspend fun sendTempInvite(peerId: String, roomId: String): Boolean =
        sendEnvelopePlaintext(peerId, TextEnvelope.encodeTempInvite(roomId))

    /** Sends a location message (§18.11): coordinates + address snapshot in the envelope. */
    suspend fun sendLocation(peerId: String, location: LocationData): Boolean =
        sendEnvelopePlaintext(peerId, TextEnvelope.encodeLocation(location))

    /** Sends a call-log system entry (§18.16) after a call ends. */
    suspend fun sendCallog(peerId: String, subKind: String, durationSec: Int): Boolean =
        sendEnvelopePlaintext(peerId, TextEnvelope.encodeCallLog(subKind, durationSec))

    /** Sends a screen-share request card (§79): the row's own id becomes the request id. */
    /**
     * Edits one of my text messages (§113.1): sends a data row
     * naming the target and carrying the replacement text. The
     * row itself never renders — every client holding the rows
     * folds the latest valid edit onto the target locally.
     */
    suspend fun sendMsgEdit(peerId: String, targetId: String, newText: String): Boolean =
        sendEnvelopePlaintext(peerId, TextEnvelope.encodeMsgEdit(targetId, newText))

    suspend fun sendShareReq(peerId: String): Boolean =
        sendEnvelopePlaintext(peerId, TextEnvelope.encodeShareReq())

    /** Declines a screen-share request (§79), referencing the request row's id. */
    suspend fun sendShareRej(peerId: String, requestId: String): Boolean =
        sendEnvelopePlaintext(peerId, TextEnvelope.encodeShareRej(requestId))

    /** Marks a screen-share request as actually started (§79; sharer side only). */
    suspend fun sendShareBegin(peerId: String, requestId: String): Boolean =
        sendEnvelopePlaintext(peerId, TextEnvelope.encodeShareBegin(requestId))

    /** Marks a screen-share request as ended / never connected (§79; sharer side only). */
    suspend fun sendShareEnd(peerId: String, requestId: String): Boolean =
        sendEnvelopePlaintext(peerId, TextEnvelope.encodeShareEnd(requestId))

    /**
     * Sends a TCPay transfer card (§85.3): the server transfer id
     * is the claim key — the card is only the visible face of the
     * pending row the RPC already minted. The caller keeps the
     * transfer id so a failed card send can be retried without
     * re-charging (the money is already deducted server-side).
     */
    suspend fun sendTransfer(
        peerId: String,
        transferId: String,
        amount: Long,
        note: String?
    ): Boolean {
        val ok = sendEnvelopePlaintext(
            peerId,
            TextEnvelope.encodeTransfer(transferId, amount, note)
        )
        // §118.1: only on success — a failed card send must not
        // flag the list for a transfer that never went out.
        if (ok) {
            pendingTransfersProvider()?.noteTransfer(
                peerId, transferId, System.currentTimeMillis()
            )
        }
        return ok
    }

    /**
     * Sends a TCPay packet card (§86.2): the server packet id is
     * the claim key — the card is only the visible face of the
     * packet row the RPC already minted. The caller keeps the
     * packet id so a failed card send can be retried without
     * re-charging (the coins are already deducted server-side).
     */
    suspend fun sendPacket(
        peerId: String,
        packetId: String,
        totalAmount: Long,
        totalCount: Int,
        kind: String,
        skin: String?,
        blessing: String?,
        hasPassword: Boolean = false
    ): Boolean = sendEnvelopePlaintext(
        peerId,
        TextEnvelope.encodePacket(
            packetId, totalAmount, totalCount, kind, skin, blessing, hasPassword
        )
    )

    /** Shared body of every text-row send: seal [plaintext] (already enveloped) and insert. */
    private suspend fun sendEnvelopePlaintext(
        peerId: String,
        plaintext: String,
        tempId: String? = null,
        burnOverride: Int? = null
    ): Boolean = queuedSend(peerId) {
        sendEnvelopePlaintextInner(peerId, plaintext, tempId, burnOverride)
    }

    private suspend fun sendEnvelopePlaintextInner(
        peerId: String,
        plaintext: String,
        tempId: String? = null,
        burnOverride: Int? = null
    ): Boolean {
        lastSendFailure = null
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val keys = myKeyPair() ?: return sendFail(SendFailureKind.KEY)
        val peerKey = peerPublicKey(peerId) ?: return sendFail(SendFailureKind.KEY)
        val payload = try {
            crypto.encryptText(plaintext, keys.secretKey, peerKey)
        } catch (e: Exception) {
            return sendFail(SendFailureKind.KEY)
        }
        val now = System.currentTimeMillis()
        val local = LocalMessage(
            id = LocalChatStore.LOCAL_ID_PREFIX + UUID.randomUUID().toString(),
            senderId = me,
            recipientId = peerId,
            msgType = MessageRow.TYPE_TEXT,
            ciphertext = payload,
            createdAt = ChatLogic.isoOf(now),
            createdMs = now,
            // Burn snapshot (§59.16): the pair's current timer
            // stamps onto the row at send time. Temp rows (§59.17)
            // live under the temp conversation's own 30-day rule;
            // since §74.8 the room may ALSO carry its own burn
            // choice, which the caller passes as [burnOverride] —
            // it, not the conversation timer, stamps temp rows.
            burnSeconds = if (tempId == null) {
                convBurnCache[peerId]?.takeIf { it > 0 }
            } else {
                burnOverride?.takeIf { it > 0 }
            },
            tempId = tempId,
            pending = true
        )
        store.addLocal(local)
        return insertAndSwap(client, local)
    }

    /**
     * Recalls one of my messages (§17.6, reworked §59.15): stamps
     * recalled_at on the server row — no time window since
     * schema-v15 — together with my recall-note decoration parts,
     * and mirrors both locally at once. The peer's client picks
     * the same stamp up through its update channel. Against a
     * pre-v15 server the note column does not exist, so the
     * update falls back to the bare stamp (the note then renders
     * only on my own device, from my local copy).
     */
    suspend fun recall(message: LocalMessage): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        if (message.senderId != me || message.recalledAt != null) return false
        if (message.id.startsWith(LocalChatStore.LOCAL_ID_PREFIX)) return false
        val stamp = ChatLogic.nowIso()
        val note = settings?.let {
            RecallNoteLogic.composeStored(it.recallPrefix.first(), it.recallSuffix.first())
        }
        val withNote = note != null && runCatching {
            client.from("messages").update({
                set("recalled_at", stamp)
                set("recall_note", note)
            }) {
                filter { eq("id", message.id) }
            }
            true
        }.getOrDefault(false)
        val ok = withNote || runCatching {
            client.from("messages").update({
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

    // ---- burn-after-reading (§59.16) ----

    /** The pair's current burn timer in seconds, per peer (0/absent = off). */
    private val convBurnCache = ConcurrentHashMap<String, Int>()

    /** True once a conv_burn read has succeeded this session (schema-v15 live). */
    @Volatile
    var burnCapable: Boolean = false
        private set

    /**
     * Reads the pair's current burn timer from conv_burn and
     * caches it for send-time stamping. Fail-soft: any error
     * (pre-v15 server included) reads as "off" and never throws.
     */
    suspend fun refreshConvBurn(peerId: String): Int {
        val client = Backend.client ?: return convBurnCache[peerId] ?: 0
        val me = myId() ?: return convBurnCache[peerId] ?: 0
        val low = minOf(me, peerId)
        val high = maxOf(me, peerId)
        val seconds = runCatching {
            val rows = client.from("conv_burn").select {
                filter {
                    eq("low_id", low)
                    eq("high_id", high)
                }
            }.decodeList<ConvBurnRow>()
            burnCapable = true
            rows.firstOrNull()?.seconds ?: 0
        }.getOrDefault(convBurnCache[peerId] ?: 0)
        convBurnCache[peerId] = seconds
        return seconds
    }

    fun cachedConvBurn(peerId: String): Int = convBurnCache[peerId] ?: 0

    /**
     * Sets the pair's burn timer: upserts conv_burn and posts the
     * burnset system line so both timelines show who changed it.
     * Returns false when the backend does not have v15 yet.
     */
    suspend fun setConvBurn(peerId: String, seconds: Int, myName: String): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val low = minOf(me, peerId)
        val high = maxOf(me, peerId)
        val ok = runCatching {
            client.from("conv_burn").upsert(
                ConvBurnUpsert(lowId = low, highId = high, seconds = seconds, updatedBy = me)
            ) {
                onConflict = "low_id,high_id"
            }
            true
        }.getOrDefault(false)
        if (!ok) return false
        burnCapable = true
        convBurnCache[peerId] = seconds
        sendEnvelopePlaintext(peerId, TextEnvelope.encodeBurnSet(myName, seconds))
        return true
    }

    /**
     * Deletes every locally-held message whose burn timer has run
     * out (read stamp + seconds in the past) and asks the server
     * to drop the row too. Runs on sync and on entering a chat;
     * cheap and idempotent.
     */
    suspend fun sweepBurns() {
        val me = myId() ?: return
        val now = System.currentTimeMillis()
        val doomed = store.messages.value.filter { message ->
            val burn = message.burnSeconds ?: return@filter false
            val readMs = ChatLogic.parseIsoMs(message.readAt)
            readMs > 0L && readMs + burn * 1000L <= now
        }
        if (doomed.isEmpty()) return
        // §64 F3: one batched local delete (one persist instead
        // of one per row), and the whole deletion + RPC run sits
        // on Default — this sweep is also called from chat pages
        // (main thread), which must not carry N full-file writes.
        withContext(Dispatchers.Default) {
            store.deleteLocalMany(doomed.mapTo(HashSet()) { it.id })
            val client = Backend.client
            for (message in doomed) {
                plainCache.remove(message.id)
                if (client != null &&
                    !message.id.startsWith(LocalChatStore.LOCAL_ID_PREFIX)
                ) {
                    runCatching {
                        client.postgrest.rpc(
                            "burn_expire_message",
                            kotlinx.serialization.json.buildJsonObject {
                                put("p_id", message.id)
                            }
                        )
                    }
                }
            }
        }
    }

    // ---- two-way delete (§59.14) ----

    /** True once a conv_wipes read has succeeded this session (schema-v15 live). */
    @Volatile
    var wipeCapable: Boolean = false
        private set

    /**
     * Wipes the whole conversation with [peerId] on BOTH sides:
     * the security-definer RPC deletes the server rows and media,
     * then the wipe is applied locally at once (the peer's client
     * applies it on its next sync). False when v15 is not live.
     */
    suspend fun wipeConversation(peerId: String): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val ok = runCatching {
            client.postgrest.rpc(
                "wipe_conversation",
                kotlinx.serialization.json.buildJsonObject {
                    put("p_peer", peerId)
                }
            )
            true
        }.getOrDefault(false)
        if (!ok) return false
        wipeCapable = true
        convBurnCache.remove(peerId)
        // §62 F2: the barrier must be the SERVER's wipe moment,
        // not this device's clock — mergeServerRows judges rows
        // by their server created_at against it, so a fast local
        // clock would swallow messages sent right after the wipe
        // (their server stamps fall inside the skew window) and
        // a slow one would leave just-wiped rows standing until
        // the next pull corrected the barrier. Fall back to the
        // local clock only when the read-back yields no stamp.
        val barrierMs = readWipeStampMs(client, me, peerId)
            ?: System.currentTimeMillis()
        store.applyWipe(peerId, me, barrierMs, byMe = true)
        // §66 F1: the conversation's posted notification goes
        // with the wipe — everything it announced is deleted,
        // and the tab badge (its rows are gone) must not
        // disagree with the shade. The §53 family rule
        // (mark-read / delete / leave all cancel) missed the
        // deepest delete of all.
        notifier?.cancelFor(peerId)
        onConversationWiped?.let { hook -> runCatching { hook(peerId) } }
        return true
    }

    /** The server-side wipe moment for one pair (§62 F2); null when unreadable. */
    private suspend fun readWipeStampMs(
        client: io.github.jan.supabase.SupabaseClient,
        me: String,
        peerId: String
    ): Long? {
        val low = minOf(me, peerId)
        val high = maxOf(me, peerId)
        val rows = runCatching {
            client.from("conv_wipes").select {
                filter {
                    eq("low_id", low)
                    eq("high_id", high)
                }
            }.decodeList<ConvWipeRow>()
        }.getOrNull() ?: return null
        return rows.firstOrNull()
            ?.let { ChatLogic.parseIsoMs(it.wipedAt) }
            ?.takeIf { it > 0L }
    }

    /** Pulls conv_wipes for my pairs and applies any new wipe locally. */
    private suspend fun applyWipes(client: io.github.jan.supabase.SupabaseClient, me: String) {
        val rows = runCatching {
            val mine = mutableListOf<ConvWipeRow>()
            mine += client.from("conv_wipes").select {
                filter { eq("low_id", me) }
            }.decodeList<ConvWipeRow>()
            mine += client.from("conv_wipes").select {
                filter { eq("high_id", me) }
            }.decodeList<ConvWipeRow>()
            mine
        }.getOrNull() ?: return
        wipeCapable = true
        for (row in rows) {
            val peer = if (row.lowId == me) row.highId else row.lowId
            val atMs = ChatLogic.parseIsoMs(row.wipedAt)
            if (atMs <= 0L) continue
            // §60 F2: only a wipe newer than the barrier already
            // applied counts as new (and clears the draft).
            val isNew = atMs > (store.convStates.value[peer]?.wipedBeforeMs ?: 0L)
            store.applyWipe(peer, me, atMs, byMe = row.wipedBy == me)
            if (isNew) {
                // §66 F1: the initiator's side cancels in
                // wipeConversation; a fresh wipe learned from
                // sync retires the conversation's posted
                // notification the same way. Only on isNew —
                // replaying an old wipe must not kill a
                // notification posted for the conversation
                // that continued after it.
                notifier?.cancelFor(peer)
                onConversationWiped?.let { hook -> runCatching { hook(peer) } }
            }
        }
    }

    /**
     * Sends a custom sticker (§17.6): sealed exactly like an image
     * (the row is msg_type 'image' with an stk1: pointer), uploaded
     * to the same bucket path convention.
     */
    suspend fun sendSticker(
        peerId: String,
        imageBytes: ByteArray,
        // §74.8: set when the sticker belongs to a temp room, with
        // the room's own burn choice alongside.
        roomTempId: String? = null,
        burnOverride: Int? = null
    ): Boolean = queuedSend(peerId) {
        sendStickerInner(peerId, imageBytes, roomTempId, burnOverride)
    }

    private suspend fun sendStickerInner(
        peerId: String,
        imageBytes: ByteArray,
        // §74.8: set when the sticker belongs to a temp room, with
        // the room's own burn choice alongside.
        roomTempId: String? = null,
        burnOverride: Int? = null
    ): Boolean {
        lastSendFailure = null
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val keys = myKeyPair() ?: return sendFail(SendFailureKind.KEY)
        val peerKey = peerPublicKey(peerId) ?: return sendFail(SendFailureKind.KEY)
        val fileName = UUID.randomUUID().toString() + ".bin"
        val path = "$me/$peerId/$fileName"
        val sealed = try {
            crypto.encryptSticker(imageBytes, path, keys.secretKey, peerKey)
        } catch (e: Exception) {
            return sendFail(SendFailureKind.KEY)
        }
        runCatching { File(imageCacheDir, fileName).writeBytes(sealed.fileBytes) }
        val now = System.currentTimeMillis()
        val tempId = LocalChatStore.LOCAL_ID_PREFIX + UUID.randomUUID().toString()
        val local = LocalMessage(
            id = tempId,
            senderId = me,
            recipientId = peerId,
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = sealed.payload,
            createdAt = ChatLogic.isoOf(now),
            createdMs = now,
            burnSeconds = if (roomTempId == null) {
                convBurnCache[peerId]?.takeIf { it > 0 }
            } else {
                burnOverride?.takeIf { it > 0 }
            },
            tempId = roomTempId,
            pending = true
        )
        pendingImageBytes[tempId] = imageBytes
        store.addLocal(local)
        val uploadError = runCatching {
            client.storage.from(BUCKET).upload(path, sealed.fileBytes)
        }.exceptionOrNull()
        if (uploadError != null) {
            lastSendFailure = classifySendError(uploadError)
            store.updateLocal(tempId) { it.copy(pending = false, failed = true) }
            return false
        }
        return insertAndSwap(client, local)
    }

    /** Plaintext bytes of a sticker message: same pipeline as images. */
    suspend fun stickerPlainBytes(message: LocalMessage, peerKey: ByteArray): ByteArray? = withContext(Dispatchers.Default) plainBytes@{
        pendingImageBytes[message.id]?.let { return@plainBytes it }
        val pointer = crypto.parseStickerPayload(message.ciphertext) ?: return@plainBytes null
        if (myKeyPair() == null) return@plainBytes null
        val sealedBytes = loadSealedFile(pointer.path) ?: return@plainBytes null
        return@plainBytes openMediaWithCandidates(message, peerKey) { secret, pub ->
            crypto.decryptSticker(sealedBytes, message.ciphertext, secret, pub)
        }
    }

    suspend fun sendImage(
        peerId: String,
        jpegBytes: ByteArray,
        forwarded: Boolean = false,
        // §59.17: set when the image belongs to a temp room.
        roomTempId: String? = null,
        // §74.8: the temp room's own burn choice for this row.
        burnOverride: Int? = null
    ): Boolean = queuedSend(peerId) {
        sendImageInner(peerId, jpegBytes, forwarded, roomTempId, burnOverride)
    }

    private suspend fun sendImageInner(
        peerId: String,
        jpegBytes: ByteArray,
        forwarded: Boolean = false,
        // §59.17: set when the image belongs to a temp room.
        roomTempId: String? = null,
        // §74.8: the temp room's own burn choice for this row.
        burnOverride: Int? = null
    ): Boolean {
        lastSendFailure = null
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val keys = myKeyPair() ?: return sendFail(SendFailureKind.KEY)
        val peerKey = peerPublicKey(peerId) ?: return sendFail(SendFailureKind.KEY)
        val fileName = UUID.randomUUID().toString() + ".bin"
        val path = "$me/$peerId/$fileName"
        val sealed = try {
            crypto.encryptImage(jpegBytes, path, keys.secretKey, peerKey, forwarded)
        } catch (e: Exception) {
            return sendFail(SendFailureKind.KEY)
        }
        // Cipher cache first, so the bubble can render even before upload ends.
        runCatching { File(imageCacheDir, fileName).writeBytes(sealed.fileBytes) }
        val now = System.currentTimeMillis()
        val tempId = LocalChatStore.LOCAL_ID_PREFIX + UUID.randomUUID().toString()
        val local = LocalMessage(
            id = tempId,
            senderId = me,
            recipientId = peerId,
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = sealed.payload,
            createdAt = ChatLogic.isoOf(now),
            createdMs = now,
            burnSeconds = if (roomTempId == null) {
                convBurnCache[peerId]?.takeIf { it > 0 }
            } else {
                burnOverride?.takeIf { it > 0 }
            },
            tempId = roomTempId,
            pending = true
        )
        pendingImageBytes[tempId] = jpegBytes
        store.addLocal(local)
        val uploadError = runCatching {
            client.storage.from(BUCKET).upload(path, sealed.fileBytes)
        }.exceptionOrNull()
        if (uploadError != null) {
            lastSendFailure = classifySendError(uploadError)
            store.updateLocal(tempId) { it.copy(pending = false, failed = true) }
            return false
        }
        return insertAndSwap(client, local)
    }

    /**
     * Sends a voice clip (§11.3): sealed exactly like an image (the
     * row is msg_type 'image' with an aud1: pointer), uploaded to the
     * same bucket path convention as images.
     */
    suspend fun sendVoice(
        peerId: String,
        audioBytes: ByteArray,
        durationSec: Int,
        forwarded: Boolean = false,
        // §74.8: set when the clip belongs to a temp room, with
        // the room's own burn choice alongside.
        roomTempId: String? = null,
        burnOverride: Int? = null
    ): Boolean = queuedSend(peerId) {
        sendVoiceInner(peerId, audioBytes, durationSec, forwarded, roomTempId, burnOverride)
    }

    private suspend fun sendVoiceInner(
        peerId: String,
        audioBytes: ByteArray,
        durationSec: Int,
        forwarded: Boolean = false,
        // §74.8: set when the clip belongs to a temp room, with
        // the room's own burn choice alongside.
        roomTempId: String? = null,
        burnOverride: Int? = null
    ): Boolean {
        lastSendFailure = null
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val keys = myKeyPair() ?: return sendFail(SendFailureKind.KEY)
        val peerKey = peerPublicKey(peerId) ?: return sendFail(SendFailureKind.KEY)
        val fileName = UUID.randomUUID().toString() + ".bin"
        val path = "$me/$peerId/$fileName"
        val sealed = try {
            crypto.encryptVoice(audioBytes, path, durationSec, keys.secretKey, peerKey, forwarded)
        } catch (e: Exception) {
            return sendFail(SendFailureKind.KEY)
        }
        runCatching { File(imageCacheDir, fileName).writeBytes(sealed.fileBytes) }
        val now = System.currentTimeMillis()
        val tempId = LocalChatStore.LOCAL_ID_PREFIX + UUID.randomUUID().toString()
        val local = LocalMessage(
            id = tempId,
            senderId = me,
            recipientId = peerId,
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = sealed.payload,
            createdAt = ChatLogic.isoOf(now),
            createdMs = now,
            burnSeconds = if (roomTempId == null) {
                convBurnCache[peerId]?.takeIf { it > 0 }
            } else {
                burnOverride?.takeIf { it > 0 }
            },
            tempId = roomTempId,
            pending = true
        )
        pendingVoiceBytes[tempId] = audioBytes
        store.addLocal(local)
        val uploadError = runCatching {
            client.storage.from(BUCKET).upload(path, sealed.fileBytes)
        }.exceptionOrNull()
        if (uploadError != null) {
            lastSendFailure = classifySendError(uploadError)
            store.updateLocal(tempId) { it.copy(pending = false, failed = true) }
            return false
        }
        val swapped = insertAndSwap(client, local)
        pendingVoiceBytes.remove(tempId)
        if (swapped) {
            // Keep the plaintext under the server id too, so the sender
            // can replay their own clip without a download round-trip.
            val serverRow = store.messages.value.firstOrNull {
                it.ciphertext == sealed.payload && !it.id.startsWith(LocalChatStore.LOCAL_ID_PREFIX)
            }
            if (serverRow != null) pendingVoiceBytes[serverRow.id] = audioBytes
        }
        return swapped
    }

    /**
     * Sends a video (§13.1): the video file and its first-frame
     * thumbnail share one one-time secretbox key, box-wrapped for the
     * peer (same wrapping as images); the row is msg_type 'image'
     * with a vid1: pointer carrying duration and both paths. Both
     * files go to the same bucket path convention as images.
     */
    suspend fun sendVideo(
        peerId: String,
        videoBytes: ByteArray,
        thumbBytes: ByteArray,
        durationSec: Int,
        forwarded: Boolean = false,
        // §74.8: set when the video belongs to a temp room, with
        // the room's own burn choice alongside.
        roomTempId: String? = null,
        burnOverride: Int? = null
    ): Boolean = queuedSend(peerId) {
        sendVideoInner(peerId, videoBytes, thumbBytes, durationSec, forwarded, roomTempId, burnOverride)
    }

    private suspend fun sendVideoInner(
        peerId: String,
        videoBytes: ByteArray,
        thumbBytes: ByteArray,
        durationSec: Int,
        forwarded: Boolean = false,
        // §74.8: set when the video belongs to a temp room, with
        // the room's own burn choice alongside.
        roomTempId: String? = null,
        burnOverride: Int? = null
    ): Boolean {
        lastSendFailure = null
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val keys = myKeyPair() ?: return sendFail(SendFailureKind.KEY)
        val peerKey = peerPublicKey(peerId) ?: return sendFail(SendFailureKind.KEY)
        val stem = UUID.randomUUID().toString()
        val videoFileName = "$stem.mp4.bin"
        val thumbFileName = "$stem.thumb.bin"
        val videoPath = "$me/$peerId/$videoFileName"
        val thumbPath = "$me/$peerId/$thumbFileName"
        val sealed = try {
            crypto.encryptVideo(
                videoBytes, thumbBytes, videoPath, thumbPath, durationSec,
                keys.secretKey, peerKey, forwarded
            )
        } catch (e: Exception) {
            return sendFail(SendFailureKind.KEY)
        }
        runCatching { File(imageCacheDir, videoFileName).writeBytes(sealed.fileBytes) }
        runCatching { File(imageCacheDir, thumbFileName).writeBytes(sealed.thumbFileBytes) }
        val now = System.currentTimeMillis()
        val tempId = LocalChatStore.LOCAL_ID_PREFIX + UUID.randomUUID().toString()
        val local = LocalMessage(
            id = tempId,
            senderId = me,
            recipientId = peerId,
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = sealed.payload,
            createdAt = ChatLogic.isoOf(now),
            createdMs = now,
            burnSeconds = if (roomTempId == null) {
                convBurnCache[peerId]?.takeIf { it > 0 }
            } else {
                burnOverride?.takeIf { it > 0 }
            },
            tempId = roomTempId,
            pending = true
        )
        pendingVideoBytes[tempId] = videoBytes
        pendingVideoThumbBytes[tempId] = thumbBytes
        store.addLocal(local)
        val uploadError = runCatching {
            client.storage.from(BUCKET).upload(videoPath, sealed.fileBytes)
            client.storage.from(BUCKET).upload(thumbPath, sealed.thumbFileBytes)
        }.exceptionOrNull()
        if (uploadError != null) {
            lastSendFailure = classifySendError(uploadError)
            store.updateLocal(tempId) { it.copy(pending = false, failed = true) }
            return false
        }
        val swapped = insertAndSwap(client, local)
        pendingVideoBytes.remove(tempId)
        pendingVideoThumbBytes.remove(tempId)
        if (swapped) {
            // Keep the plaintext under the server id too, so the sender
            // can play their own video without a download round-trip.
            val serverRow = store.messages.value.firstOrNull {
                it.ciphertext == sealed.payload && !it.id.startsWith(LocalChatStore.LOCAL_ID_PREFIX)
            }
            if (serverRow != null) {
                pendingVideoBytes[serverRow.id] = videoBytes
                pendingVideoThumbBytes[serverRow.id] = thumbBytes
            }
        }
        return swapped
    }

    /** Sends a merged-forward record (§112.1): a pre-encoded envelope plaintext. */
    suspend fun sendMergeRecord(peerId: String, plaintext: String): Boolean =
        sendEnvelopePlaintext(peerId, plaintext)

    /**
     * Merged forwarding (§112.1): seals [jpegBytes] for [peerId]
     * and uploads it, returning the `img2:` pointer payload to
     * embed in the record — no message row is built. Null when
     * the peer key is missing, the seal fails or the upload fails.
     */
    suspend fun uploadImagePointer(peerId: String, jpegBytes: ByteArray): String? {
        val client = Backend.client ?: return null
        val me = myId() ?: return null
        val keys = myKeyPair() ?: return null
        val peerKey = peerPublicKey(peerId) ?: return null
        val fileName = UUID.randomUUID().toString() + ".bin"
        val path = "$me/$peerId/$fileName"
        val sealed = try {
            crypto.encryptImage(jpegBytes, path, keys.secretKey, peerKey, forwarded = true)
        } catch (e: Exception) {
            return null
        }
        runCatching { File(imageCacheDir, fileName).writeBytes(sealed.fileBytes) }
        val uploaded = runCatching {
            client.storage.from(BUCKET).upload(path, sealed.fileBytes)
            true
        }.getOrDefault(false)
        return if (uploaded) sealed.payload else null
    }

    /** Merged forwarding (§112.1): the voice twin of [uploadImagePointer]. */
    suspend fun uploadVoicePointer(
        peerId: String,
        audioBytes: ByteArray,
        durationSec: Int
    ): String? {
        val client = Backend.client ?: return null
        val me = myId() ?: return null
        val keys = myKeyPair() ?: return null
        val peerKey = peerPublicKey(peerId) ?: return null
        val fileName = UUID.randomUUID().toString() + ".bin"
        val path = "$me/$peerId/$fileName"
        val sealed = try {
            crypto.encryptVoice(
                audioBytes, path, durationSec, keys.secretKey, peerKey, forwarded = true
            )
        } catch (e: Exception) {
            return null
        }
        runCatching { File(imageCacheDir, fileName).writeBytes(sealed.fileBytes) }
        val uploaded = runCatching {
            client.storage.from(BUCKET).upload(path, sealed.fileBytes)
            true
        }.getOrDefault(false)
        return if (uploaded) sealed.payload else null
    }

    /**
     * Merged forwarding (§112.1): the video twin of
     * [uploadImagePointer]. Returns the `vid2:` payload — it
     * already carries the thumbnail path, so the record embeds
     * this one pointer for both the video and its thumbnail.
     */
    suspend fun uploadVideoPointer(
        peerId: String,
        videoBytes: ByteArray,
        thumbBytes: ByteArray,
        durationSec: Int
    ): String? {
        val client = Backend.client ?: return null
        val me = myId() ?: return null
        val keys = myKeyPair() ?: return null
        val peerKey = peerPublicKey(peerId) ?: return null
        val stem = UUID.randomUUID().toString()
        val videoFileName = "$stem.mp4.bin"
        val thumbFileName = "$stem.thumb.bin"
        val videoPath = "$me/$peerId/$videoFileName"
        val thumbPath = "$me/$peerId/$thumbFileName"
        val sealed = try {
            crypto.encryptVideo(
                videoBytes, thumbBytes, videoPath, thumbPath, durationSec,
                keys.secretKey, peerKey, forwarded = true
            )
        } catch (e: Exception) {
            return null
        }
        runCatching { File(imageCacheDir, videoFileName).writeBytes(sealed.fileBytes) }
        runCatching { File(imageCacheDir, thumbFileName).writeBytes(sealed.thumbFileBytes) }
        val uploaded = runCatching {
            client.storage.from(BUCKET).upload(videoPath, sealed.fileBytes)
            client.storage.from(BUCKET).upload(thumbPath, sealed.thumbFileBytes)
            true
        }.getOrDefault(false)
        return if (uploaded) sealed.payload else null
    }

    /**
     * Retries a failed bubble. Text re-inserts its stored ciphertext.
     * Attachments first make sure the sealed file is actually in the
     * bucket (audit C1): when the original failure was the UPLOAD,
     * re-inserting the row alone would hand the recipient a pointer
     * to a file that does not exist.
     */
    suspend fun retrySend(local: LocalMessage): Boolean {
        // §175.8: concurrent retries of one row share a single
        // Deferred — the second caller waits for the real result
        // instead of the old fake-success return. §168 F1's
        // one-insert guarantee is unchanged.
        val deferred = retryDeferreds.getOrPut(local.id) {
            scope.async {
                try {
                    queuedSend(local.recipientId) { retrySendInner(local) }
                } finally {
                    retryDeferreds.remove(local.id)
                }
            }
        }
        return deferred.await()
    }

    private suspend fun retrySendInner(local: LocalMessage): Boolean {
        lastSendFailure = null
        val client = Backend.client ?: return false
        // §62 F5: the original attempt may have landed while its
        // ack — and insertAndSwap's own in-call read-back — were
        // both lost to the same dead connection. Read back by
        // natural key BEFORE inserting anything: a landed row is
        // swapped in and never duplicated. (The group side is
        // immune by construction: client-generated ids meet the
        // primary key on re-insert.)
        val landed = runCatching { findLandedRow(client, local) }.getOrNull()
        if (landed != null) return swapInLanded(local, landed)
        store.updateLocal(local.id) { it.copy(pending = true, failed = false) }
        if (local.msgType == MessageRow.TYPE_IMAGE && !ensureAttachmentUploaded(client, local)) {
            store.updateLocal(local.id) { it.copy(pending = false, failed = true) }
            return sendFail(SendFailureKind.ATTACHMENT_UNAVAILABLE)
        }
        return insertAndSwap(client, local.copy(pending = true, failed = false))
    }

    /** Bucket paths an attachment row points at (empty for text rows). */
    private fun attachmentPaths(ciphertext: String): List<String> {
        crypto.parseStickerPayload(ciphertext)?.let { return listOf(it.path) }
        crypto.parseImagePayload(ciphertext)?.let { return listOf(it.path) }
        crypto.parseVoicePayload(ciphertext)?.let { return listOf(it.path) }
        crypto.parseVideoPayload(ciphertext)?.let { return listOf(it.videoPath, it.thumbPath) }
        return emptyList()
    }

    /**
     * True when every file [local] points at is present in the
     * bucket, re-uploading from the on-device cipher cache when it
     * is missing. False when a file is gone from both places — the
     * bubble then stays failed instead of sending a dead pointer.
     */
    private suspend fun ensureAttachmentUploaded(
        client: io.github.jan.supabase.SupabaseClient,
        local: LocalMessage
    ): Boolean {
        for (path in attachmentPaths(local.ciphertext)) {
            val present = runCatching {
                client.storage.from(BUCKET).downloadAuthenticated(path)
                true
            }.getOrDefault(false)
            if (present) continue
            val cacheFile = File(imageCacheDir, path.substringAfterLast('/'))
            if (!cacheFile.exists()) return false
            val bytes = runCatching { cacheFile.readBytes() }.getOrNull() ?: return false
            val uploaded = runCatching {
                client.storage.from(BUCKET).upload(path, bytes) { upsert = true }
                true
            }.getOrDefault(false)
            if (!uploaded) return false
        }
        return true
    }

    /**
     * Reads back the server row for [local] by its natural key
     * (§49 F2): the ciphertext is unique per message (random
     * nonce), so a row with the same sender, recipient and
     * ciphertext IS this message, landed. Null when no such row
     * exists — or when the read itself failed, which the caller
     * treats the same way: the send is marked failed and the next
     * retry reads back again before anything is inserted.
     */
    private suspend fun findLandedRow(
        client: io.github.jan.supabase.SupabaseClient,
        local: LocalMessage
    ): MessageRow? {
        val rows = selectMessages(client) {
            eq("sender_id", local.senderId)
            eq("recipient_id", local.recipientId)
            eq("ciphertext", local.ciphertext)
        }
        return rows.maxByOrNull { ChatLogic.parseIsoMs(it.createdAt) }
    }

    /** Swaps the local pending row for its landed server row. */
    private suspend fun swapInLanded(local: LocalMessage, serverRow: MessageRow): Boolean {
        store.replaceLocal(local.id, ChatLogic.toLocal(serverRow))
        lastSendFailure = null
        pendingImageBytes.remove(local.id)
        return true
    }

    private suspend fun insertAndSwap(
        client: io.github.jan.supabase.SupabaseClient,
        local: LocalMessage
    ): Boolean {
        // §173.4: deleted while sending/retrying — the user's
        // delete wins; never insert a row they just removed.
        if (store.messages.value.none { it.id == local.id }) return true
        val insertError = runCatching {
            if (local.burnSeconds != null || local.tempId != null) {
                // v15 columns ride only on rows that need them
                // (§59.16/§59.17); a pre-v15 server rejects the
                // whole insert otherwise, which is exactly the
                // fail-soft signal the capability probes rely on.
                client.from("messages").insert(
                    MessageInsertV15(
                        senderId = local.senderId,
                        recipientId = local.recipientId,
                        ciphertext = local.ciphertext,
                        msgType = local.msgType,
                        burnSeconds = local.burnSeconds,
                        tempId = local.tempId
                    )
                )
            } else {
                client.from("messages").insert(
                    MessageInsert(
                        senderId = local.senderId,
                        recipientId = local.recipientId,
                        ciphertext = local.ciphertext,
                        msgType = local.msgType
                    )
                )
            }
        }.exceptionOrNull()
        // §49 F2: an insert can land on the server while its
        // response is lost on a weak network. Before calling the
        // send failed — which would make a retry insert a second
        // copy of the message — read the row back by its natural
        // key, exactly like the group side has always done with
        // its client-generated ids (§23.2). The same read-back
        // covers an insert that succeeded while the confirming
        // select failed, because selectMessages swallows its own
        // errors into an empty list.
        val serverRow = findLandedRow(client, local)
        if (serverRow != null) return swapInLanded(local, serverRow)
        lastSendFailure = if (insertError != null) {
            classifySendError(insertError)
        } else {
            SendFailureKind.UNKNOWN
        }
        store.updateLocal(local.id) { it.copy(pending = false, failed = true) }
        return false
    }

    // ---- images (download / decrypt) ----

    /**
     * Plaintext bytes of an image message: from the in-memory send
     * buffer, the on-device cipher cache, or the bucket — decrypted in
     * memory, never written to disk in the clear.
     */
    suspend fun imagePlainBytes(message: LocalMessage, peerKey: ByteArray): ByteArray? = withContext(Dispatchers.Default) plainBytes@{
        pendingImageBytes[message.id]?.let { return@plainBytes it }
        return@plainBytes imageBytesFromPointer(
            message.ciphertext,
            message.peerId(myId() ?: return@plainBytes null),
            peerKey
        )
    }

    /**
     * Plaintext bytes of an image sealed under a pointer payload
     * (§112.1): cipher cache first, then the bucket (cached on the
     * way), opened under every authorized key candidate for
     * [peerId]. The merged-record detail screen loads through here
     * — a record item carries only its pointer, not a message row.
     */
    suspend fun imageBytesFromPointer(
        payload: String,
        peerId: String,
        peerKey: ByteArray
    ): ByteArray? = withContext(Dispatchers.Default) {
        val pointer = crypto.parseImagePayload(payload) ?: return@withContext null
        if (myKeyPair() == null) return@withContext null
        val fileBytes = loadSealedFile(pointer.path) ?: return@withContext null
        for ((secret, pub) in authorizedCandidates(peerId, peerKey)) {
            crypto.decryptImage(fileBytes, payload, secret, pub)
                ?.let { return@withContext it }
        }
        null
    }

    /**
     * Plaintext bytes of a voice message: same pipeline as images
     * (send buffer, on-device cipher cache, or the bucket), decrypted
     * in memory only.
     */
    suspend fun voicePlainBytes(message: LocalMessage, peerKey: ByteArray): ByteArray? = withContext(Dispatchers.Default) plainBytes@{
        pendingVoiceBytes[message.id]?.let { return@plainBytes it }
        return@plainBytes voiceBytesFromPointer(
            message.ciphertext,
            message.peerId(myId() ?: return@plainBytes null),
            peerKey
        )
    }

    /** The voice twin of [imageBytesFromPointer] (§112.1). */
    suspend fun voiceBytesFromPointer(
        payload: String,
        peerId: String,
        peerKey: ByteArray
    ): ByteArray? = withContext(Dispatchers.Default) {
        val pointer = crypto.parseVoicePayload(payload) ?: return@withContext null
        if (myKeyPair() == null) return@withContext null
        val fileBytes = loadSealedFile(pointer.path) ?: return@withContext null
        for ((secret, pub) in authorizedCandidates(peerId, peerKey)) {
            crypto.decryptVoice(fileBytes, payload, secret, pub)
                ?.let { return@withContext it }
        }
        null
    }

    /**
     * Plaintext bytes of a video message: same pipeline as images
     * (send buffer, on-device cipher cache, or the bucket), decrypted
     * in memory only.
     */
    suspend fun videoPlainBytes(message: LocalMessage, peerKey: ByteArray): ByteArray? = withContext(Dispatchers.Default) plainBytes@{
        pendingVideoBytes[message.id]?.let { return@plainBytes it }
        return@plainBytes videoBytesFromPointer(
            message.ciphertext,
            message.peerId(myId() ?: return@plainBytes null),
            peerKey
        )
    }

    /** The video twin of [imageBytesFromPointer] (§112.1). */
    suspend fun videoBytesFromPointer(
        payload: String,
        peerId: String,
        peerKey: ByteArray
    ): ByteArray? = withContext(Dispatchers.Default) {
        val pointer = crypto.parseVideoPayload(payload) ?: return@withContext null
        if (myKeyPair() == null) return@withContext null
        val sealedBytes = loadSealedFile(pointer.videoPath) ?: return@withContext null
        for ((secret, pub) in authorizedCandidates(peerId, peerKey)) {
            crypto.decryptVideoFile(sealedBytes, payload, secret, pub)
                ?.let { return@withContext it }
        }
        null
    }

    /**
     * Plaintext bytes of a video message's first-frame thumbnail:
     * same pipeline, so the bubble can render before (and without)
     * downloading the whole video.
     */
    suspend fun videoThumbBytes(message: LocalMessage, peerKey: ByteArray): ByteArray? = withContext(Dispatchers.Default) plainBytes@{
        pendingVideoThumbBytes[message.id]?.let { return@plainBytes it }
        return@plainBytes videoThumbBytesFromPointer(
            message.ciphertext,
            message.peerId(myId() ?: return@plainBytes null),
            peerKey
        )
    }

    /**
     * The thumbnail twin of [videoBytesFromPointer] (§112.1): the
     * thumbnail is a separate file sealed under the same one-time
     * key, so the video payload alone opens it.
     */
    suspend fun videoThumbBytesFromPointer(
        payload: String,
        peerId: String,
        peerKey: ByteArray
    ): ByteArray? = withContext(Dispatchers.Default) {
        val pointer = crypto.parseVideoPayload(payload) ?: return@withContext null
        if (myKeyPair() == null) return@withContext null
        val sealedBytes = loadSealedFile(pointer.thumbPath) ?: return@withContext null
        for ((secret, pub) in authorizedCandidates(peerId, peerKey)) {
            crypto.decryptVideoFile(sealedBytes, payload, secret, pub)
                ?.let { return@withContext it }
        }
        null
    }

    /** A sealed attachment file: cipher cache first, then the bucket (cached on the way). */
    private suspend fun loadSealedFile(path: String): ByteArray? {
        val fileName = path.substringAfterLast('/')
        val cacheFile = File(imageCacheDir, fileName)
        if (cacheFile.exists()) {
            runCatching { cacheFile.readBytes() }.getOrNull()?.let { return it }
        }
        val client = Backend.client ?: return null
        val downloaded = runCatching {
            client.storage.from(BUCKET).downloadAuthenticated(path)
        }.getOrNull() ?: return null
        runCatching { cacheFile.writeBytes(downloaded) }
        return downloaded
    }

    companion object {
        const val BUCKET = "chat-images"
        const val FETCH_LIMIT = 300L
        const val PLAIN_CACHE_MAX = 512

        /** How often the reconnect supervisor re-reads the socket status. */
        const val RECONNECT_POLL_MS = 2_000L
    }
}
