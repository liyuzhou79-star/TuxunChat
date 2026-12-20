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
private data class GroupStoreData(
    val messages: List<LocalGroupMessage> = emptyList(),
    /** Per-group read watermark (epoch ms); group unread is derived from it. */
    val lastReadMs: Map<String, Long> = emptyMap(),
    val convStates: Map<String, ConvState> = emptyMap(),
    /** Server ids the user deleted locally; re-sync must not resurrect them. */
    val deletedIds: Set<String> = emptySet(),
    /** Voice message ids already played on this device. */
    val playedVoiceIds: Set<String> = emptySet(),
    /**
     * Data-row ids (§147 F2b): rows that carry no new message of
     * their own — poll votes / poll closes / chain joins / chain
     * closes / chain leaves / group message edits
     * ([Decoded.isGroupDataRow]). Recorded by the decrypt layer;
     * list aggregation skips them for sorting and unread counting.
     * Pruned on load against the ids still in the file.
     */
    val dataRowIds: Set<String> = emptySet()
)

/**
 * On-device group-message store: one JSON file with ciphertext rows
 * only (same discipline as the one-to-one store), per-group read
 * watermarks and conversation prefs. Group keys live separately in
 * the Keystore-wrapped [com.tuxunchat.android.crypto.GroupKeyVault].
 *
 * The file is per-account since 1.9.2 (audit A1): [bindAccount]
 * points the store at `group_store_<uid>.json`; while unbound the
 * store stays empty and writes nothing.
 */
class GroupStore(context: Context) {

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

    private var data = GroupStoreData()

    val messages = MutableStateFlow<List<LocalGroupMessage>>(emptyList())
    val lastReadMs = MutableStateFlow<Map<String, Long>>(emptyMap())
    val convStates = MutableStateFlow<Map<String, ConvState>>(emptyMap())
    val playedVoiceIds = MutableStateFlow<Set<String>>(emptySet())
    /** §147 F2b: ids of data rows (poll votes / chain rows / group edits), recorded at decrypt time. */
    val dataRowIds = MutableStateFlow<Set<String>>(emptySet())
    val loaded = MutableStateFlow(false)

    /** Point-in-time copy of the locally-deleted id set (for exports). */
    fun deletedIdsSnapshot(): Set<String> = data.deletedIds

    /**
     * Points the store at [uid]'s file (adopting the legacy global
     * file for the first account bound after the upgrade) and loads
     * it. A null [uid] unbinds and clears in-memory state.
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
                    AccountScope.scopedFile(filesDir, "group_store.json", "group_store_$it.json")
                }
                data = activeFile?.let { readFromDisk(it) } ?: GroupStoreData()
                publish()
                loaded.value = true
            }
        }
    }

    /** Reloads the currently bound account's file from disk. */
    fun loadAsync() {
        ioScope.launch {
            mutex.withLock {
                data = activeFile?.let { readFromDisk(it) } ?: GroupStoreData()
                publish()
                loaded.value = true
            }
        }
    }

    suspend fun addLocal(message: LocalGroupMessage) {
        mutex.withLock {
            if (data.messages.any { it.id == message.id }) return
            data = data.copy(messages = sorted(data.messages + message))
            persist()
        }
    }

    suspend fun updateLocal(id: String, transform: (LocalGroupMessage) -> LocalGroupMessage) {
        mutex.withLock {
            if (data.messages.none { it.id == id }) return
            data = data.copy(
                messages = sorted(data.messages.map { if (it.id == id) transform(it) else it })
            )
            persist()
        }
    }

