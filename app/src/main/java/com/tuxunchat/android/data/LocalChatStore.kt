package com.tuxunchat.android.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
private data class StoreData(
    val messages: List<LocalMessage> = emptyList(),
    val convStates: Map<String, ConvState> = emptyMap(),
    /** Server ids the user deleted locally; re-sync must not resurrect them. */
    val deletedIds: Set<String> = emptySet(),
    /** Voice message ids already played on this device (the red dot is gone for these). */
    val playedVoiceIds: Set<String> = emptySet(),
    /**
     * Data-row ids (§147 F2b): rows that carry no new message of
     * their own — one-to-one message edits (kind msgedit). Their
     * identity lives only inside the ciphertext, so the decrypt
     * layer records them here and the list aggregation skips them
     * for sorting and unread counting. Pruned on load against the
     * ids still in the file; stale ids are inert (aggregation only
     * checks membership for rows in the list).
     */
    val dataRowIds: Set<String> = emptySet(),
    /**
     * Accepted-friend ids as of the last friendships observation
     * (§28.8). Null = never observed on this device yet: the first
     * observation only records the baseline and establishes nobody.
     */
    val seenFriendIds: Set<String>? = null
)

/**
 * On-device chat store: one JSON file holding message rows (ciphertext
 * only — plaintext is never written to disk), per-conversation prefs
 * and the locally-deleted id set. Small-circle volumes make a plain
 * file the lightest correct choice; every mutation rewrites it.
 *
 * The file is per-account since 1.9.2 (audit A1): [bindAccount]
 * points the store at `chat_store_<uid>.json`; while unbound the
 * store stays empty and writes nothing.
 */
class LocalChatStore(context: Context) {

    private val appContext = context.applicationContext
    private val filesDir = context.applicationContext.filesDir
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var boundUid: String? = null
    /** Audit D10: bumped on every (re)bind; a stale load checks it before publishing. */
    private val bindGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile
    private var activeFile: File? = null

    private var data = StoreData()

    val messages = MutableStateFlow<List<LocalMessage>>(emptyList())
    val convStates = MutableStateFlow<Map<String, ConvState>>(emptyMap())
    val playedVoiceIds = MutableStateFlow<Set<String>>(emptySet())
    /** §147 F2b: ids of data rows (message edits), recorded at decrypt time. */
    val dataRowIds = MutableStateFlow<Set<String>>(emptySet())
    val loaded = MutableStateFlow(false)

    /** Point-in-time copy of the locally-deleted id set (for exports). */
    fun deletedIdsSnapshot(): Set<String> = data.deletedIds

    /**
     * Points the store at [uid]'s file (adopting the legacy global
     * file for the first account bound after the upgrade) and loads
     * it. A null [uid] unbinds: in-memory state is cleared so the
     * previous account's rows are never shown to the next one.
     */
    fun bindAccount(uid: String?) {
        if (uid == boundUid && (uid == null || loaded.value)) return
        boundUid = uid
        val generation = bindGeneration.incrementAndGet()
        loaded.value = false
        ioScope.launch {
            mutex.withLock {
                if (generation != bindGeneration.get()) return@withLock
                activeFile = uid?.let {
                    AccountScope.scopedFile(filesDir, "chat_store.json", "chat_store_$it.json")
                }
                data = activeFile?.let { readFromDisk(it) } ?: StoreData()
                publish()
                loaded.value = true
            }
        }
    }

    /** Reloads the currently bound account's file from disk. */
    fun loadAsync() {
        ioScope.launch {
            mutex.withLock {
                data = activeFile?.let { readFromDisk(it) } ?: StoreData()
                publish()
                loaded.value = true
            }
        }
    }

    suspend fun addLocal(message: LocalMessage) {
        mutex.withLock {
            if (data.messages.any { it.id == message.id }) return
            data = data.copy(messages = sorted(data.messages + message))
            persist()
        }
    }

    suspend fun replaceLocal(tempId: String, replacement: LocalMessage) {
        mutex.withLock {
            // §173.4: the temp row was deleted while its send was
            // in flight — do not resurrect the bubble; tombstone
            // the landed server id so sync cannot re-add it.
            if (data.messages.none { it.id == tempId }) {
                data = data.copy(deletedIds = data.deletedIds + replacement.id)
                persist()
                return
            }
            val rest = data.messages.filterNot { it.id == tempId || it.id == replacement.id }
            data = data.copy(messages = sorted(rest + replacement))
            persist()
        }
    }

