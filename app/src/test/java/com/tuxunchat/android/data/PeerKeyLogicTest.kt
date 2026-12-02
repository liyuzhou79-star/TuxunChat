package com.tuxunchat.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §74.13: the peer-key freshness/rotation rules, exercised as
 * the owner's acceptance scenario — the peer rotates their
 * key; with NO manual action on this side (no account switch,
 * no reinstall) the chain must notice, adopt, and mark the
 * rotation, so new messages flow in both directions again.
 */
class PeerKeyLogicTest {

    private val keyA = ByteArray(32) { 1 }
    private val keyB = ByteArray(32) { 2 }
    private val t0 = 1_700_000_000_000L

    @Test
    fun firstFill_revalidates_andIsNotARotation() {
        // Nothing cached: the caller must fetch.
        assertTrue(
            PeerKeyLogic.shouldRevalidate(
                hasCached = false, fetchedAtMs = 0L, nowMs = t0,
                forceRefresh = false
            )
        )
        // A first fill replaces nothing: not a rotation, no
        // system line.
        assertFalse(PeerKeyLogic.isRotation(null, keyA))
    }

    @Test
    fun insideTheWindow_theCacheAnswers() {
        assertFalse(
            PeerKeyLogic.shouldRevalidate(
                hasCached = true, fetchedAtMs = t0,
                nowMs = t0 + PeerKeyLogic.FRESH_MS - 1,
                forceRefresh = false
            )
        )
    }

    @Test
    fun pastTheWindow_theCallerRevalidates() {
        // The scenario's hinge: the peer rotated at some point
        // after t0; once the window lapses, the next send/read
        // must go back to the server instead of sealing to the
        // stale cached key forever.
        assertTrue(
            PeerKeyLogic.shouldRevalidate(
                hasCached = true, fetchedAtMs = t0,
                nowMs = t0 + PeerKeyLogic.FRESH_MS,
                forceRefresh = false
            )
        )
    }

    @Test
    fun decryptFailure_forcesRevalidationInsideTheWindow() {
        assertTrue(
            PeerKeyLogic.shouldRevalidate(
                hasCached = true, fetchedAtMs = t0, nowMs = t0 + 1,
                forceRefresh = true
            )
        )
    }

    @Test
    fun missingStamp_revalidates() {
        // A cache entry without a fetch stamp (defensive: any
        // path that filled the map before stamps existed) is
        // treated as stale, never as fresh.
        assertTrue(
            PeerKeyLogic.shouldRevalidate(
                hasCached = true, fetchedAtMs = 0L, nowMs = t0,
                forceRefresh = false
            )
        )
    }

    @Test
    fun changedKey_isARotation_sameKey_isNot() {
        // The server now advertises keyB where the cache holds
        // keyA: adopt + stamp the rotation line.
        assertTrue(PeerKeyLogic.isRotation(keyA, keyB))
        // A revalidation that finds the same key changes
        // nothing and draws no line.
        assertFalse(PeerKeyLogic.isRotation(keyA, keyA.copyOf()))
    }
}
