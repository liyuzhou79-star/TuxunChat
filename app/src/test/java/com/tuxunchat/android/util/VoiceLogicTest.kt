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
        assertEquals(94, VoiceLogic.bubbleWidthDp(1))
        assertEquals(130, VoiceLogic.bubbleWidthDp(10))
        assertEquals(210, VoiceLogic.bubbleWidthDp(30))
        assertEquals(210, VoiceLogic.bubbleWidthDp(60))
    }

    // ---- §84.5 recording zones ----

    @Test
    fun armedZone_boundaries() {
        // Straight up past the cancel line cancels; up-left too.
        assertEquals(VoiceLogic.Zone.CANCEL, VoiceLogic.armedZone(0f, 80f))
        assertEquals(VoiceLogic.Zone.CANCEL, VoiceLogic.armedZone(59f, 120f))
        // Right-and-up past both lines turns into text — even
        // when the finger is also high enough to cancel, the
        // right slide wins (cancel needs the finger left of it).
        assertEquals(VoiceLogic.Zone.TRANSCRIBE, VoiceLogic.armedZone(60f, 40f))
        assertEquals(VoiceLogic.Zone.TRANSCRIBE, VoiceLogic.armedZone(120f, 90f))
        // Short of either line, it stays send.
        assertEquals(VoiceLogic.Zone.SEND, VoiceLogic.armedZone(60f, 39f))
        assertEquals(VoiceLogic.Zone.SEND, VoiceLogic.armedZone(0f, 79f))
        assertEquals(VoiceLogic.Zone.SEND, VoiceLogic.armedZone(-30f, 0f))
    }

    @Test
    fun onRelease_zoneOrder() {
        // CANCEL beats everything, even a half-second blip.
        assertEquals(
            VoiceLogic.ReleaseAction.CANCEL,
            VoiceLogic.onRelease(500, VoiceLogic.Zone.CANCEL)
        )
        // A too-short clip is discarded, never transcribed.
        assertEquals(
            VoiceLogic.ReleaseAction.TOO_SHORT,
            VoiceLogic.onRelease(500, VoiceLogic.Zone.TRANSCRIBE)
        )
        assertEquals(
            VoiceLogic.ReleaseAction.TOO_SHORT,
            VoiceLogic.onRelease(999, VoiceLogic.Zone.SEND)
        )
        // A long enough clip in the right zone transcribes.
        assertEquals(
            VoiceLogic.ReleaseAction.TRANSCRIBE,
            VoiceLogic.onRelease(2_000, VoiceLogic.Zone.TRANSCRIBE)
        )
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

    // ---- §94.2: playback speeds ----

    @Test
    fun speedSteps_areOneOneHalfTwo() {
        assertEquals(listOf(1f, 1.5f, 2f), VoiceLogic.SPEED_STEPS)
    }

    @Test
    fun nextSpeed_cyclesThroughAllThree() {
        assertEquals(1.5f, VoiceLogic.nextSpeed(1f))
        assertEquals(2f, VoiceLogic.nextSpeed(1.5f))
        assertEquals(1f, VoiceLogic.nextSpeed(2f))
    }

    @Test
    fun nextSpeed_offListFallsBackToOne() {
        assertEquals(1f, VoiceLogic.nextSpeed(1.25f))
        assertEquals(1f, VoiceLogic.nextSpeed(0f))
        assertEquals(1f, VoiceLogic.nextSpeed(-2f))
        assertEquals(1f, VoiceLogic.nextSpeed(Float.NaN))
    }

    @Test
    fun formatSpeed_usesMultiplicationSign() {
        assertEquals("1×", VoiceLogic.formatSpeed(1f))
        assertEquals("1.5×", VoiceLogic.formatSpeed(1.5f))
        assertEquals("2×", VoiceLogic.formatSpeed(2f))
    }

    @Test
    fun formatSpeed_offListFallsBackToOne() {
        assertEquals("1×", VoiceLogic.formatSpeed(1.25f))
        assertEquals("1×", VoiceLogic.formatSpeed(0f))
    }

    @Test
    fun nextSpeed_threeCyclesReturnToStart() {
        var speed = 1f
        repeat(3) { speed = VoiceLogic.nextSpeed(speed) }
        assertEquals(1f, speed)
    }
}