    suspend fun updateLocal(id: String, transform: (LocalMessage) -> LocalMessage) {
        mutex.withLock {
            if (data.messages.none { it.id == id }) return
            data = data.copy(
                messages = sorted(data.messages.map { if (it.id == id) transform(it) else it })
            )
            persist()
        }
    }

    /**
     * Batch form of [updateLocal] (§46 F4): every row whose id is
     * in [ids] is transformed inside ONE lock pass and the store is
     * persisted ONCE — the per-row form rewrites the whole JSON
     * file per row, so stamping receipts for a few hundred unread
     * rows used to mean a few hundred full-file writes. Nothing is
     * written when no target row actually changes.
     */
    suspend fun updateLocalMany(ids: Set<String>, transform: (LocalMessage) -> LocalMessage) {
        if (ids.isEmpty()) return
        mutex.withLock {
            var changed = false
            val next = data.messages.map { message ->
                if (message.id in ids) {
                    val updated = transform(message)
                    if (updated != message) changed = true
                    updated
                } else {
                    message
                }
            }
            if (!changed) return
            data = data.copy(messages = sorted(next))
            persist()
        }
    }

    /** Merges server rows in; locally deleted ids stay deleted. */
    suspend fun mergeServerRows(rows: List<MessageRow>) {
        if (rows.isEmpty()) return
        mutex.withLock {
            val byId = data.messages.associateBy { it.id }.toMutableMap()
            var changed = false
            val me = boundUid
            for (row in rows) {
                if (row.id in data.deletedIds) continue
                // Two-way-delete barrier (§59.14): a row at or
                // before the pair's wipe moment never comes back,
                // even if it only reaches this device afterwards.
                if (me != null) {
                    val peer = if (row.senderId == me) row.recipientId else row.senderId
                    val barrier = data.convStates[peer]?.wipedBeforeMs ?: 0L
                    if (barrier > 0L &&
                        ChatLogic.parseIsoMs(row.createdAt) in 1..barrier
                    ) {
                        continue
                    }
                }
                val existing = byId[row.id]
                val merged = if (existing == null) {
                    ChatLogic.toLocal(row)
                } else {
                    ChatLogic.mergeRow(existing, row)
                }
                if (merged != existing) {
                    byId[row.id] = merged
                    changed = true
                }
            }
            if (changed) {
                data = data.copy(messages = sorted(byId.values))
                persist()
            }
        }
    }

    /** Local delete: removes the row here only; the peer keeps theirs. */
    suspend fun deleteLocal(id: String) {
        mutex.withLock {
            data = data.copy(
                messages = data.messages.filterNot { it.id == id },
                deletedIds = if (id.startsWith(LOCAL_ID_PREFIX)) {
                    data.deletedIds
                } else {
                    data.deletedIds + id
                }
            )
            persist()
        }
    }

    /**
     * Batch form of [deleteLocal] (§64 F3): every id in [ids]
     * goes in ONE lock pass and the store persists ONCE — the
     * burn sweep used to persist the whole file per expired row.
     * Same deleted-set semantics as the single form; nothing is
     * written when no id actually hits a row.
     */
    suspend fun deleteLocalMany(ids: Set<String>) {
        if (ids.isEmpty()) return
        mutex.withLock {
            val doomed = data.messages.filter { it.id in ids }
            if (doomed.isEmpty()) return@withLock
            val doomedIds = doomed.mapTo(HashSet()) { it.id }
            data = data.copy(
                messages = data.messages.filterNot { it.id in doomedIds },
                deletedIds = data.deletedIds + doomedIds.filterNot {
                    it.startsWith(LOCAL_ID_PREFIX)
                }
            )
            persist()
        }
    }

    /**
     * Destroying a temp room on this device (§118.1): every local
     * row of the room goes, and the server ids are remembered in
     * the deleted set so the next sync does not resurrect them —
     * same semantics as [deleteLocalMany], filtered by [roomId]
     * instead of by id set. The server row and the peer are
     * untouched (there is no DELETE policy to call).
     */
    suspend fun deleteTempRoomMessages(roomId: String) {
        mutex.withLock {
            val doomed = data.messages.filter { it.tempId == roomId }
            if (doomed.isEmpty()) return@withLock
            val doomedIds = doomed.mapTo(HashSet()) { it.id }
            data = data.copy(
                messages = data.messages.filterNot { it.id in doomedIds },
                deletedIds = data.deletedIds + doomedIds.filterNot {
                    it.startsWith(LOCAL_ID_PREFIX)
                }
            )
            persist()
        }
    }

