package com.tuxunchat.android.data

import android.content.Context
import com.tuxunchat.android.util.AtomicFiles
import com.tuxunchat.android.util.CrashGuard
import com.tuxunchat.android.util.ProfileCacheLogic
import com.tuxunchat.android.util.StoreRecovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Cached friend profiles (design card §120), one JSON file per
 * account: `profiles_<uid>.json`. Every screen that shows a
 * friend's name or avatar reads through here instead of hitting
 * PostgREST on every open — the row is shown from the cache
 * first, and a stale row is refreshed quietly in the background.
 *
 * This is NOT the §59.21 cold-start cache (`profile_cache_<uid>.json`,
 * one row, the current account only, owned by AuthRepository):
 * different file, different class, different job. The two never
 * read each other.
 *
 * Rules, all pinned by the design card:
 * - a row younger than [ProfileCacheLogic.FRESH_MS] needs no
 *   network; an older row is still shown while a background
 *   refresh fetches the new one (stale-while-revalidate);
 * - the cache never holds key material: the bound account's own
 *   row is stored with keyBackup stripped;
 * - a failed fetch never blanks the screen — what the cache has
 *   is what the screen shows;
 * - a "user does not exist" answer is never cached.
 */
class ProfileCache(context: Context) {

    /** What a foreground fetch did, so callers can tell "no rows because the fetch failed" from "no rows because nobody exists". */
    data class ResolveResult(
        val rows: Map<String, Profile>,
        val fetchFailed: Boolean
    )

