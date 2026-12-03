package com.tuxunchat.android.util

/**
 * Friend-profile cache rules (§120): how long a cached profile row
 * counts as fresh, how many rows the cache keeps, and what the
 * per-account disk file is called. Pure JVM, unit-tested.
 *
 * The cache is stale-while-revalidate: a row past [FRESH_MS] is
 * still shown (never a blank name or a spinner for a friend the
 * phone already knows) while a background refresh fetches the new
 * one. Ten minutes is the standing call — nicknames and avatars
 * change rarely, and a changed row catches up within ten minutes
 * plus one page open.
 */
object ProfileCacheLogic {

    /** A cached row younger than this needs no network at all. */
    const val FRESH_MS = 10L * 60L * 1000L

    /** Hard cap on cached rows; the oldest-fetched go first. */
    const val MAX_ENTRIES = 500

    /** True when a row fetched at [fetchedMs] is still fresh at [nowMs]. */
    fun isFresh(fetchedMs: Long, nowMs: Long): Boolean =
        nowMs - fetchedMs < FRESH_MS

    /**
     * The ids to drop when [fetchedById] holds more than [cap]
     * rows: the oldest-fetched first, just enough to get back to
     * the cap. An empty set when nothing needs dropping.
     */
    fun evictOldest(fetchedById: Map<String, Long>, cap: Int = MAX_ENTRIES): Set<String> {
        val over = fetchedById.size - cap
        if (over <= 0) return emptySet()
        return fetchedById.entries
            .sortedBy { it.value }
            .take(over)
            .map { it.key }
            .toSet()
    }

    /** The per-account disk file for [uid]'s cached profiles. */
    fun fileNameFor(uid: String): String = "profiles_$uid.json"
}
