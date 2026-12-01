package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hard video limits of design card §13.1. */
class VideoLimitsTest {

    @Test
    fun withinLimits_passes() {
        assertNull(VideoLimits.violation(30_000L, 10L * 1024 * 1024))
        assertNull(VideoLimits.violation(60_000L, VideoLimits.MAX_BYTES))
        assertNull(VideoLimits.violation(1L, 1L))
    }

    @Test
    fun overDuration_isRejectedWithDurationReason() {
        val reason = VideoLimits.violation(60_001L, 1024L)
        assertTrue(reason != null && reason.contains("太长"))
        assertTrue(VideoLimits.violation(120_000L, 1024L) != null)
    }

    @Test
    fun overSize_isRejectedWithSizeReason() {
        val reason = VideoLimits.violation(10_000L, VideoLimits.MAX_BYTES + 1)
        assertTrue(reason != null && reason.contains("太大"))
    }

    @Test
    fun unknownDuration_stillChecksSize() {
        assertNull(VideoLimits.violation(null, 1024L))
        assertTrue(VideoLimits.violation(null, VideoLimits.MAX_BYTES + 1) != null)
    }

    @Test
    fun durationSec_neverBelowOne() {
        assertEquals(1, VideoLimits.durationSec(0L))
        assertEquals(1, VideoLimits.durationSec(999L))
        assertEquals(12, VideoLimits.durationSec(12_345L))
        assertEquals(60, VideoLimits.durationSec(60_000L))
    }

    @Test
    fun durationLabel_formatsMinutesAndSeconds() {
        assertEquals("0:05", VideoLimits.durationLabel(5))
        assertEquals("0:12", VideoLimits.durationLabel(12))
        assertEquals("1:00", VideoLimits.durationLabel(60))
        assertEquals("1:30", VideoLimits.durationLabel(90))
    }
}
