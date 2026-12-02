package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * §67 F4 (v2.3.10): the spoiler shimmer math is continuous.
 * The pre-redo implementation bucketed its clock to 66 ms and
 * integer-divided the phase, so the field advanced in visible
 * steps; these tests pin that alpha/drift are smooth functions
 * of the frame time — a hair of time changes the output by a
 * hair, and any 66 ms window contains real motion.
 */
class SpoilerMathTest {

    @Test
    fun phase_isContinuousAcrossTheOldBucketEdge() {
        // 65 ms and 67 ms sit in different old 66 ms buckets; the
        // phase must nevertheless be nearly identical.
        val a = SpoilerMath.phase(65L)
        val b = SpoilerMath.phase(67L)
        assertTrue(abs(b - a) < 0.02f)
    }

    @Test
    fun alpha_movesWithinAnyOldBucketWindow() {
        // Across one old bucket (66 ms) the alpha must actually
        // travel — a frozen value here is the old step artefact.
        val start = SpoilerMath.alpha(SpoilerMath.phase(0L), 0.3f)
        val end = SpoilerMath.alpha(SpoilerMath.phase(66L), 0.3f)
        assertTrue(abs(end - start) > 0.001f)
    }

    @Test
    fun alphaAndDriftStayInRange() {
        var t = 0L
        while (t < SpoilerMath.CYCLE_MS * 2) {
            val phase = SpoilerMath.phase(t)
            for (seed in listOf(0f, 0.25f, 0.5f, 0.77f, 1f)) {
                val alpha = SpoilerMath.alpha(phase, seed)
                assertTrue(alpha in 0.09f..1.01f)
                assertTrue(abs(SpoilerMath.driftXDip(phase, seed)) <= 0.81f)
                assertTrue(abs(SpoilerMath.driftYDip(phase, seed)) <= 0.61f)
            }
            t += 37L
        }
    }

    @Test
    fun phase_wrapsAtCycle() {
        assertEquals(
            SpoilerMath.phase(100L),
            SpoilerMath.phase(100L + SpoilerMath.CYCLE_MS),
            0.0001f
        )
    }

    @Test
    fun radius_coversThreeSizeClasses() {
        assertEquals(0.7f, SpoilerMath.radiusDip(0f), 0.001f)
        assertEquals(1.5f, SpoilerMath.radiusDip(1f), 0.001f)
        assertTrue(SpoilerMath.radiusDip(0.5f) in 1.0f..1.2f)
    }
}
