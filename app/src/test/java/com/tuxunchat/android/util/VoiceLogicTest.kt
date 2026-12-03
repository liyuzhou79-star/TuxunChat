package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voice state machine, duration rules and pseudo-waveform (design card §11). */
class VoiceLogicTest {

    // ---- release outcomes ----

    @Test
    fun release_normalPress_sends() {
        assertEquals(
            VoiceLogic.ReleaseAction.SEND,
            VoiceLogic.onRelease(elapsedMs = 3_200, cancelArmed = false)
        )
    }

    @Test
    fun release_armedCancel_cancels_evenWhenLongEnough() {
        assertEquals(
            VoiceLogic.ReleaseAction.CANCEL,
            VoiceLogic.onRelease(elapsedMs = 12_000, cancelArmed = true)
        )
    }

    @Test
    fun release_underOneSecond_isTooShort() {
        assertEquals(
            VoiceLogic.ReleaseAction.TOO_SHORT,
            VoiceLogic.onRelease(elapsedMs = 999, cancelArmed = false)
        )
        assertEquals(
            VoiceLogic.ReleaseAction.SEND,
            VoiceLogic.onRelease(elapsedMs = 1_000, cancelArmed = false)
        )
    }

    @Test
    fun release_armedCancel_beatsTooShort() {
        assertEquals(
            VoiceLogic.ReleaseAction.CANCEL,
            VoiceLogic.onRelease(elapsedMs = 300, cancelArmed = true)
        )
    }

    // ---- cancel arming & auto stop ----

    @Test
    fun cancelArms_atEightyDp() {
        assertFalse(VoiceLogic.cancelArmed(79.9f))
        assertTrue(VoiceLogic.cancelArmed(80f))
        assertTrue(VoiceLogic.cancelArmed(140f))
        assertFalse(VoiceLogic.cancelArmed(-30f))
    }

    @Test
    fun autoStop_atSixtySeconds() {
        assertFalse(VoiceLogic.shouldAutoStop(59_999))
        assertTrue(VoiceLogic.shouldAutoStop(60_000))
        assertTrue(VoiceLogic.shouldAutoStop(61_000))
    }

    // ---- duration & labels ----

    @Test
    fun durationSec_clampsToOneToSixty() {
        assertEquals(1, VoiceLogic.durationSecFor(0))
        assertEquals(1, VoiceLogic.durationSecFor(1_400))
        assertEquals(7, VoiceLogic.durationSecFor(7_900))
        assertEquals(60, VoiceLogic.durationSecFor(60_000))
        assertEquals(60, VoiceLogic.durationSecFor(95_000))
    }

    @Test
    fun clockLabel_formatsMinutesAndSeconds() {
        assertEquals("0:00", VoiceLogic.clockLabel(0))
        assertEquals("0:07", VoiceLogic.clockLabel(7_000))
        assertEquals("0:59", VoiceLogic.clockLabel(59_500))
        assertEquals("1:00", VoiceLogic.clockLabel(60_000))
    }

    // ---- bubble geometry & waveform ----

    @Test
    fun bubbleWidth_growsWithDuration_andCaps() {
        // §107: 122 + 6dp/s, capped at 240dp (~20s).
        assertEquals(128, VoiceLogic.bubbleWidthDp(1))
        assertEquals(158, VoiceLogic.bubbleWidthDp(6))
        assertEquals(194, VoiceLogic.bubbleWidthDp(12))
        assertEquals(240, VoiceLogic.bubbleWidthDp(30))
        assertEquals(240, VoiceLogic.bubbleWidthDp(60))
    }

    // ---- §107: recording zones (two only — cancel / send) ----

    @Test
    fun armedZone_boundaries() {
        // Up past the cancel line cancels, however far sideways.
        assertEquals(VoiceLogic.Zone.CANCEL, VoiceLogic.armedZone(80f))
        assertEquals(VoiceLogic.Zone.CANCEL, VoiceLogic.armedZone(120f))
        // Short of the line, it stays send — including the old
        // slide-to-text direction, which no longer exists.
        assertEquals(VoiceLogic.Zone.SEND, VoiceLogic.armedZone(40f))
        assertEquals(VoiceLogic.Zone.SEND, VoiceLogic.armedZone(79f))
        assertEquals(VoiceLogic.Zone.SEND, VoiceLogic.armedZone(0f))
        assertEquals(VoiceLogic.Zone.SEND, VoiceLogic.armedZone(-30f))
    }

    @Test
    fun onRelease_zoneOrder() {
        // CANCEL beats everything, even a half-second blip.
        assertEquals(
            VoiceLogic.ReleaseAction.CANCEL,
            VoiceLogic.onRelease(500, VoiceLogic.Zone.CANCEL)
        )
        // A too-short clip is discarded.
        assertEquals(
            VoiceLogic.ReleaseAction.TOO_SHORT,
            VoiceLogic.onRelease(999, VoiceLogic.Zone.SEND)
        )
        // A long enough clip sends.
        assertEquals(
            VoiceLogic.ReleaseAction.SEND,
            VoiceLogic.onRelease(2_000, VoiceLogic.Zone.SEND)
        )
        // The legacy boolean form still delegates the same way.
        assertEquals(
            VoiceLogic.ReleaseAction.CANCEL,
            VoiceLogic.onRelease(2_000, true)
        )
        assertEquals(
            VoiceLogic.ReleaseAction.SEND,
            VoiceLogic.onRelease(2_000, false)
        )
    }

    @Test
    fun waveform_isDeterministic_andBounded() {
        val a = VoiceLogic.waveform("msg-42", 10)
        val b = VoiceLogic.waveform("msg-42", 10)
        assertEquals(a, b)
        assertEquals(VoiceLogic.barCount(10), a.size)
        assertTrue(a.all { it in 0.15f..1f })
        // A different clip draws different bars.
        val c = VoiceLogic.waveform("msg-43", 10)
        assertTrue(a != c)
    }

    @Test
    fun barCount_bounds() {
        assertEquals(10, VoiceLogic.barCount(1))
        assertEquals(20, VoiceLogic.barCount(10))
        assertEquals(36, VoiceLogic.barCount(60))
    }

    @Test
    fun playedBars_followsProgress() {
        val bars = List(20) { 0.5f }
        assertEquals(0, VoiceLogic.playedBars(bars, 0f))
        assertEquals(10, VoiceLogic.playedBars(bars, 0.5f))
        assertEquals(20, VoiceLogic.playedBars(bars, 1f))
        assertEquals(20, VoiceLogic.playedBars(bars, 1.4f))
        assertEquals(0, VoiceLogic.playedBars(emptyList(), 0.5f))
    }

    // ---- §137.2: a capped take survives a throwing stop() ----

    @Test
    fun keepTakeAfterStopFailure_onlyAtOrPastTheCap() {
        assertFalse(VoiceLogic.keepTakeAfterStopFailure(0))
        assertFalse(VoiceLogic.keepTakeAfterStopFailure(59_999))
        assertTrue(VoiceLogic.keepTakeAfterStopFailure(60_000))
        assertTrue(VoiceLogic.keepTakeAfterStopFailure(61_000))
    }

    // ---- §107: playback speed removed (v2.3.44) — the six
    // speed tests are deleted with the feature, not kept as
    // dead assertions. Voice plays at a fixed speed now.
}
