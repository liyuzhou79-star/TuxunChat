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
}
