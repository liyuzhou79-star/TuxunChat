package com.tuxunchat.android.util

/**
 * In-call button-row sizing for narrow windows (design card §40).
 *
 * The in-call row is one fixed-size row: four small buttons plus
 * the wide hang-up button on a video call (mute, hang-up, speaker,
 * camera, switch camera), two small plus hang-up on a voice call.
 * At the original sizes the video row needs 344dp of width, so on
 * a ≤320dp window (small phone, split-screen pane) the fixed sizes
 * overflowed and the end buttons were clipped off screen.
 *
 * The fix keeps the single row and shrinks it in tiers: pick the
 * largest tier whose full needed width (buttons + the row's own
 * horizontal padding) fits the available width. Tier 1 is exactly
 * the pre-§40 layout, so regular-width windows are pixel-identical;
 * the smallest tier is the floor for pathological widths below
 * every tier's need, where the row stays centred and the hang-up
 * button remains reachable.
 */
object CallButtonLayout {

    /** One sizing tier for the in-call button row, all values in dp. */
    data class Sizes(
        val smallButtonDp: Int,
        val hangupButtonDp: Int,
        val smallIconDp: Int,
        val hangupIconDp: Int,
        val rowPaddingDp: Int
    )

    /** Tier 1 — the original layout (56/72 buttons, 24dp row padding). */
    val REGULAR = Sizes(
        smallButtonDp = 56,
        hangupButtonDp = 72,
        smallIconDp = 26,
        hangupIconDp = 32,
        rowPaddingDp = 24
    )

    /** Tier 2 — fits a 280dp-wide window for video, 184dp for voice. */
    val COMPACT = Sizes(
        smallButtonDp = 48,
        hangupButtonDp = 64,
        smallIconDp = 24,
        hangupIconDp = 30,
        rowPaddingDp = 12
    )

    /** Tier 3 — fits a 242dp-wide window for video, 158dp for voice. */
    val MINI = Sizes(
        smallButtonDp = 42,
        hangupButtonDp = 58,
        smallIconDp = 22,
        hangupIconDp = 28,
        rowPaddingDp = 8
    )

    private val TIERS = listOf(REGULAR, COMPACT, MINI)

    /** Small buttons beside the hang-up button: 4 on video, 2 on voice. */
    private fun smallCount(video: Boolean): Int = if (video) 4 else 2

    /** Full width [sizes] needs: buttons plus both sides of row padding. */
    fun neededWidthDp(video: Boolean, sizes: Sizes): Int =
        smallCount(video) * sizes.smallButtonDp +
            sizes.hangupButtonDp +
            2 * sizes.rowPaddingDp

    /**
     * The largest tier that fits [availableWidthDp], or [MINI] when
     * even the smallest tier does not fit (pathological width; the
     * row compresses its spacing to zero instead of dropping a
     * button).
     */
    fun forWidth(availableWidthDp: Int, video: Boolean): Sizes =
        TIERS.firstOrNull { neededWidthDp(video, it) <= availableWidthDp } ?: MINI
}

/**
 * Vertical metrics for the three full-screen call pages (§40.4).
 *
 * The incoming / outgoing pages stack fixed-height pieces (top
 * spacer, avatar header, status lines, the answer row, bottom
 * spacer) around one flexible spacer; the voice in-call page pins
 * its header to the top and its button row to the bottom. On a
 * landscape or split-screen height (~360dp) the fixed pieces alone
 * exceed the screen — the flexible spacer can only shrink to zero,
 * so the action buttons were pushed off the bottom, and on the
 * voice page the header collided with the button row.
 *
 * Two tiers, chosen by available height: at or above
 * [SHORT_HEIGHT_BELOW_DP] the metrics are exactly the pre-§40
 * values; below it the spacers and avatar shrink so every control
 * stays on screen at the worst-case 1.3 font scale.
 */
object CallPageMetrics {

    /** Heights below this use the compact metrics. */
    const val SHORT_HEIGHT_BELOW_DP = 480

    /** Vertical metrics for a call page, all values in dp. */
    data class Metrics(
        val topSpacerDp: Int,
        val avatarDp: Int,
        val bottomSpacerDp: Int
    )

    /** The pre-§40 layout: 72dp top spacer, 96dp avatar, 48dp bottom spacer. */
    val REGULAR = Metrics(topSpacerDp = 72, avatarDp = 96, bottomSpacerDp = 48)

    /** Short-height layout for landscape / split-screen windows. */
    val SHORT = Metrics(topSpacerDp = 16, avatarDp = 64, bottomSpacerDp = 16)

    /** [REGULAR] at or above the breakpoint, [SHORT] below it. */
    fun forHeight(availableHeightDp: Int): Metrics =
        if (availableHeightDp >= SHORT_HEIGHT_BELOW_DP) REGULAR else SHORT
}
