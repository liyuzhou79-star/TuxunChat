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
import java.util.concurrent.atomic.AtomicInteger

/**
 * One pinned message as kept on this device (design card §110).
 * [preview] and [senderName] are snapshots taken at pin time —
 * the same snapshot semantics as quote / forward (the sender's
 * name and the summary as they were when pinned; a later remark
 * change does not rewrite them). The snapshot is plaintext, local
 * only, never uploaded — the same posture as favorites and drafts.
 */
@Serializable
data class PinnedEntry(
    val messageId: String,
    val preview: String,
    val senderName: String,
    val senderId: String,
    val pinnedAtMs: Long
)

/**
 * Pure pin rules (design card §110), unit-tested. Pins are kept
 * per conversation, newest first; the bar shows the newest one.
 */
object PinnedMessagesLogic {

    /** Builds the stored entry from a bubble's quote snapshot. */
    fun entryOf(
        messageId: String,
        senderId: String,
        quote: QuoteData,
        nowMs: Long = System.currentTimeMillis()
    ): PinnedEntry = PinnedEntry(
        messageId = messageId,
        preview = quote.summary,
        senderName = quote.senderName,
        senderId = senderId,
        pinnedAtMs = nowMs
    )

    /**
     * Whether this message may be pinned at all. Pending / failed
     * rows are unsettled, temp rooms keep nothing, burn messages
     * vanish on their own, recalled rows are already system lines.
     * Media, voice, video and cards are all pinnable — pinning
     * never moves a message out of its conversation, so the
     * transfer / packet credential rule (§85.3/§86.1) does not apply.
     */
    fun isPinnable(
        pending: Boolean,
        failed: Boolean,
        tempRoom: Boolean,
        burnSeconds: Int?,
        recalledAt: String?
    ): Boolean =
        !pending && !failed && !tempRoom && burnSeconds == null && recalledAt == null

    /**
     * Pins [entry] at the front. Re-pinning an already-pinned
     * message is a no-op — the same list instance comes back, so
     * the store can skip the write.
     */
    fun pin(pins: List<PinnedEntry>, entry: PinnedEntry): List<PinnedEntry> =
        if (pins.any { it.messageId == entry.messageId }) pins
        else listOf(entry) + pins

    /** Removes the pin for [messageId]; absent ids change nothing. */
    fun unpin(pins: List<PinnedEntry>, messageId: String): List<PinnedEntry> =
        pins.filterNot { it.messageId == messageId }

    /**
     * Drops pins whose message has been recalled. Only recalled ids
     * are dropped — never pins whose message is merely absent from
     * the loaded timeline: the local store caps merges at 300 rows,
     * so an old pinned message may legitimately not be in memory.
     */
    fun pruneRecalled(
        pins: List<PinnedEntry>,
        recalledIds: Set<String>
    ): List<PinnedEntry> =
        pins.filterNot { it.messageId in recalledIds }
}

/**
 * Pinned messages, kept per conversation in this account's local
 * file (`pins_<uid>.json`), mirroring DraftsStore: per-account
 * since the first version that has pins (no legacy file to adopt),
 * atomic writes, a corrupt file kept as evidence instead of being
 * silently dropped (audit D15). Pins never leave the device.
 */
class PinnedMessagesStore(context: Context) {

    private val appContext = context.applicationContext
    private val filesDir = context.applicationContext.filesDir
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var boundUid: String? = null

    /** Audit D10: bumped on every (re)bind; a stale load checks it before publishing. */
    private val bindGeneration = AtomicInteger(0)

    @Volatile
    private var activeFile: File? = null

    val pins = MutableStateFlow<Map<String, List<PinnedEntry>>>(emptyMap())
    val loaded = MutableStateFlow(false)

    /**
     * Points the store at [uid]'s file and loads it. A null [uid]
     * unbinds and clears in-memory state.
     */
    fun bindAccount(uid: String?) {
        if (uid == boundUid && (uid == null || loaded.value)) return
        boundUid = uid
        val generation = bindGeneration.incrementAndGet()
        loaded.value = false
        ioScope.launch {
            mutex.withLock {
                if (generation != bindGeneration.get()) return@withLock
                activeFile = uid?.let { File(filesDir, "pins_$it.json") }
                pins.value = activeFile?.let { readFromDisk(it) } ?: emptyMap()
                loaded.value = true
            }
        }
    }

    /** Pins [entry] in [convKey]'s list (newest first). */
    fun pin(convKey: String, entry: PinnedEntry) {
        ioScope.launch {
            mutex.withLock {
                val current = pins.value
                val list = current[convKey] ?: emptyList()
                val next = PinnedMessagesLogic.pin(list, entry)
                if (next === list) return@withLock
                val map = current + (convKey to next)
                pins.value = map
                persist(map)
            }
        }
    }

    /** Removes the pin for [messageId] in [convKey]'s list. */
    fun unpin(convKey: String, messageId: String) {
        ioScope.launch {
            mutex.withLock {
                val current = pins.value
                val list = current[convKey] ?: return@withLock
                val next = PinnedMessagesLogic.unpin(list, messageId)
                if (next.size == list.size) return@withLock
                val map = if (next.isEmpty()) current - convKey else current + (convKey to next)
                pins.value = map
                persist(map)
            }
        }
    }

    /**
     * Drops pins whose messages are in [recalledIds]. No-ops when
     * nothing is dropped, so the lists can call it on every
     * messages change without rewriting the file.
     */
    fun prune(convKey: String, recalledIds: Set<String>) {
        if (recalledIds.isEmpty()) return
        ioScope.launch {
            mutex.withLock {
                val current = pins.value
                val list = current[convKey] ?: return@withLock
                val next = PinnedMessagesLogic.pruneRecalled(list, recalledIds)
                if (next.size == list.size) return@withLock
                val map = if (next.isEmpty()) current - convKey else current + (convKey to next)
                pins.value = map
                persist(map)
            }
        }
    }

    private fun readFromDisk(file: File): Map<String, List<PinnedEntry>> {
        if (!file.exists()) return emptyMap()
        return try {
            json.decodeFromString<PinsData>(file.readText()).pins
        } catch (e: Exception) {
            // Audit D15: keep the undecodable file as evidence instead of silently starting empty.
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)) {
                com.tuxunchat.android.util.StoreRecovery.record(
                    appContext, com.tuxunchat.android.util.StoreRecovery.PINS
                )
            }
            emptyMap()
        }
    }

    private fun persist(map: Map<String, List<PinnedEntry>>) {
        val target = activeFile ?: return
        try {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                target, json.encodeToString(PinsData.serializer(), PinsData(map))
            )
        } catch (e: Exception) {
            // A pin that fails to persist is a lost convenience, not data loss.
        }
    }

    @Serializable
    private data class PinsData(val pins: Map<String, List<PinnedEntry>> = emptyMap())
}
