package com.tuxunchat.android.util

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/** Crash record formatting (design card §19.1): the record must carry enough to aim a fix. */
class CrashGuardTest {

    @Test
    fun record_carriesHeaderExceptionAndFrames() {
        val error = IllegalStateException("boom happened")
        val text = CrashGuard.formatRecord(
            error = error,
            versionName = "2.0.1",
            threadName = "main",
            epochMs = 1_700_000_000_000L
        )
        assertTrue(text.contains("app: 2.0.1"))
        assertTrue(text.contains("thread: main"))
        assertTrue(text.contains("java.lang.IllegalStateException: boom happened"))
        assertTrue(text.contains("  at "))
        assertTrue(text.contains("CrashGuardTest"))
    }

    @Test
    fun record_includesCauseChain() {
        val inner = IllegalArgumentException("bad row")
        val outer = RuntimeException("insert failed", inner)
        val text = CrashGuard.formatRecord(outer, "2.0.1", "main", 0L)
        assertTrue(text.contains("java.lang.RuntimeException: insert failed"))
        assertTrue(text.contains("Caused by: java.lang.IllegalArgumentException: bad row"))
    }

    @Test
    fun record_capsVeryDeepStacks() {
        fun recurse(depth: Int): Unit =
            if (depth <= 0) throw RuntimeException("deep") else recurse(depth - 1)
        val error = try {
            recurse(200)
            throw AssertionError("unreachable")
        } catch (e: RuntimeException) {
            e
        }
        val text = CrashGuard.formatRecord(error, "2.0.1", "main", 0L)
        assertTrue(text.contains("more frames"))
        // Header (3) + exception line (1) + 60 frames + the "more" line.
        assertTrue(text.lines().size <= 66)
        assertFalse(text.lines().size > 200)
    }

    @Test
    fun record_handlesMissingMessage() {
        val text = CrashGuard.formatRecord(NullPointerException(), "2.0.1", "bg", 0L)
        assertTrue(text.contains("java.lang.NullPointerException"))
        assertTrue(text.contains("thread: bg"))
    }

    // §27.2 notice-once: a record is announced exactly once, however
    // often the app restarts, switches account or signs in again.

    @Test
    fun fingerprint_comesFromTheTimeLine() {
        val record = CrashGuard.formatRecord(
            IllegalStateException("boom"), "2.1.2", "main", 1_700_000_000_000L
        )
        val fingerprint = CrashGuard.fingerprintOf(record)
        assertTrue(fingerprint.startsWith("2023-"))
        assertTrue(fingerprint.contains("T"))
        // A different crash (different time) fingerprints differently.
        val other = CrashGuard.formatRecord(
            IllegalStateException("boom"), "2.1.2", "main", 1_700_000_060_000L
        )
        assertFalse(fingerprint == CrashGuard.fingerprintOf(other))
    }

    @Test
    fun notice_showsForAFreshRecord() {
        val record = CrashGuard.formatRecord(
            IllegalStateException("boom"), "2.1.2", "main", 1_700_000_000_000L
        )
        assertTrue(CrashGuard.shouldShowNotice(record, null))
        assertTrue(CrashGuard.shouldShowNotice(record, "some-older-fingerprint"))
    }

    @Test
    fun notice_neverShowsWithoutARecord() {
        assertFalse(CrashGuard.shouldShowNotice(null, null))
        assertFalse(CrashGuard.shouldShowNotice("", null))
        assertFalse(CrashGuard.shouldShowNotice("   ", null))
    }

    @Test
    fun notice_doesNotRepeatForTheSameRecord() {
        val record = CrashGuard.formatRecord(
            IllegalStateException("boom"), "2.1.2", "main", 1_700_000_000_000L
        )
        val shown = CrashGuard.fingerprintOf(record)
        // Restart, account switch and re-login all re-read the same
        // record with the same shown fingerprint: no second popup.
        assertFalse(CrashGuard.shouldShowNotice(record, shown))
        assertFalse(CrashGuard.shouldShowNotice(record, shown))
    }

    @Test
    fun notice_showsAgainForANewerCrash() {
        val first = CrashGuard.formatRecord(
            IllegalStateException("one"), "2.1.2", "main", 1_700_000_000_000L
        )
        val second = CrashGuard.formatRecord(
            IllegalStateException("two"), "2.1.2", "main", 1_700_000_060_000L
        )
        assertTrue(
            CrashGuard.shouldShowNotice(second, CrashGuard.fingerprintOf(first))
        )
    }
}
