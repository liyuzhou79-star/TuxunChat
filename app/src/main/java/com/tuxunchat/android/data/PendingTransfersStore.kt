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
 * Unclaimed transfers per peer (design card §118.1), one JSON
 * file keyed by user id (per-account, `pending_transfers_<uid>.json`).
 * The list flag reads this store × the TCPay status cache: the
 * store remembers that a transfer arrived (and when), the cache
 * says whether it is still pending. Entries never leave this
 * device — no server column, no sync.
 *
 * Feeds: a transfer I send, a transfer that arrives (same decrypt
 * the share-request notice already does), and the chat screen's
 * entry effect (history / catch-up). Entries older than 48 h are
 * swept on write — past the 24-hour claim window they can never
 * be pending again.
 */
class PendingTransfersStore(context: Context) {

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

    /** peer id -> transfer id -> created ms. */
    val transfers = MutableStateFlow<Map<String, Map<String, Long>>>(emptyMap())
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
                activeFile = uid?.let {
                    AccountScope.scopedFile(
                        filesDir, "pending_transfers.json", "pending_transfers_$it.json"
                    )
                }
                transfers.value = activeFile?.let { readFromDisk(it) } ?: emptyMap()
                loaded.value = true
            }
        }
    }

    /** Notes one transfer for [peerId] (created at [createdMs]). */
    fun noteTransfer(peerId: String, transferId: String, createdMs: Long) {
        noteTransfers(peerId, mapOf(transferId to createdMs))
    }

    /** Notes several transfers for [peerId] at once (entry effect). */
    fun noteTransfers(peerId: String, noted: Map<String, Long>) {
        if (noted.isEmpty()) return
        ioScope.launch {
            mutex.withLock {
                val current = transfers.value
                val peer = current[peerId].orEmpty()
                val merged = peer + noted
                if (merged == peer) return@withLock
                val next = sweep(current + (peerId to merged))
                transfers.value = next
                persist(next)
            }
        }
    }

    /** Forgets a transfer (claimed / refunded / withdrawn). */
    fun dropTransfer(peerId: String, transferId: String) {
        ioScope.launch {
            mutex.withLock {
                val current = transfers.value
                val peer = current[peerId] ?: return@withLock
                if (transferId !in peer) return@withLock
                val nextPeer = peer - transferId
                val next = if (nextPeer.isEmpty()) current - peerId
                else current + (peerId to nextPeer)
                transfers.value = next
                persist(next)
            }
        }
    }

    /** Drops every entry older than the 48-hour retention. */
    private fun sweep(
        map: Map<String, Map<String, Long>>,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, Map<String, Long>> {
        val cutoff = nowMs - TransferPendingLogic.STORE_RETENTION_MS
        return map.mapValues { (_, peer) ->
            peer.filterValues { it >= cutoff }
        }.filterValues { it.isNotEmpty() }
    }

    private fun readFromDisk(file: File): Map<String, Map<String, Long>> {
        if (!file.exists()) return emptyMap()
        return try {
            json.decodeFromString<PendingTransfersData>(file.readText()).transfers
        } catch (e: Exception) {
            // Audit D15: keep the undecodable file as evidence instead of silently starting empty.
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)) {
                com.tuxunchat.android.util.StoreRecovery.record(
                    appContext, com.tuxunchat.android.util.StoreRecovery.PENDING_TRANSFERS
                )
            }
            emptyMap()
        }
    }

    private fun persist(map: Map<String, Map<String, Long>>) {
        val target = activeFile ?: return
        try {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                target,
                json.encodeToString(
                    PendingTransfersData.serializer(), PendingTransfersData(map)
                )
            )
        } catch (e: Exception) {
            // Same stance as remarks: a lost note is not data loss —
            // the chat screen's entry effect re-notes it on open.
        }
    }

    @Serializable
    private data class PendingTransfersData(
        val transfers: Map<String, Map<String, Long>> = emptyMap()
    )
}