    private val appContext = context.applicationContext
    private val filesDir = context.applicationContext.filesDir
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val ioScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CrashGuard.backgroundHandler
    )

    @Volatile
    private var boundUid: String? = null

    /** Bumped on every (re)bind; a stale load or refresh checks it before publishing. */
    private val bindGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile
    private var activeFile: File? = null

    private val _entries = MutableStateFlow<Map<String, CachedEntry>>(emptyMap())

    /** Bumped on every put/invalidate, so a screen can re-read on change. */
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version

    /** Ids a background refresh just landed, so live screens can pick them up. */
    private val _updates = MutableSharedFlow<Set<String>>(extraBufferCapacity = 16)
    val updates: SharedFlow<Set<String>> = _updates

    /** Ids a background refresh is already fetching; never fetch the same id twice at once. */
    private val refreshing = mutableSetOf<String>()

    /**
     * Points the store at [uid]'s file (adopting the legacy global
     * file for the first account bound after the upgrade) and loads
     * it. A null [uid] unbinds and clears in-memory state.
     */
    fun bindAccount(uid: String?) {
        if (uid == boundUid && (uid == null || _entries.value.isNotEmpty())) return
        boundUid = uid
        val generation = bindGeneration.incrementAndGet()
        ioScope.launch {
            mutex.withLock {
                if (generation != bindGeneration.get()) return@withLock
                if (uid == null) {
                    activeFile = null
                    _entries.value = emptyMap()
                    _version.value++
                    return@withLock
                }
                activeFile = AccountScope.scopedFile(
                    filesDir, "profiles.json", ProfileCacheLogic.fileNameFor(uid)
                )
                _entries.value = activeFile?.let { readFromDisk(it) } ?: emptyMap()
                _version.value++
            }
        }
    }

    /** The cached rows for [ids], whatever their age. Empty before the disk load finishes. */
    fun snapshot(ids: Collection<String>): Map<String, Profile> {
        val entries = _entries.value
        return ids.filter { it.isNotBlank() }.distinct()
            .mapNotNull { id -> entries[id]?.profile?.let { id to it } }
            .toMap()
    }

    /** The fetch time of one cached row, or null when it is not cached. */
    fun fetchedMs(id: String): Long? = _entries.value[id]?.fetchedMs

    /**
     * The one stale-while-revalidate entry point. Returns the cached
     * rows plus any rows [fetch] had to go and get for ids the
     * cache did not have. Stale rows are returned as-is and
     * refreshed in the background; a failed fetch for missing ids
     * still returns whatever the cache had, and only reports
     * [ResolveResult.fetchFailed] when nothing at all came back.
     */
    suspend fun resolve(
        ids: Collection<String>,
        fetch: suspend (List<String>) -> Map<String, Profile>?
    ): ResolveResult {
        val wanted = ids.filter { it.isNotBlank() }.distinct()
        if (wanted.isEmpty()) return ResolveResult(emptyMap(), false)
        val uidAtStart = boundUid
        val nowMs = System.currentTimeMillis()
        val snap = _entries.value
        val cached = wanted.mapNotNull { id -> snap[id]?.let { id to it } }.toMap()
        val missing = wanted - cached.keys
        val stale = cached.filter { (_, entry) ->
            !ProfileCacheLogic.isFresh(entry.fetchedMs, nowMs)
        }.keys.toList()
        if (stale.isNotEmpty()) launchBackgroundRefresh(stale, fetch)
        if (missing.isEmpty()) {
            return ResolveResult(cached.mapValues { it.value.profile }, false)
        }
        val fetched = try {
            fetch(missing)
        } catch (e: Exception) {
            null
        }
        if (fetched == null) {
            return ResolveResult(cached.mapValues { it.value.profile }, cached.isEmpty())
        }
        if (fetched.isNotEmpty() && uidAtStart == boundUid) putAll(fetched, nowMs)
        return ResolveResult(cached.mapValues { it.value.profile } + fetched, false)
    }

    /** Stores [rows] (memory + disk), evicting the oldest when over the cap. */
    suspend fun putAll(rows: Map<String, Profile>, nowMs: Long = System.currentTimeMillis()) {
        if (rows.isEmpty()) return
        mutex.withLock {
            val cleaned = rows.mapValues { (_, profile) -> stripKeyMaterial(profile) }
            val next = _entries.value + cleaned.mapValues { (_, profile) ->
                CachedEntry(profile, nowMs)
            }
            val over = ProfileCacheLogic.evictOldest(
                next.mapValues { it.value.fetchedMs }
            )
            _entries.value = if (over.isEmpty()) next else next - over
            _version.value++
            persistLocked()
        }
    }

    /** Stores one row (memory + disk). */
    suspend fun put(profile: Profile, nowMs: Long = System.currentTimeMillis()) {
        putAll(mapOf(profile.id to profile), nowMs)
    }

    /** Drops one row (memory + disk). Used when my own row is known to have changed. */
    suspend fun invalidate(id: String) {
        mutex.withLock {
            if (id !in _entries.value) return@withLock
            _entries.value = _entries.value - id
            _version.value++
            persistLocked()
        }
    }

    /**
     * Fire-and-forget [invalidate]: an own-profile edit (§120)
     * must never fail — or even wait — because the cache write
     * did. The invalidation runs on the cache's own scope.
     */
    fun invalidateAsync(id: String) {
        ioScope.launch {
            try {
                invalidate(id)
            } catch (e: Exception) {
                // Best-effort only: the next read re-fetches.
            }
        }
    }

    /** Drops every row from memory (the disk file is removed by account deletion). */
    suspend fun invalidateAll() {
        mutex.withLock {
            _entries.value = emptyMap()
            _version.value++
        }
    }

    /**
     * Refreshes [ids] without blocking the caller: one in-flight
     * fetch per id at most, failures silent, landed rows published
     * through [updates] so live screens can pick them up.
     */
    fun launchBackgroundRefresh(
        ids: List<String>,
        fetch: suspend (List<String>) -> Map<String, Profile>?
    ) {
        val wanted = ids.filter { it.isNotBlank() }.distinct()
        if (wanted.isEmpty()) return
        val uidAtStart = boundUid
        val generation = bindGeneration.get()
        ioScope.launch {
            val toFetch = mutex.withLock {
                val fresh = wanted.filter { it !in refreshing }
                refreshing += fresh
                fresh
            }
            if (toFetch.isEmpty()) return@launch
            val fetched = try {
                fetch(toFetch)
            } catch (e: Exception) {
                null
            } ?: emptyMap()
            // Publish under the lock, emit after it: an emit can
            // suspend when the buffer is full, and the lock must
            // never be held across a suspension point.
            val landed = mutex.withLock {
                refreshing -= toFetch.toSet()
                if (generation != bindGeneration.get() || uidAtStart != boundUid) return@withLock emptySet()
                if (fetched.isEmpty()) return@withLock emptySet()
                val nowMs = System.currentTimeMillis()
                val cleaned = fetched.mapValues { (_, profile) -> stripKeyMaterial(profile) }
                val next = _entries.value + cleaned.mapValues { (_, profile) ->
                    CachedEntry(profile, nowMs)
                }
                val over = ProfileCacheLogic.evictOldest(
                    next.mapValues { it.value.fetchedMs }
                )
                _entries.value = if (over.isEmpty()) next else next - over
                _version.value++
                persistLocked()
                fetched.keys
            }
            if (landed.isNotEmpty()) _updates.emit(landed)
        }
    }

    /**
     * The bound account's own row never carries its key backup in
     * this cache: the backup is key material, and every flow that
     * needs it (login, recovery, key rotation) reads it live.
     * Other people's rows never have one — the column is
     * owner-only server-side — so this is a no-op for them.
     */
    private fun stripKeyMaterial(profile: Profile): Profile =
        if (profile.id == boundUid && profile.keyBackup != null) {
            profile.copy(keyBackup = null)
        } else {
            profile
        }

    private fun readFromDisk(file: File): Map<String, CachedEntry> {
        if (!file.exists()) return emptyMap()
        return try {
            json.decodeFromString<ProfileCacheDisk>(file.readText()).entries
        } catch (e: Exception) {
            // Audit D15 shape, same as RemarksStore: keep the
            // undecodable file as evidence instead of silently
            // starting empty.
            if (AtomicFiles.preserveCorrupt(file)) {
                StoreRecovery.record(appContext, StoreRecovery.PROFILES)
            }
            emptyMap()
        }
    }

    private fun persistLocked() {
        val target = activeFile ?: return
        try {
            AtomicFiles.writeTextAtomic(
                target,
                json.encodeToString(
                    ProfileCacheDisk.serializer(), ProfileCacheDisk(_entries.value)
                )
            )
        } catch (e: Exception) {
            // A lost profile-cache write is not data loss: the
            // next page open re-fetches from the server.
        }
    }

    @Serializable
    data class CachedEntry(val profile: Profile, val fetchedMs: Long)

    @Serializable
    private data class ProfileCacheDisk(
        val entries: Map<String, CachedEntry> = emptyMap()
    )
}
