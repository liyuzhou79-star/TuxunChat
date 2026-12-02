package com.tuxunchat.android.data

import com.tuxunchat.android.data.qr.NativeReadGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §82.2: the native reader's fault rules — construction
 * failure latches at once, a single bad read voids only that
 * read, and latching is reserved for an engine that never
 * once read successfully.
 */
class NativeReadGuardTest {

    @Test
    fun constructionFailureLatchesImmediately() {
        val guard = NativeReadGuard()
        guard.onConstructionFailure()
        assertTrue(guard.latched)
    }

    @Test
    fun failuresBelowThresholdDoNotLatch() {
        val guard = NativeReadGuard()
        repeat(NativeReadGuard.LATCH_AFTER_CONSECUTIVE_FAILURES - 1) {
            guard.onReadFailure()
        }
        assertFalse(guard.latched)
        assertEquals(4, guard.consecutiveReadFailures)
        assertEquals(4, guard.readFailures)
    }

    @Test
    fun neverSucceededLatchesAtThreshold() {
        val guard = NativeReadGuard()
        repeat(NativeReadGuard.LATCH_AFTER_CONSECUTIVE_FAILURES) {
            guard.onReadFailure()
        }
        assertTrue(guard.latched)
    }

    @Test
    fun successResetsTheStreak() {
        val guard = NativeReadGuard()
        repeat(4) { guard.onReadFailure() }
        guard.onReadSuccess()
        assertEquals(0, guard.consecutiveReadFailures)
        // The streak restarts from zero after the success…
        repeat(4) { guard.onReadFailure() }
        assertEquals(4, guard.consecutiveReadFailures)
        // …and because the engine HAS succeeded before, even
        // passing the old threshold cannot latch it now (the
        // full rule lives in onceSucceededNeverLatches).
        guard.onReadFailure()
        assertFalse(guard.latched)
    }

    @Test
    fun onceSucceededNeverLatches() {
        val guard = NativeReadGuard()
        guard.onReadSuccess()
        repeat(25) { guard.onReadFailure() }
        assertFalse(guard.latched)
        assertEquals(25, guard.readFailures)
        assertEquals(25, guard.consecutiveReadFailures)
    }
}
