package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §173.3/§173.4: diagnostic log sink + already-rang set. */
class AppLogTest {

    @Test
    fun appLog_recordsTagAndClass_truncatesAndBounds() {
        AppLog.clear()
        AppLog.record("tcpay", IllegalStateException("boom\nsecond line"))
        val snap = AppLog.snapshot()
        assertEquals(1, snap.size)
        assertTrue(snap[0].startsWith("tcpay IllegalStateException: boom second line"))
        repeat(250) { AppLog.record("x", RuntimeException("e$it")) }
        assertEquals(200, AppLog.snapshot().size)
        AppLog.clear()
    }

    @Test
    fun appLog_ignoresCancellation() {
        AppLog.clear()
        AppLog.record("x", kotlinx.coroutines.CancellationException("stop"))
        assertTrue(AppLog.snapshot().isEmpty())
    }

    @Test
    fun alertedIds_firstTimeOnly_andEvictsOldest() {
        val ids = AlertedIds(capacity = 3)
        assertTrue(ids.firstTime("a"))
        assertFalse(ids.firstTime("a"))
        assertTrue(ids.firstTime("b"))
        assertTrue(ids.firstTime("c"))
        assertTrue(ids.firstTime("d"))
        // "a" was evicted, so it counts as new again.
        assertTrue(ids.firstTime("a"))
        assertFalse(ids.firstTime("d"))
    }
}
