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
import java.util.UUID

@Serializable
private data class StickersData(
    /** Sticker file names, newest first. */
    val files: List<String> = emptyList()
)

/**
 * Custom stickers (design card §17.6): the user's own sticker pack,
 * kept on-device only as plaintext image files under a per-account
 * directory (`stickers_<uid>/`, audit A1 pattern). Sending a sticker
 * seals the bytes end-to-end like a chat image (stk1:/gstk1:); this
 * store is just the local pack the picker shows.
 */
class StickersStore(context: Context) {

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
    private var dir = File(filesDir, "stickers").apply { mkdirs() }

    private val indexFile: File get() = File(dir, "stickers.json")

    private var data = StickersData()

    /** Sticker file names, newest first. */
    val stickers = MutableStateFlow<List<String>>(emptyList())
    val loaded = MutableStateFlow(false)

    fun bindAccount(uid: String?) {
        if (uid == boundUid && (uid == null || loaded.value)) return
        boundUid = uid
        val generation = bindGeneration.incrementAndGet()
        loaded.value = false
        ioScope.launch {
            mutex.withLock {
                if (generation != bindGeneration.get()) return@withLock
                dir = if (uid == null) {
                    File(filesDir, "stickers").apply { mkdirs() }
                } else {
                    AccountScope.scopedDir(filesDir, "stickers", "stickers_$uid")
                }
                data = if (uid == null) StickersData() else readFromDisk()
                publish()
                loaded.value = true
            }
        }
    }

    /** Adds [bytes] as a new sticker; returns its file name, or null on failure. */
    suspend fun add(bytes: ByteArray): String? {
        mutex.withLock {
            if (boundUid == null) return null
            // §54 F5: MAX_STICKERS was declared with the pack in
            // §17.6 but never enforced anywhere — the pack grew
            // without limit. A full pack refuses the add (the UI's
            // existing failure snackbar explains); old stickers are
            // never silently deleted to make room.
            if (data.files.size >= MAX_STICKERS) return null
            val name = UUID.randomUUID().toString() + ".img"
            val written = runCatching {
                File(dir, name).writeBytes(bytes)
                true
            }.getOrDefault(false)
            if (!written) return null
            data = StickersData(listOf(name) + data.files)
            persist()
            return name
        }
    }

    /** Removes one sticker and its file. */
    suspend fun remove(name: String) {
        mutex.withLock {
            data = StickersData(data.files.filterNot { it == name })
            runCatching { File(dir, name).delete() }
            persist()
        }
    }

    /** The plaintext bytes of one sticker, or null when the file is gone. */
    fun bytes(name: String): ByteArray? =
        runCatching { File(dir, name).readBytes() }.getOrNull()

    /** The file of one sticker (for image decoding in the picker). */
    fun file(name: String): File = File(dir, name)

    private fun publish() {
        stickers.value = data.files
    }

    private fun persist() {
        publish()
        if (boundUid == null) return
        try {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(indexFile, json.encodeToString(data))
        } catch (e: Exception) {
            // Losing the index only loses the pack order, never a chat.
        }
    }

    private fun readFromDisk(): StickersData {
        if (!indexFile.exists()) return StickersData()
        return try {
            val decoded = json.decodeFromString<StickersData>(indexFile.readText())
            // Files deleted out from under the index must not render
            // as broken stickers.
            StickersData(decoded.files.filter { File(dir, it).exists() })
        } catch (e: Exception) {
            // Audit D15: keep the undecodable file as evidence instead of silently starting empty.
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(indexFile)) {
                com.tuxunchat.android.util.StoreRecovery.record(
                    appContext, com.tuxunchat.android.util.StoreRecovery.STICKERS
                )
            }
            StickersData()
        }
    }

    companion object {
        /** The pack is a personal shortcut, not an archive: cap it. */
        const val MAX_STICKERS = 200
    }
}