    /**
     * "Clear chat history" (design card §17.6): every local row of
     * the conversation goes, and the server ids are remembered in
     * the deleted set so the next sync does not resurrect them. New
     * messages arriving afterwards still show — clearing is a
     * snapshot, not a block.
     */
    suspend fun clearConversation(peerId: String, myId: String) {
        mutex.withLock {
            val doomed = data.messages.filter { it.peerId(myId) == peerId }
            if (doomed.isEmpty()) return
            val serverIds = doomed.map { it.id }
                .filterNot { it.startsWith(LOCAL_ID_PREFIX) }
            data = data.copy(
                messages = data.messages.filterNot { it.peerId(myId) == peerId },
                deletedIds = data.deletedIds + serverIds
            )
            persist()
        }
    }

    /**
     * Local half of the temp-room expiry (§59.17, §60 F4): rows of
     * a screenshot-blocked room live at most [ChatLogic
     * .TEMP_LOCAL_LIFE_MS] on this device. The server deletes the
     * room and its rows on its own schedule; this sweep keeps the
     * local store from keeping invisible orphans forever. Server
     * ids join the deleted set so a late sync cannot resurrect
     * them. Returns how many rows went.
     */
    suspend fun sweepExpiredTempMessages(nowMs: Long): Int {
        return mutex.withLock {
            val doomed = data.messages.filter {
                ChatLogic.isExpiredTempMessage(it, nowMs)
            }
            if (doomed.isEmpty()) return@withLock 0
            val doomedIds = doomed.mapTo(HashSet()) { it.id }
            val serverIds = doomed.map { it.id }
                .filterNot { it.startsWith(LOCAL_ID_PREFIX) }
            data = data.copy(
                messages = data.messages.filterNot { it.id in doomedIds },
                deletedIds = data.deletedIds + serverIds
            )
            persist()
            doomed.size
        }
    }

    /**
     * Bulk removal for export-and-destroy (§31.4): every row whose
     * id is in [ids] goes, and the server ids join the deleted set
     * so a later sync cannot resurrect them (the peer's rows still
     * exist server-side — they are the peer's — but my copies stay
     * gone). Returns how many rows were actually removed.
     */
    suspend fun removeMessagesById(ids: Set<String>): Int {
        if (ids.isEmpty()) return 0
        return mutex.withLock {
            val doomed = data.messages.filter { it.id in ids }
            if (doomed.isEmpty()) return@withLock 0
            val serverIds = doomed.map { it.id }
                .filterNot { it.startsWith(LOCAL_ID_PREFIX) }
            data = data.copy(
                messages = data.messages.filterNot { it.id in ids },
                deletedIds = data.deletedIds + serverIds
            )
            persist()
            doomed.size
        }
    }

    /**
     * Applies a two-way delete (§59.14) observed for [peerId]:
     * every local row of the pair at or before [wipedAtMs] goes,
     * its server id joins the deleted set, and the barrier +
     * notice stamps land in the conversation state. Rows created
     * after the wipe (the conversation continuing) are untouched.
     * Idempotent: re-applying the same wipe changes nothing.
     */
    suspend fun applyWipe(peerId: String, myId: String, wipedAtMs: Long, byMe: Boolean) {
        mutex.withLock {
            val doomed = data.messages.filter {
                it.peerId(myId) == peerId && it.createdMs <= wipedAtMs
            }
            val serverIds = doomed.map { it.id }
                .filterNot { it.startsWith(LOCAL_ID_PREFIX) }
            val current = data.convStates[peerId] ?: ConvState()
            if (doomed.isEmpty() && current.wipedBeforeMs >= wipedAtMs) return
            data = data.copy(
                messages = data.messages - doomed.toSet(),
                deletedIds = data.deletedIds + serverIds,
                convStates = data.convStates + (peerId to current.copy(
                    wipedBeforeMs = maxOf(current.wipedBeforeMs, wipedAtMs),
                    wipeNoticeMs = wipedAtMs,
                    wipeNoticeByMe = byMe,
                    hiddenUntilMs = 0L
                ))
            )
            persist()
        }
    }

    /**
     * Records one observation of the accepted-friend set (§28.8):
     * peers established since the previous observation get their
     * [ConvState.friendNoticeMs] stamped with [nowMs], which is
     * what puts their (still empty) conversation into the list with
     * the local "you are now friends" notice. The seen set is
     * replaced wholesale, so a removed-then-re-added friend counts
     * as established again, while the very first observation only
     * lays down the baseline.
     */
    suspend fun noteAcceptedFriends(acceptedIds: Set<String>, nowMs: Long) {
        mutex.withLock {
            val fresh = FriendEstablishLogic.newlyEstablished(
                data.seenFriendIds, acceptedIds
            )
            var next = data.copy(seenFriendIds = acceptedIds)
            for (peerId in fresh) {
                val current = next.convStates[peerId] ?: ConvState()
                next = next.copy(
                    convStates = next.convStates +
                        (peerId to current.copy(friendNoticeMs = nowMs))
                )
            }
            if (next != data) {
                data = next
                persist()
            }
        }
    }