    /** Merges server rows in; locally deleted ids stay deleted. */
    suspend fun mergeServerRows(rows: List<GroupMessageRow>) {
        if (rows.isEmpty()) return
        mutex.withLock {
            val byId = data.messages.associateBy { it.id }.toMutableMap()
            var changed = false
            for (row in rows) {
                if (row.id in data.deletedIds) continue
                val existing = byId[row.id]
                val merged = if (existing == null) {
                    GroupLogic.toLocal(row)
                } else {
                    GroupLogic.mergeRow(existing, row)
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

    /** Local delete: removes the row here only; the group keeps theirs. */
    suspend fun deleteLocal(id: String) {
        mutex.withLock {
            if (data.messages.none { it.id == id }) return
            data = data.copy(
                messages = data.messages.filterNot { it.id == id },
                deletedIds = data.deletedIds + id
            )
            persist()
        }
    }

    /**
     * Batch form of [deleteLocal] (§64 F3): every id in [ids]
     * goes in ONE lock pass and the store persists ONCE — the
     * group burn sweep used to persist the whole file per
     * expired row. Nothing is written when no id hits a row.
     */
    suspend fun deleteLocalMany(ids: Set<String>) {
        if (ids.isEmpty()) return
        mutex.withLock {
            val doomed = data.messages.filter { it.id in ids }
            if (doomed.isEmpty()) return@withLock
            val doomedIds = doomed.mapTo(HashSet()) { it.id }
            data = data.copy(
                messages = data.messages.filterNot { it.id in doomedIds },
                deletedIds = data.deletedIds + doomedIds
            )
            persist()
        }
    }

    /**
     * Marks a group read up to now (opening the group page calls
     * this). §60 F1: this is also the moment burn messages of the
     * group are first *seen* by me, so every unstamped burn row
     * gets its burnSeenMs here — the sweep counts other people's
     * burn messages down from this stamp, never from creation,
     * so an unread burn message cannot burn unseen. Stamping runs
     * even when the watermark itself does not advance (a late-
     * synced older row can arrive after the watermark passed it).
     */
    suspend fun markRead(groupId: String, atMs: Long = System.currentTimeMillis()) {
        mutex.withLock {
            var next = data
            // §168 F9: the watermark is the newest merged row's
            // server time, never the local wall clock — a fast
            // local clock marked not-yet-arrived messages read
            // (no unread, no badge), a slow one left read rows
            // unread forever. The burn-seen stamp below still
            // uses atMs (real now): the countdown starts when I
            // actually see the row.
            val watermarkMs = next.messages
                .filter { it.groupId == groupId }
                .maxOfOrNull { it.createdMs } ?: atMs
            val unstamped = next.messages.filter {
                it.groupId == groupId && it.burnSeconds != null && it.burnSeenMs == null
            }
            if (unstamped.isNotEmpty()) {
                val ids = unstamped.mapTo(HashSet()) { it.id }
                next = next.copy(
                    messages = next.messages.map {
                        if (it.id in ids) it.copy(burnSeenMs = atMs) else it
                    }
                )
            }
            val current = next.lastReadMs[groupId] ?: 0L
            if (watermarkMs > current) {
                next = next.copy(
                    lastReadMs = next.lastReadMs + (groupId to watermarkMs)
                )
            }
            // §99.1: a mark-read clears the marked-unread flag in
            // the same pass — updateConvState takes this same mutex
            // and must never be called from inside this lock.
            val conv = next.convStates[groupId]
            if (conv?.markedUnread == true) {
                next = next.copy(
                    convStates = next.convStates + (groupId to conv.copy(markedUnread = false))
                )
            }
            if (next != data) {
                data = next
                persist()
            }
        }
    }

    suspend fun updateConvState(groupId: String, transform: (ConvState) -> ConvState) {
        mutex.withLock {
            val current = data.convStates[groupId] ?: ConvState()
            data = data.copy(convStates = data.convStates + (groupId to transform(current)))
            persist()
        }
    }

    /** Marks a group voice message as played on this device. */
    suspend fun markVoicePlayed(id: String) {
        mutex.withLock {
            if (id in data.playedVoiceIds) return
            data = data.copy(playedVoiceIds = data.playedVoiceIds + id)
            persist()
        }
    }

    /**
     * Records a data row (§147 F2b): a poll vote / chain row /
     * group edit carries no new message, so list aggregation must
     * not sort by it or count it unread. Idempotent — a repeat
     * call is a no-op and writes nothing.
     */
    suspend fun markDataRow(id: String) {
        mutex.withLock {
            if (id in data.dataRowIds) return
            data = data.copy(dataRowIds = data.dataRowIds + id)
            persist()
        }
    }

    /**
     * Import merge for a chat-history export (§14.2): same
     * local-wins rules as the one-to-one store; read watermarks
     * take the max so an import can never un-read a group.
     * Returns how many messages were actually brought in.
     */
    suspend fun importData(
        importedMessages: List<LocalGroupMessage>,
        importedLastReadMs: Map<String, Long>,
        importedConvStates: Map<String, ConvState>,
        importedDeletedIds: Set<String>,
        importedPlayedVoiceIds: Set<String>
    ): Int {
        mutex.withLock {
            val sanitized = importedMessages.map {
                if (it.pending) it.copy(pending = false, failed = true) else it
            }
            val (mergedMessages, added) = ChatExportLogic.mergeGroupMessages(
                data.messages, sanitized, data.deletedIds
            )
            val (mergedWatermarks, _) = ChatExportLogic.mergeWatermarks(
                data.lastReadMs, importedLastReadMs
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
                lastReadMs = mergedWatermarks,
                convStates = mergedStates,
                deletedIds = mergedDeleted,
                playedVoiceIds = mergedPlayed
            )
            persist()
            return added
        }
    }

    /** Wipes one group locally (leave / dissolve / kicked): messages, watermark, prefs. */
    /**
     * "Clear chat history" for one group (§17.6): local rows go,
     * their ids join the deleted set so a re-sync cannot resurrect
     * them, but membership and conversation state stay.
     */
    suspend fun clearGroupMessages(groupId: String) {
        mutex.withLock {
            val doomed = data.messages.filter { it.groupId == groupId }
            if (doomed.isEmpty()) return
            data = data.copy(
                messages = data.messages.filterNot { it.groupId == groupId },
                deletedIds = data.deletedIds + doomed.map { it.id }
            )
            persist()
        }
    }

    suspend fun clearGroup(groupId: String) {
        mutex.withLock {
            data = data.copy(
                messages = data.messages.filterNot { it.groupId == groupId },
                lastReadMs = data.lastReadMs - groupId,
                convStates = data.convStates - groupId
            )
            persist()
        }
    }

    private fun sorted(list: Collection<LocalGroupMessage>): List<LocalGroupMessage> =
        list.sortedWith(compareBy<LocalGroupMessage> { it.createdMs }.thenBy { it.id })

    private fun publish() {
        messages.value = data.messages
        lastReadMs.value = data.lastReadMs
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
            // Same rule as the one-to-one store: a failed cache write
            // must never break chatting; the server copy refills us.
        }
    }

    private fun readFromDisk(file: File): GroupStoreData {
        if (!file.exists()) return GroupStoreData()
        return try {
            val decoded = json.decodeFromString<GroupStoreData>(file.readText())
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
                    appContext, com.tuxunchat.android.util.StoreRecovery.GROUP
                )
            }
            GroupStoreData()
        }
    }
}
