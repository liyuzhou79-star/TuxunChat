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

/**
 * Pure draft rules (design card §13.4), unit-tested: conversation
 * keys, and the normalize step that decides what a draft text means
 * (blank text clears the draft instead of storing an empty string).
 */
object DraftLogic {

    fun peerKey(peerId: String): String = "peer:$peerId"

    fun groupKey(groupId: String): String = "group:$groupId"

    /** The text to store, or null when the draft must be cleared. */
    fun normalize(text: String): String? = text.trim().ifEmpty { null }
}

/**
 * Unsent input text, kept per conversation in its own local file
 * (per-account since 1.9.2, audit A1: `drafts_<uid>.json`). Drafts
 * are plaintext the user typed but never sent, so they deliberately
 * do NOT live in the ciphertext-only chat store; they never leave
 * the device. Writes are fire-and-forget from the UI (debounced by
 * the caller); reads come from the flow.
 */
class DraftsStore(context: Context) {

    private val filesDir = context.applicationContext.filesDir
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var boundUid: String? = null

    @Volatile
    private var activeFile: File? = null

    val drafts = MutableStateFlow<Map<String, String>>(emptyMap())
    val loaded = MutableStateFlow(false)

    /**
     * Points the store at [uid]'s file (adopting the legacy global
     * file for the first account bound after the upgrade) and loads
     * it. A null [uid] unbinds and clears in-memory state.
     */
    fun bindAccount(uid: String?) {
        if (uid == boundUid && (uid == null || loaded.value)) return
        boundUid = uid
        loaded.value = false
        ioScope.launch {
            mutex.withLock {
                activeFile = uid?.let {
                    AccountScope.scopedFile(filesDir, "drafts.json", "drafts_$it.json")
                }
                drafts.value = activeFile?.let { readFromDisk(it) } ?: emptyMap()
                loaded.value = true
            }
        }
    }

    /** Reloads the currently bound account's file from disk. */
    fun loadAsync() {
        ioScope.launch {
            mutex.withLock {
                drafts.value = activeFile?.let { readFromDisk(it) } ?: emptyMap()
                loaded.value = true
            }
        }
    }

    /** Stores [text] as the draft for [key]; blank text clears it. */
    fun setDraft(key: String, text: String) {
        val normalized = DraftLogic.normalize(text)
        ioScope.launch {
            mutex.withLock {
                val current = drafts.value
                val next = if (normalized == null) {
                    if (key !in current) return@withLock
                    current - key
                } else {
                    if (current[key] == normalized) return@withLock
                    current + (key to normalized)
                }
                drafts.value = next
                persist(next)
            }
        }
    }

    fun draftFor(key: String): String? = drafts.value[key]

    /**
     * Import merge for a chat-history export (§14.2): drafts this
     * device already has win; imported ones only fill gaps.
     * Returns how many drafts were brought in.
     */
    suspend fun importAll(imported: Map<String, String>): Int {
        mutex.withLock {
            val (merged, added) = ChatExportLogic.mergeExistingWins(drafts.value, imported)
            if (added > 0) {
                drafts.value = merged
                persist(merged)
            }
            return added
        }
    }

    private fun readFromDisk(file: File): Map<String, String> {
        if (!file.exists()) return emptyMap()
        return try {
            json.decodeFromString<DraftsData>(file.readText()).drafts
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun persist(map: Map<String, String>) {
        val target = activeFile ?: return
        try {
            target.writeText(json.encodeToString(DraftsData.serializer(), DraftsData(map)))
        } catch (e: Exception) {
            // A draft that fails to persist is a lost convenience, not data loss.
        }
    }

    @Serializable
    private data class DraftsData(val drafts: Map<String, String> = emptyMap())
}
