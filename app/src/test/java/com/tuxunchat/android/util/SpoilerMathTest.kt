package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Spoiler shimmer math (§67 F4, reworked §74).
 *
 * §67 pinned continuity (no 66 ms buckets, no stepped phase).
 * §74 re-pins the shape around the owner's four points:
 *  1. NO global loop seam — every particle runs on its own
 *     seed-derived period, so the field never restarts as one;
 *     the old test that pinned a single shared CYCLE_MS wrap is
 *     replaced by its opposite.
 *  2. Continuous time — a hair of time moves every output by a
 *     hair, including across a particle's own cycle wrap.
 *  3. A sparser field — the grid step constant widened.
 *  4. A soft reveal — text alpha is smoothstep (flat at both
 *     ends), particle cover thins on a (1-p)^1.4 curve.
 */
class SpoilerMathTest {

    private val seeds = listOf(0f, 0.25f, 0.5f, 0.77f, 1f)

    @Test
    fun periods_differPerSeedAndStayInBounds() {
        var previous = -1f
        for (seed in seeds) {
            val period = SpoilerMath.periodMs(seed)
            assertTrue(period in SpoilerMath.MIN_PERIOD_MS..SpoilerMath.MAX_PERIOD_MS)
            assertTrue(period > previous)
            previous = period
        }
        // The spread is wide: fastest and slowest clocks differ
        // by more than a factor of two.
        assertTrue(SpoilerMath.periodMs(1f) > SpoilerMath.periodMs(0f) * 2f)
    }

    @Test
    fun noGlobalRestart_atTheOldCycleLength() {
        // The §67 field repeated exactly every 2600 ms. Under
        // per-particle periods, at t = 2600 (and its multiples)
        // the field must NOT be back at its t = 0 state: at
        // least one seed's alpha must have moved well away.
        for (t in listOf(2600L, 5200L, 10400L)) {
            val moved = seeds.any { seed ->
                abs(SpoilerMath.alphaAt(t, seed) - SpoilerMath.alphaAt(0L, seed)) > 0.05f
            }
            assertTrue("field must not repeat at t=$t", moved)
        }
    }

    @Test
    fun alpha_isContinuousAcrossEachParticlesOwnWrap() {
        // A particle's own cycle wrap must be invisible: alpha a
        // millisecond before the wrap and a millisecond after
        // differ by a hair, for every seed.
        for (seed in seeds) {
            val period = SpoilerMath.periodMs(seed).toLong()
            val before = SpoilerMath.alphaAt(period - 1, seed)
            val after = SpoilerMath.alphaAt(period + 1, seed)
            assertTrue("seed $seed wraps smoothly", abs(after - before) < 0.02f)
        }
    }

    @Test
    fun alpha_movesWithinAnyOldBucketWindow() {
        // Across one old 66 ms bucket the alpha must actually
        // travel — a frozen value here is the old step artefact.
        val start = SpoilerMath.alphaAt(0L, 0.3f)
        val end = SpoilerMath.alphaAt(66L, 0.3f)
        assertTrue(abs(end - start) > 0.001f)
    }

    @Test
    fun alphaAndDriftStayInRange() {
        var t = 0L
        while (t < 20000L) {
            for (seed in seeds) {
                val alpha = SpoilerMath.alphaAt(t, seed)
                assertTrue(alpha in 0.09f..1.01f)
                assertTrue(abs(SpoilerMath.driftXAt(t, seed)) <= 0.81f)
                assertTrue(abs(SpoilerMath.driftYAt(t, seed)) <= 0.61f)
            }
            t += 37L
        }
    }

    @Test
    fun fieldStep_widenedForASparserField() {
        // §74 point 3: the owner asked for the particles more
        // spread out; the step grew from the §67 3.2 dp.
        assertTrue(SpoilerMath.FIELD_STEP_DP > 3.2f)
        assertEquals(3.9f, SpoilerMath.FIELD_STEP_DP, 0.001f)
    }

    @Test
    fun revealTextAlpha_isSmoothstep() {
        assertEquals(0f, SpoilerMath.revealTextAlpha(0f), 0.001f)
        assertEquals(1f, SpoilerMath.revealTextAlpha(1f), 0.001f)
        assertEquals(0.5f, SpoilerMath.revealTextAlpha(0.5f), 0.001f)
        // Gentle at the start: the first tenth of the reveal
        // brings less than a tenth of the text.
        assertTrue(SpoilerMath.revealTextAlpha(0.1f) < 0.05f)
        // Gentle at the end: the last tenth adds less than a tenth.
        assertTrue(SpoilerMath.revealTextAlpha(1f) - SpoilerMath.revealTextAlpha(0.9f) < 0.05f)
        // Monotonic throughout.
        var previous = -1f
        var p = 0f
        while (p <= 1.001f) {
            val value = SpoilerMath.revealTextAlpha(p)
            assertTrue(value >= previous)
            previous = value
            p += 0.05f
        }
    }

    @Test
    fun revealCover_thinsFastThenLingers() {
        assertEquals(0.9f, SpoilerMath.revealCover(0f), 0.001f)
        assertEquals(0f, SpoilerMath.revealCover(1f), 0.001f)
        // (1-p)^1.4 sits BELOW the old linear (1-p)*0.9 early on:
        // the cover visibly thins as soon as the reveal starts.
        assertTrue(SpoilerMath.revealCover(0.25f) < 0.75f * 0.9f)
        var previous = Float.MAX_VALUE
        var p = 0f
        while (p <= 1.001f) {
            val value = SpoilerMath.revealCover(p)
            assertTrue(value <= previous)
            previous = value
            p += 0.05f
        }
    }

    @Test
    fun radius_coversThreeSizeClasses() {
        assertEquals(0.7f, SpoilerMath.radiusDip(0f), 0.001f)
        assertEquals(1.5f, SpoilerMath.radiusDip(1f), 0.001f)
        assertTrue(SpoilerMath.radiusDip(0.5f) in 1.0f..1.2f)
    }
}
