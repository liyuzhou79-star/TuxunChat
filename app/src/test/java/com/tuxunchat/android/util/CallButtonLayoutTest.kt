package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * §40 narrow-window call layout: the in-call button row picks the
 * largest sizing tier whose full needed width fits the window.
 * Tier 1 must stay exactly the pre-§40 layout so regular widths
 * are pixel-identical; below every tier's need the smallest tier
 * is the floor (the row compresses, never drops the hang-up
 * button).
 */
class CallButtonLayoutTest {

    @Test
    fun regularTierIsThePreFixLayout() {
        val s = CallButtonLayout.REGULAR
        assertEquals(56, s.smallButtonDp)
        assertEquals(72, s.hangupButtonDp)
        assertEquals(26, s.smallIconDp)
        assertEquals(32, s.hangupIconDp)
        assertEquals(24, s.rowPaddingDp)
    }

    @Test
    fun neededWidthArithmetic() {
        // Video: 4 small + hang-up + both sides of row padding.
        assertEquals(344, CallButtonLayout.neededWidthDp(true, CallButtonLayout.REGULAR))
        assertEquals(280, CallButtonLayout.neededWidthDp(true, CallButtonLayout.COMPACT))
        assertEquals(242, CallButtonLayout.neededWidthDp(true, CallButtonLayout.MINI))
        // Voice: 2 small + hang-up + both sides of row padding.
        assertEquals(232, CallButtonLayout.neededWidthDp(false, CallButtonLayout.REGULAR))
        assertEquals(184, CallButtonLayout.neededWidthDp(false, CallButtonLayout.COMPACT))
        assertEquals(158, CallButtonLayout.neededWidthDp(false, CallButtonLayout.MINI))
    }

    @Test
    fun videoTierBoundaries() {
        assertEquals(CallButtonLayout.REGULAR, CallButtonLayout.forWidth(360, video = true))
        assertEquals(CallButtonLayout.REGULAR, CallButtonLayout.forWidth(344, video = true))
        assertEquals(CallButtonLayout.COMPACT, CallButtonLayout.forWidth(343, video = true))
        assertEquals(CallButtonLayout.COMPACT, CallButtonLayout.forWidth(320, video = true))
        assertEquals(CallButtonLayout.COMPACT, CallButtonLayout.forWidth(280, video = true))
        assertEquals(CallButtonLayout.MINI, CallButtonLayout.forWidth(279, video = true))
        assertEquals(CallButtonLayout.MINI, CallButtonLayout.forWidth(242, video = true))
    }

    @Test
    fun videoBelowEveryTierFloorsAtMini() {
        assertEquals(CallButtonLayout.MINI, CallButtonLayout.forWidth(241, video = true))
        assertEquals(CallButtonLayout.MINI, CallButtonLayout.forWidth(200, video = true))
        assertEquals(CallButtonLayout.MINI, CallButtonLayout.forWidth(0, video = true))
    }

    @Test
    fun voiceTierBoundaries() {
        // A regular small phone keeps the full-size voice row.
        assertEquals(CallButtonLayout.REGULAR, CallButtonLayout.forWidth(320, video = false))
        assertEquals(CallButtonLayout.REGULAR, CallButtonLayout.forWidth(232, video = false))
        assertEquals(CallButtonLayout.COMPACT, CallButtonLayout.forWidth(231, video = false))
        assertEquals(CallButtonLayout.COMPACT, CallButtonLayout.forWidth(184, video = false))
        assertEquals(CallButtonLayout.MINI, CallButtonLayout.forWidth(183, video = false))
        assertEquals(CallButtonLayout.MINI, CallButtonLayout.forWidth(158, video = false))
        assertEquals(CallButtonLayout.MINI, CallButtonLayout.forWidth(157, video = false))
    }

    @Test
    fun chosenTierAlwaysFitsWhenAnyTierFits() {
        for (width in 0..400) {
            for (video in listOf(true, false)) {
                val chosen = CallButtonLayout.forWidth(width, video)
                val miniNeed = CallButtonLayout.neededWidthDp(video, CallButtonLayout.MINI)
                if (width >= miniNeed) {
                    assertEquals(
                        "width=$width video=$video",
                        true,
                        CallButtonLayout.neededWidthDp(video, chosen) <= width
                    )
                } else {
                    assertEquals(CallButtonLayout.MINI, chosen)
                }
            }
        }
    }
}

/**
 * §40.4 short-height call-page metrics: at or above the
 * breakpoint the metrics are exactly the pre-§40 values; below
 * it the compact metrics keep every control on screen in
 * landscape / split-screen heights.
 */
class CallPageMetricsTest {

    @Test
    fun regularMetricsAreThePreFixValues() {
        val m = CallPageMetrics.REGULAR
        assertEquals(72, m.topSpacerDp)
        assertEquals(96, m.avatarDp)
        assertEquals(48, m.bottomSpacerDp)
    }

    @Test
    fun heightBreakpoint() {
        assertEquals(CallPageMetrics.REGULAR, CallPageMetrics.forHeight(640))
        assertEquals(CallPageMetrics.REGULAR, CallPageMetrics.forHeight(480))
        assertEquals(CallPageMetrics.SHORT, CallPageMetrics.forHeight(479))
        assertEquals(CallPageMetrics.SHORT, CallPageMetrics.forHeight(360))
        assertEquals(CallPageMetrics.SHORT, CallPageMetrics.forHeight(0))
    }

    @Test
    fun shortMetricsShrinkEveryFixedPiece() {
        val m = CallPageMetrics.SHORT
        assertEquals(16, m.topSpacerDp)
        assertEquals(64, m.avatarDp)
        assertEquals(16, m.bottomSpacerDp)
    }
}
