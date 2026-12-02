package com.tuxunchat.android.util

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure voice-message logic (design card §11): the press-and-hold
 * recording state machine, the 60-second cap, and the deterministic
 * pseudo-waveform the bubbles render.
 *
 * The waveform is a VISUAL placeholder only: it is derived from the
 * message id and duration so the same clip draws the same bars on
 * every device. It is not the recorded amplitude — real amplitudes
 * only drive the live recording panel and are never stored.
 */
object VoiceLogic {

    const val MAX_DURATION_SEC = 60
    const val MIN_DURATION_SEC = 1

    /** Playback speeds a voice bubble cycles through (§94.2): 1x / 1.5x / 2x. */
    val SPEED_STEPS = listOf(1f, 1.5f, 2f)

    /** Next speed in the cycle (1 -> 1.5 -> 2 -> 1); anything off-list falls back to 1x. */
    fun nextSpeed(current: Float): Float {
        val index = SPEED_STEPS.indexOf(current)
        return if (index < 0) SPEED_STEPS[0] else SPEED_STEPS[(index + 1) % SPEED_STEPS.size]
    }

    /** Speed pill label: "1×" / "1.5×" / "2×" (×, not x). */
    fun formatSpeed(speed: Float): String = when (speed) {
        1.5f -> "1.5×"
        2f -> "2×"
        else -> "1×"
    }

    /** Dragging the finger up past this many dp arms "release to cancel". */
    const val CANCEL_ARM_DP = 80f

    /** Sliding right past this many dp (with some lift) arms "turn into text" (§84.5). */
    const val TRANSCRIBE_ARM_DX_DP = 60f

    /** The lift that must accompany the right slide to arm "turn into text". */
    const val TRANSCRIBE_ARM_DY_DP = 40f

    // ---- recording gesture / state machine ----

    /** What letting go of the "hold to talk" bar should do. */
    enum class ReleaseAction { SEND, CANCEL, TOO_SHORT, TRANSCRIBE }

    /**
     * Which release zone the dragging finger is in (§84.5, the
     * recording overlay's three zones — cancel / send / turn into
     * text — follow the WeChat reference's分区）.
     */
    enum class Zone { SEND, CANCEL, TRANSCRIBE }

    /** True once the finger has dragged far enough up to arm cancel. */
    fun cancelArmed(dragUpDp: Float): Boolean = dragUpDp >= CANCEL_ARM_DP

    /**
     * The armed zone for a finger dragged [dxDp] right (negative =
     * left) and [dragUpDp] up from the press point. Straight up (or
     * up-left) past the cancel line is CANCEL; right-and-up is
     * TRANSCRIBE; anything else stays SEND. A far-right drag never
     * falls into CANCEL: the cancel branch requires the finger to
     * be left of the transcribe line.
     */
    fun armedZone(dxDp: Float, dragUpDp: Float): Zone = when {
        dragUpDp >= CANCEL_ARM_DP && dxDp < TRANSCRIBE_ARM_DX_DP -> Zone.CANCEL
        dxDp >= TRANSCRIBE_ARM_DX_DP && dragUpDp >= TRANSCRIBE_ARM_DY_DP ->
            Zone.TRANSCRIBE
        else -> Zone.SEND
    }

    /**
     * Decides the outcome of releasing the bar after [elapsedMs] of
     * recording. Under a second is too short to send; an armed cancel
     * always wins over sending.
     */
    fun onRelease(elapsedMs: Long, cancelArmed: Boolean): ReleaseAction =
        onRelease(elapsedMs, if (cancelArmed) Zone.CANCEL else Zone.SEND)

    /**
     * Zone form (§84.5): CANCEL beats everything; a too-short clip
     * is discarded next (a half-second blip must not be transcribed
     * either); then the armed TRANSCRIBE; otherwise SEND.
     */
    fun onRelease(elapsedMs: Long, zone: Zone): ReleaseAction {
        if (zone == Zone.CANCEL) return ReleaseAction.CANCEL
        if (elapsedMs < MIN_DURATION_SEC * 1000L) return ReleaseAction.TOO_SHORT
        if (zone == Zone.TRANSCRIBE) return ReleaseAction.TRANSCRIBE
        return ReleaseAction.SEND
    }

    /** True when the recording has hit the cap and must stop (and send) on its own. */
    fun shouldAutoStop(elapsedMs: Long): Boolean =
        elapsedMs >= MAX_DURATION_SEC * 1000L

    /** Whole seconds to store in the payload: clamped to 1..60. */
    fun durationSecFor(elapsedMs: Long): Int {
        val sec = (elapsedMs / 1000L).toInt()
        return sec.coerceIn(MIN_DURATION_SEC, MAX_DURATION_SEC)
    }

    /** Recording-panel clock: 0:07, 1:00. */
    fun clockLabel(elapsedMs: Long): String {
        val totalSec = (elapsedMs / 1000L).toInt().coerceAtLeast(0)
        val minPart = totalSec / 60
        val secPart = totalSec % 60
        return "$minPart:${secPart.toString().padStart(2, '0')}"
    }

    // ---- bubble geometry & waveform ----

    /** Bubble width grows with duration (design card §11.3): 90dp + 4dp/s, capped. */
    fun bubbleWidthDp(durationSec: Int): Int {
        val sec = durationSec.coerceIn(MIN_DURATION_SEC, MAX_DURATION_SEC)
        return min(90 + sec * 4, 210)
    }

    /** Number of waveform bars for a clip: roughly two per second, bounded. */
    fun barCount(durationSec: Int): Int {
        val sec = durationSec.coerceIn(MIN_DURATION_SEC, MAX_DURATION_SEC)
        return (sec * 2).coerceIn(10, 36)
    }

    /**
     * Deterministic pseudo-waveform: bar heights in 0.15..1.0 derived
     * from a hash of [seed] (the message id) and the bar index, so
     * sender and receiver draw identical bars for the same clip.
     */
    fun waveform(seed: String, durationSec: Int): List<Float> {
        val count = barCount(durationSec)
        val base = seed.hashCode()
        return List(count) { index ->
            var h = base * 31 + index * 2654435761.toInt()
            h = h xor (h shl 13)
            h = h xor (h ushr 17)
            h = h xor (h shl 5)
            val unit = (abs(h) % 1000) / 1000f
            max(0.15f, min(1f, 0.15f + unit * 0.85f))
        }
    }

    /** Bars up to [progress] (0..1) are "played"; the rest are not. */
    fun playedBars(bars: List<Float>, progress: Float): Int {
        if (bars.isEmpty()) return 0
        val p = progress.coerceIn(0f, 1f)
        return (bars.size * p).toInt().coerceIn(0, bars.size)
    }
}
