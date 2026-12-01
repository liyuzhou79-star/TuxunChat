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
private data class FavoritesData(
    val entries: List<FavoriteEntry> = emptyList()
)

/**
 * On-device favorites store (design card §12.4): one JSON index plus
 * one plaintext attachment file per image/voice favorite under
 * filesDir/favorites/. Plaintext is the documented design (see
 * [FavoriteEntry]); nothing here is ever uploaded.
 */
class FavoritesStore(context: Context) {

    private val dir = File(context.applicationContext.filesDir, "favorites").apply { mkdirs() }
    private val indexFile = File(dir, "favorites.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var data = FavoritesData()

    val entries = MutableStateFlow<List<FavoriteEntry>>(emptyList())
    val loaded = MutableStateFlow(false)

    fun loadAsync() {
        ioScope.launch {
            mutex.withLock {
                data = readFromDisk()
                publish()
                loaded.value = true
            }
        }
    }

    /**
     * Stores [entry]; for image/voice favorites [attachmentBytes] are
     * the decrypted plaintext bytes, written to the entry's file
     * first. Returns false when the message was already favorited
     * (nothing is written then).
     */
    suspend fun add(entry: FavoriteEntry, attachmentBytes: ByteArray?): Boolean {
        mutex.withLock {
            val (next, added) = FavoritesLogic.add(data.entries, entry)
            if (!added) return false
            if (attachmentBytes != null && entry.fileName != null) {
                runCatching { File(dir, entry.fileName).writeBytes(attachmentBytes) }
            }
            data = FavoritesData(next)
            persist()
            return true
        }
    }

    /** Removes one favorite and its attachment file, if any. */
    suspend fun remove(id: String) {
        mutex.withLock {
            val victim = data.entries.firstOrNull { it.id == id } ?: return
            data = FavoritesData(FavoritesLogic.remove(data.entries, id))
            victim.fileName?.let { runCatching { File(dir, it).delete() } }
            persist()
        }
    }

    /**
     * Import merge for a chat-history export (§14.2): only entries
     * that are not already here are added, and only their attachment
     * files are written. Returns how many entries were brought in.
     */
    suspend fun importEntries(
        imported: List<FavoriteEntry>,
        files: Map<String, ByteArray>
    ): Int {
        mutex.withLock {
            val (merged, added) = ChatExportLogic.mergeFavorites(data.entries, imported)
            if (added == 0) return 0
            val existingIds = data.entries.mapTo(HashSet()) { it.id }
            for (entry in merged) {
                if (entry.id in existingIds) continue
                val bytes = entry.fileName?.let { files[it] } ?: continue
                runCatching { File(dir, entry.fileName!!).writeBytes(bytes) }
            }
            data = FavoritesData(merged)
            persist()
            return added
        }
    }

    /** The plaintext attachment file of an image/voice favorite. */
    fun attachmentFile(entry: FavoriteEntry): File? =
        entry.fileName?.let { File(dir, it) }

    /** Reads an attachment's plaintext bytes, or null when missing. */
    fun attachmentBytes(entry: FavoriteEntry): ByteArray? {
        val file = attachmentFile(entry) ?: return null
        return runCatching { file.readBytes() }.getOrNull()
    }

    private fun publish() {
        entries.value = data.entries
    }

    private fun persist() {
        publish()
        try {
            indexFile.writeText(json.encodeToString(data))
        } catch (e: Exception) {
            // A failed index write must not break the chat UI; the
            // favorite simply does not survive a restart.
        }
    }

    private fun readFromDisk(): FavoritesData {
        if (!indexFile.exists()) return FavoritesData()
        return try {
            val decoded = json.decodeFromString<FavoritesData>(indexFile.readText())
            FavoritesData(FavoritesLogic.sorted(decoded.entries))
        } catch (e: Exception) {
            FavoritesData()
        }
    }
}