    suspend fun updateConvState(peerId: String, transform: (ConvState) -> ConvState) {
        mutex.withLock {
            val current = data.convStates[peerId] ?: ConvState()
            data = data.copy(convStates = data.convStates + (peerId to transform(current)))
            persist()
        }
    }

    /** Marks a voice message as played on this device (kills its red dot for good). */
    suspend fun markVoicePlayed(id: String) {
        mutex.withLock {
            if (id in data.playedVoiceIds) return
            data = data.copy(playedVoiceIds = data.playedVoiceIds + id)
            persist()
        }
    }

    /**
     * Records a data row (§147 F2b): an edit row carries no new
     * message, so list aggregation must not sort by it or count it
     * unread. Idempotent — a repeat call is a no-op and writes
     * nothing, so the decrypt layer can call this on every sight
     * of the row without any write cost after the first.
     */
    suspend fun markDataRow(id: String) {
        mutex.withLock {
            if (id in data.dataRowIds) return
            data = data.copy(dataRowIds = data.dataRowIds + id)
            persist()
        }
    }

    /**
     * Import merge for a chat-history export (§14.2): imported rows
     * only fill gaps — local rows, states and deletions always win.
     * Returns how many messages were actually brought in.
     */
    suspend fun importData(
        importedMessages: List<LocalMessage>,
        importedConvStates: Map<String, ConvState>,
        importedDeletedIds: Set<String>,
        importedPlayedVoiceIds: Set<String>
    ): Int {
        mutex.withLock {
            val sanitized = importedMessages.map {
                if (it.pending) it.copy(pending = false, failed = true) else it
            }
            val (mergedMessages, added) = ChatExportLogic.mergeChatMessages(
                data.messages, sanitized, data.deletedIds
            )
            val (mergedStates, _) = ChatExportLogic.mergeExistingWins(
                data.convStates, importedConvStates
            )
            val (mergedDeleted, _) = ChatExportLogic.mergeIdSet(
                data.deletedIds, importedDeletedIds
            )
            val (mergedPlayed, _) = ChatExportLogic.mergeIdSet(
                data.playedVoiceIds, importedPlayedVoiceIds
            )
            data = data.copy(
                messages = sorted(mergedMessages),
                convStates = mergedStates,
                deletedIds = mergedDeleted,
                playedVoiceIds = mergedPlayed
            )
            persist()
            return added
        }
    }

    private fun sorted(list: Collection<LocalMessage>): List<LocalMessage> =
        list.sortedWith(compareBy<LocalMessage> { it.createdMs }.thenBy { it.id })

    private fun publish() {
        messages.value = data.messages
        convStates.value = data.convStates
        playedVoiceIds.value = data.playedVoiceIds
        dataRowIds.value = data.dataRowIds
    }

    private fun persist() {
        publish()
        val target = activeFile ?: return
        try {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(target, json.encodeToString(data))
        } catch (e: Exception) {
            // A failed cache write must never break chatting; the
            // server still holds the ciphertext and re-sync refills.
        }
    }

    private fun readFromDisk(file: File): StoreData {
        if (!file.exists()) return StoreData()
        return try {
            val decoded = json.decodeFromString<StoreData>(file.readText())
            // Pending rows from a dead process can never finish sending;
            // surface them as failed so the user can retry or delete.
            // §147 F2b: drop data-row ids whose row is gone (deleted /
            // expired / cleared) so the set cannot grow without bound.
            val liveIds = decoded.messages.map { it.id }.toSet()
            decoded.copy(
                messages = sorted(
                    decoded.messages.map {
                        if (it.pending) it.copy(pending = false, failed = true) else it
                    }
                ),
                dataRowIds = decoded.dataRowIds.intersect(liveIds)
            )
        } catch (e: Exception) {
            // Audit D15: keep the undecodable file as evidence instead of silently starting empty.
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)) {
                com.tuxunchat.android.util.StoreRecovery.record(
                    appContext, com.tuxunchat.android.util.StoreRecovery.CHAT
                )
            }
            StoreData()
        }
    }

    companion object {
        const val LOCAL_ID_PREFIX = "local-"
    }
}
