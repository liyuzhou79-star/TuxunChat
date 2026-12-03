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
 * Temporary-room preferences (design card §118.1), one JSON file
 * keyed by user id (per-account, `temp_room_prefs_<uid>.json`).
 * Pins and destructions are local-only and per-account — the
 * server row lives until its 30-day expiry either way (schema-v15
 * has no DELETE policy), and the peer's room is untouched.
 */
class TempRoomPrefsStore(context: Context) {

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

    val prefs = MutableStateFlow(TempRoomPrefs())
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
                        filesDir, "temp_room_prefs.json", "temp_room_prefs_$it.json"
                    )
                }
                prefs.value = activeFile?.let { readFromDisk(it) } ?: TempRoomPrefs()
                loaded.value = true
            }
        }
    }

    /** Pins (or unpins) a room in this device's list. */
    fun setPinned(roomId: String, pinned: Boolean) {
        ioScope.launch {
            mutex.withLock {
                val current = prefs.value
                val nextPins = if (pinned) current.pins + roomId else current.pins - roomId
                if (nextPins == current.pins) return@withLock
                val next = current.copy(pins = nextPins)
                prefs.value = next
                persist(next)
            }
        }
    }

    /**
     * Destroys a room on this device: it leaves the list and its
     * pin goes with it. The server row and the peer are untouched.
     */
    fun destroy(roomId: String) {
        ioScope.launch {
            mutex.withLock {
                val current = prefs.value
                if (roomId in current.destroyed && roomId !in current.pins) {
                    return@withLock
                }
                val next = current.copy(
                    pins = current.pins - roomId,
                    destroyed = current.destroyed + roomId
                )
                prefs.value = next
                persist(next)
            }
        }
    }

    private fun readFromDisk(file: File): TempRoomPrefs {
        if (!file.exists()) return TempRoomPrefs()
        return try {
            json.decodeFromString<TempRoomPrefsData>(file.readText()).let {
                TempRoomPrefs(pins = it.pins, destroyed = it.destroyed)
            }
        } catch (e: Exception) {
            // Audit D15: keep the undecodable file as evidence instead of silently starting empty.
            if (com.tuxunchat.android.util.AtomicFiles.preserveCorrupt(file)) {
                com.tuxunchat.android.util.StoreRecovery.record(
                    appContext, com.tuxunchat.android.util.StoreRecovery.TEMP_ROOM_PREFS
                )
            }
            TempRoomPrefs()
        }
    }

    private fun persist(value: TempRoomPrefs) {
        val target = activeFile ?: return
        try {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                target,
                json.encodeToString(
                    TempRoomPrefsData.serializer(),
                    TempRoomPrefsData(value.pins, value.destroyed)
                )
            )
        } catch (e: Exception) {
            // Same stance as remarks: a lost preference is not data loss.
        }
    }

    @Serializable
    data class TempRoomPrefs(
        val pins: Set<String> = emptySet(),
        val destroyed: Set<String> = emptySet()
    )

    @Serializable
    private data class TempRoomPrefsData(
        val pins: Set<String> = emptySet(),
        val destroyed: Set<String> = emptySet()
    )
}
