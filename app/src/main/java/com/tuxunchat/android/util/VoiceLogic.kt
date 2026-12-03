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

    /** §107: speed removed by station order (v2.3.44) — voice
     * plays at a fixed speed; the 1x / 1.5x / 2x ladder, its
     * per-conversation memory and its bubble pill are gone. */

    /** Dragging the finger up past this many dp arms "release to cancel". */
    const val CANCEL_ARM_DP = 80f

    // ---- recording gesture / state machine ----

    /** What letting go of the "hold to talk" bar should do. */
    enum class ReleaseAction { SEND, CANCEL, TOO_SHORT }

    /**
     * Which release zone the dragging finger is in (§107: two
     * zones only — up is cancel, anything else is send. The
     * slide-to-text zone is gone with transcription).
     */
    enum class Zone { SEND, CANCEL }

    /** True once the finger has dragged far enough up to arm cancel. */
    fun cancelArmed(dragUpDp: Float): Boolean = dragUpDp >= CANCEL_ARM_DP

    /**
     * The armed zone for a finger dragged [dragUpDp] up from the
     * press point. Straight up (or up-left) past the cancel line
     * is CANCEL; anything else stays SEND.
     */
    fun armedZone(dragUpDp: Float): Zone =
        if (dragUpDp >= CANCEL_ARM_DP) Zone.CANCEL else Zone.SEND

    /**
     * Decides the outcome of releasing the bar after [elapsedMs] of
     * recording. Under a second is too short to send; an armed cancel
     * always wins over sending.
     */
    fun onRelease(elapsedMs: Long, cancelArmed: Boolean): ReleaseAction =
        onRelease(elapsedMs, if (cancelArmed) Zone.CANCEL else Zone.SEND)

    /**
     * Zone form (§107: two zones only): CANCEL beats everything; a
     * too-short clip is discarded next; otherwise SEND.
     */
    fun onRelease(elapsedMs: Long, zone: Zone): ReleaseAction {
        if (zone == Zone.CANCEL) return ReleaseAction.CANCEL
        if (elapsedMs < MIN_DURATION_SEC * 1000L) return ReleaseAction.TOO_SHORT
        return ReleaseAction.SEND
    }

    /** True when the recording has hit the cap and must stop (and send) on its own. */
    fun shouldAutoStop(elapsedMs: Long): Boolean =
        elapsedMs >= MAX_DURATION_SEC * 1000L

    /**
     * §137.2: whether a take survives a [VoiceRecorder.finish]
     * whose `stop()` threw. At the cap the recorder stops itself
     * (setMaxDuration → MEDIA_RECORDER_INFO_MAX_DURATION_REACHED,
     * and the stop is asynchronous), so a `stop()` after it throws
     * IllegalStateException even though the file is already
     * finalised — that take must be kept. Before the cap a failed
     * `stop()` means the take is genuinely unusable, so it is
     * still dropped exactly as before.
     */
    fun keepTakeAfterStopFailure(elapsedMs: Long): Boolean =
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

    /**
     * Bubble width grows with duration (§107: fitted to the
     * WeChat reference 5436_3_10e0.png — 3s→80dp, 4s→88dp,
     * 12s→137dp, ~6.3dp/s. Our bubble also carries a waveform,
     * so the floor sits higher, but the spread matches: 3s→12s
     * is 54dp here against 57dp there): 122dp + 6dp/s, capped
     * at 240dp (reached at ~20s).
     */
    fun bubbleWidthDp(durationSec: Int): Int {
        val sec = durationSec.coerceIn(MIN_DURATION_SEC, MAX_DURATION_SEC)
        return min(122 + sec * 6, 240)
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
