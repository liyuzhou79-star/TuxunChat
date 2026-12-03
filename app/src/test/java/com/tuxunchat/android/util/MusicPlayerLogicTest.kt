package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Homepage music focus + breakpoint logic (§127.9 ①): pure decisions, no player needed. */
class MusicPlayerLogicTest {

    @Test
    fun focusResume_briefTransientResumes() {
        assertTrue(
            MusicFocusLogic.shouldResumeOnGain(
                MusicFocusLogic.Loss.TRANSIENT, 5_000L
            )
        )
        assertTrue(
            MusicFocusLogic.shouldResumeOnGain(
                MusicFocusLogic.Loss.TRANSIENT,
                MusicFocusLogic.TRANSIENT_RESUME_WINDOW_MS - 1
            )
        )
    }

    @Test
    fun focusResume_longTransientIsACall() {
        // A transient loss at or past the window is a phone call:
        // the music stays paused, §87.5.
        assertFalse(
            MusicFocusLogic.shouldResumeOnGain(
                MusicFocusLogic.Loss.TRANSIENT,
                MusicFocusLogic.TRANSIENT_RESUME_WINDOW_MS
            )
        )
        assertFalse(
            MusicFocusLogic.shouldResumeOnGain(
                MusicFocusLogic.Loss.TRANSIENT, 120_000L
            )
        )
    }

    @Test
    fun focusResume_permanentLossNeverResumes() {
        assertFalse(
            MusicFocusLogic.shouldResumeOnGain(
                MusicFocusLogic.Loss.PERMANENT, 0L
            )
        )
        assertFalse(
            MusicFocusLogic.shouldResumeOnGain(
                MusicFocusLogic.Loss.PERMANENT, 1_000L
            )
        )
    }

    @Test
    fun focusResume_duckVolumeIsAQuarter() {
        assertEquals(0.25f, MusicFocusLogic.DUCK_VOLUME)
    }

    @Test
    fun resumePosition_memoryWinsOverDisk() {
        assertEquals(
            42_000L,
            MusicResumeLogic.resumePositionMs(
                42_000L, "owner|path.mp3", 30_000L, "owner|path.mp3"
            )
        )
    }

    @Test
    fun resumePosition_fallsBackToDiskForSameSong() {
        // The process died: no memory position, but the disk has
        // this song's breakpoint — resume there, not from zero.
        assertEquals(
            30_000L,
            MusicResumeLogic.resumePositionMs(
                0L, "owner|path.mp3", 30_000L, "owner|path.mp3"
            )
        )
    }

    @Test
    fun resumePosition_otherSongStartsFromZero() {
        assertEquals(
            0L,
            MusicResumeLogic.resumePositionMs(
                0L, "owner|old.mp3", 30_000L, "owner|new.mp3"
            )
        )
        assertEquals(
            0L,
            MusicResumeLogic.resumePositionMs(0L, null, 30_000L, "owner|new.mp3")
        )
        assertEquals(
            0L,
            MusicResumeLogic.resumePositionMs(
                0L, "owner|path.mp3", 0L, "owner|path.mp3"
            )
        )
    }
}
