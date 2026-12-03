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
 * Pure decisions for re-editing after a recall (design card
 * §116.1). The recalled text is snapshotted at recall time, in
 * the host screen's recall-success branch — the repository never
 * sees plaintext, and the timeline stops decoding the row once
 * it is a system line, so there is no later moment to read it
 * back from.
 */
object RecalledTextsLogic {

    /**
     * Whether the recalled text of this row may be snapshotted
     * at recall time. Only my own plain text counts: media,
     * voice, video and cards carry no editable text; spoiler
     * ranges index the old body, so a rewrite would lay the
     * hidden text bare; burn messages vanish on their own and
     * must leave nothing behind; temp rooms keep nothing. A
     * blank or undecryptable body snapshots nothing.
     */
    fun canCapture(
        isText: Boolean,
        decoded: TextEnvelope.Decoded?,
        burnSeconds: Int?,
        tempRoom: Boolean
    ): Boolean {
        if (!isText || decoded == null) return false
        if (!decoded.isPlainText || decoded.hasSpoiler) return false
        if (decoded.body.isBlank()) return false
        if (burnSeconds != null) return false
        if (tempRoom) return false
        return true
    }

    /**
     * Whether the recall line may offer "Edit again" for this
     * row. The row must be mine, a text row, already recalled,
     * not burning, outside a temp room — and a snapshot must
     * exist for it. The snapshot is the only source of the text:
     * without one the button must not appear, even for a text
     * row I recalled (for example a recall from before this
     * version shipped).
     */
    fun canShowReedit(
        isMine: Boolean,
        isText: Boolean,
        recalledAt: String?,
        burnSeconds: Int?,
        tempRoom: Boolean,
        storedText: String?
    ): Boolean {
        if (!isMine || !isText) return false
        if (recalledAt == null) return false
        if (burnSeconds != null) return false
        if (tempRoom) return false
        if (storedText.isNullOrBlank()) return false
        return true
    }

    /**
     * Adds a snapshot for [messageId]. A snapshot already on
     * file is never overwritten — recall is one-way, so the first
     * snapshot is the only one there can be; keeping it is what
     * makes a repeat tap show the same words. Returns the same
     * map instance when nothing changes, so the store can skip
     * the write.
     */
    fun put(
        texts: Map<String, String>,
        messageId: String,
        text: String
    ): Map<String, String> =
        if (texts.containsKey(messageId)) texts
        else texts + (messageId to text)

    /** Drops the snapshot for [messageId]; absent ids change nothing. */
    fun drop(
        texts: Map<String, String>,
        messageId: String
    ): Map<String, String> =
        if (!texts.containsKey(messageId)) texts
        else texts - messageId
}

/**
 * Recalled-text snapshots, kept per account in this account's
 * local file (`recalled_<uid>.json`), mirroring
 * PinnedMessagesStore: per-account since the first version that
 * has them (no legacy file to adopt), atomic writes, a corrupt
 * file kept as evidence instead of being silently dropped
 * (audit D15). The snapshots never leave the device. The map is
 * flat — message ids are server UUIDs (recall refuses local
 * ids), so no conversation key is needed to keep them apart.
 * Stale entries (their row is gone) are inert: the show gate
 * requires the row to be in the timeline and recalled.
 */
class RecalledTextsStore(context: Context) {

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

    val texts = MutableStateFlow<Map<String, String>>(emptyMap())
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
                activeFile = uid?.let { File(filesDir, "recalled_$it.json") }
                texts.value = activeFile?.let { readFromDisk(it) } ?: emptyMap()
                loaded.value = true
            }
        }
    }

    /**
     * Snapshots [text] for [messageId]. A snapshot already on
     * file is never overwritten — recall is one-way, so the first
     * snapshot is the only one there can be; keeping it is what
     * makes a repeat tap show the same words.
     */
    fun save(messageId: String, text: String) {
        ioScope.launch {
            mutex.withLock {
                val next = RecalledTextsLogic.put(texts.value, messageId, text)
                if (next === texts.value) return@withLock
                texts.value = next
                persist(next)
            }
        }
    }

    /** Drops the snapshot for [messageId]; absent ids change nothing. */
    fun remove(messageId: String) {
        ioScope.launch {
            mutex.withLock {
                val next = RecalledTextsLogic.drop(texts.value, messageId)
                if (next === texts.value) return@withLock
                texts.value = next
                persist(next)
            }
        }
    }

    private fun readFromDisk(file: File): Map<String, String> {
        if (!file.exists()) return emptyMap()
        return try {
            json.decodeFromString<RecalledData>(file.readText()).texts
        } catch (e: Exception) {
            // Audit D15: keep the undecodable file as evidence instead of silently starting empty.
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)) {
                com.tuxunchat.android.util.StoreRecovery.record(
                    appContext, com.tuxunchat.android.util.StoreRecovery.RECALLED
                )
            }
            emptyMap()
        }
    }

    private fun persist(map: Map<String, String>) {
        val target = activeFile ?: return
        try {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                target, json.encodeToString(RecalledData.serializer(), RecalledData(map))
            )
        } catch (e: Exception) {
            // A snapshot that fails to persist is a lost convenience, not data loss.
        }
    }

    @Serializable
    private data class RecalledData(val texts: Map<String, String> = emptyMap())
}
