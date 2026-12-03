package com.tuxunchat.android.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Pure pinned-fold rules (design card §103.3), unit-tested:
 * the unread total shown on the folded header row.
 */
object PinnedFoldLogic {

    /** One folded row's share of the header total. */
    data class PinnedRow(val unread: Int, val muted: Boolean)

    /**
     * Unread summed over the folded rows, muted rows left out —
     * the §11.4 badge rule, same as the bottom navigation badge.
     * A marked-unread flag is already inside [PinnedRow.unread]
     * (§99.1), so it is counted exactly once.
     */
    fun pinnedUnread(rows: List<PinnedRow>): Int =
        rows.filter { !it.muted }.sumOf { it.unread }
}

/**
 * Whether the pinned section of the conversation list is expanded,
 * kept per account in its own local file (`pinned_fold_<uid>.json`).
 * A pure display preference: it never leaves the device, never
 * enters the chat store or any export. Default true — the list
 * looks exactly as before until the user folds it once.
 */
class PinnedFoldStore(context: Context) {

    private val filesDir = context.applicationContext.filesDir
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var boundUid: String? = null
    /** Audit D10 shape: bumped on every (re)bind; a stale load checks it before publishing. */
    private val bindGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile
    private var activeFile: File? = null

    val expanded = MutableStateFlow(true)

    /**
     * Points the store at [uid]'s file and loads it. A null [uid]
     * unbinds and resets to the default (expanded).
     */
    fun bindAccount(uid: String?) {
        if (uid == boundUid) return
        boundUid = uid
        val generation = bindGeneration.incrementAndGet()
        ioScope.launch {
            mutex.withLock {
                if (generation != bindGeneration.get()) return@withLock
                activeFile = uid?.let {
                    AccountScope.scopedFile(filesDir, "pinned_fold.json", "pinned_fold_$it.json")
                }
                expanded.value = activeFile?.let { readFromDisk(it) } ?: true
            }
        }
    }

    /** Persists the new expanded state (fire-and-forget from the UI). */
    fun setExpanded(value: Boolean) {
        ioScope.launch {
            mutex.withLock {
                if (expanded.value == value) return@withLock
                expanded.value = value
                persist(value)
            }
        }
    }

    private fun readFromDisk(file: File): Boolean {
        if (!file.exists()) return true
        return try {
            json.decodeFromString<Boolean>(file.readText())
        } catch (e: Exception) {
            runCatching { com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file) }
            true
        }
    }

    private fun persist(value: Boolean) {
        val target = activeFile ?: return
        try {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                target, json.encodeToString(value)
            )
        } catch (e: Exception) {
            // A fold state that fails to persist is a lost
            // convenience, not data loss.
        }
    }
}
