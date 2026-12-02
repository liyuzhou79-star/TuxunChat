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
 * My local remarks for friends (design card §13.2), one JSON file
 * keyed by user id (per-account since 1.9.2, audit A1:
 * `remarks_<uid>.json`). Remarks never leave this device — no server
 * column, no sync. All display surfaces resolve names through
 * [DisplayNames] with the map this store publishes.
 */
class RemarksStore(context: Context) {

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

    val remarks = MutableStateFlow<Map<String, String>>(emptyMap())
    val loaded = MutableStateFlow(false)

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
                    AccountScope.scopedFile(filesDir, "remarks.json", "remarks_$it.json")
                }
                remarks.value = activeFile?.let { readFromDisk(it) } ?: emptyMap()
                loaded.value = true
            }
        }
    }

    /** Reloads the currently bound account's file from disk. */
    fun loadAsync() {
        ioScope.launch {
            mutex.withLock {
                remarks.value = activeFile?.let { readFromDisk(it) } ?: emptyMap()
                loaded.value = true
            }
        }
    }

    /** Sets (or, with blank text, clears) my remark for [userId]. */
    fun setRemark(userId: String, raw: String?) {
        val cleaned = DisplayNames.sanitize(raw)
        ioScope.launch {
            mutex.withLock {
                val current = remarks.value
                val next = if (cleaned == null) {
                    if (userId !in current) return@withLock
                    current - userId
                } else {
                    if (current[userId] == cleaned) return@withLock
                    current + (userId to cleaned)
                }
                remarks.value = next
                persist(next)
            }
        }
    }

    fun remarkFor(userId: String): String? = remarks.value[userId]

    /**
     * Import merge for a chat-history export (§14.2): remarks this
     * device already has win; imported ones only fill gaps.
     * Returns how many remarks were brought in.
     */
    suspend fun importAll(imported: Map<String, String>): Int {
        mutex.withLock {
            val (merged, added) = ChatExportLogic.mergeExistingWins(remarks.value, imported)
            if (added > 0) {
                remarks.value = merged
                persist(merged)
            }
            return added
        }
    }

    private fun readFromDisk(file: File): Map<String, String> {
        if (!file.exists()) return emptyMap()
        return try {
            json.decodeFromString<RemarksData>(file.readText()).remarks
        } catch (e: Exception) {
            // Audit D15: keep the undecodable file as evidence instead of silently starting empty.
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)) {
                com.tuxunchat.android.util.StoreRecovery.record(
                    appContext, com.tuxunchat.android.util.StoreRecovery.REMARKS
                )
            }
            emptyMap()
        }
    }

    private fun persist(map: Map<String, String>) {
        val target = activeFile ?: return
        try {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(target, json.encodeToString(RemarksData.serializer(), RemarksData(map)))
        } catch (e: Exception) {
            // Same stance as drafts: a lost remark write is not data loss.
        }
    }

    @Serializable
    private data class RemarksData(val remarks: Map<String, String> = emptyMap())
}
