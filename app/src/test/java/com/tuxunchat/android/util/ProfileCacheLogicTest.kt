package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §120: the friend-profile cache rules. A row younger than
 * FRESH_MS needs no network; at exactly FRESH_MS it is stale and
 * the next open refreshes it. The cap drops the oldest-fetched
 * rows first, and every account gets its own disk file.
 */
class ProfileCacheLogicTest {

    @Test
    fun freshWithinWindow() {
        val now = 1_000_000L
        assertTrue(ProfileCacheLogic.isFresh(now, now))
        assertTrue(
            ProfileCacheLogic.isFresh(now - ProfileCacheLogic.FRESH_MS + 1, now)
        )
    }

    @Test
    fun staleAtBoundary() {
        val now = 1_000_000L
        assertFalse(
            ProfileCacheLogic.isFresh(now - ProfileCacheLogic.FRESH_MS, now)
        )
        assertFalse(
            ProfileCacheLogic.isFresh(now - ProfileCacheLogic.FRESH_MS - 1, now)
        )
    }

    @Test
    fun futureTimestampCountsAsFresh() {
        val now = 1_000_000L
        assertTrue(ProfileCacheLogic.isFresh(now + 60_000L, now))
    }

    @Test
    fun evictUnderCap_dropsNothing() {
        val fetched = mapOf("a" to 100L, "b" to 200L)
        assertTrue(ProfileCacheLogic.evictOldest(fetched, cap = 500).isEmpty())
    }

    @Test
    fun evictOverCap_dropsOldestFirst() {
        val fetched = mapOf("old" to 100L, "mid" to 200L, "new" to 300L)
        assertEquals(setOf("old"), ProfileCacheLogic.evictOldest(fetched, cap = 2))
        assertEquals(
            setOf("old", "mid"),
            ProfileCacheLogic.evictOldest(fetched, cap = 1)
        )
    }

    @Test
    fun evictEmpty_dropsNothing() {
        assertTrue(ProfileCacheLogic.evictOldest(emptyMap(), cap = 2).isEmpty())
    }

    @Test
    fun fileNameDiffersPerAccount() {
        assertFalse(
            ProfileCacheLogic.fileNameFor("uid-a") ==
                ProfileCacheLogic.fileNameFor("uid-b")
        )
    }

    @Test
    fun fileNameShape() {
        val name = ProfileCacheLogic.fileNameFor("some-uid")
        assertTrue(name.startsWith("profiles_"))
        assertTrue(name.endsWith(".json"))
        assertTrue(name.contains("some-uid"))
    }
}
