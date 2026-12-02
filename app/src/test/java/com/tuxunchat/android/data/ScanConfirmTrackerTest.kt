package com.tuxunchat.android.data

import com.tuxunchat.android.data.qr.ScanConfirmTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * §82.2: cross-frame confirmation — the same text must be
 * decoded twice within the frame gap before any surface may
 * act on it; flukes, stale repeats and content changes all
 * behave as pinned here.
 */
class ScanConfirmTrackerTest {

    @Test
    fun singleSightingIsNotBelieved() {
        val tracker = ScanConfirmTracker()
        assertNull(tracker.feed("CODE-A"))
    }

    @Test
    fun secondSightingOnNextFrameConfirms() {
        val tracker = ScanConfirmTracker()
        assertNull(tracker.feed("CODE-A"))
        assertEquals("CODE-A", tracker.feed("CODE-A"))
    }

    @Test
    fun missesWithinGapStillConfirm() {
        val tracker = ScanConfirmTracker()
        assertNull(tracker.feed("CODE-A"))
        repeat(5) { assertNull(tracker.feed(null)) }
        assertEquals("CODE-A", tracker.feed("CODE-A"))
    }

    @Test
    fun sightingBeyondGapRestartsTheCount() {
        val tracker = ScanConfirmTracker()
        assertNull(tracker.feed("CODE-A"))
        // 10 misses put the next sighting 11 frames after the
        // first — outside MAX_GAP_FRAMES, so it restarts.
        repeat(10) { assertNull(tracker.feed(null)) }
        assertNull(tracker.feed("CODE-A"))
        assertEquals("CODE-A", tracker.feed("CODE-A"))
    }

    @Test
    fun differentTextReplacesTheCandidate() {
        val tracker = ScanConfirmTracker()
        assertNull(tracker.feed("CODE-A"))
        assertNull(tracker.feed("CODE-B"))
        assertEquals("CODE-B", tracker.feed("CODE-B"))
    }

    @Test
    fun confirmedTextKeepsPassingWhileOnCadence() {
        val tracker = ScanConfirmTracker()
        assertNull(tracker.feed("CODE-A"))
        assertEquals("CODE-A", tracker.feed("CODE-A"))
        assertEquals("CODE-A", tracker.feed("CODE-A"))
    }

    @Test
    fun confirmedTextGoesStaleAfterTheGap() {
        val tracker = ScanConfirmTracker()
        assertNull(tracker.feed("CODE-A"))
        assertEquals("CODE-A", tracker.feed("CODE-A"))
        repeat(11) { assertNull(tracker.feed(null)) }
        // Long gone: the next sighting is a fresh candidate.
        assertNull(tracker.feed("CODE-A"))
        assertEquals("CODE-A", tracker.feed("CODE-A"))
    }
}
