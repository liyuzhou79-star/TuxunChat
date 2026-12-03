package com.tuxunchat.android.util

/**
 * Draggable unread badge (§118.1): the pure decisions behind
 * the WeChat-style "drag the red dot away to mark read".
 *
 * The badge follows the finger while it is held, shrinking as it
 * travels; released past [CLEAR_DISTANCE_DP] it pops and the
 * conversation is marked read; released inside it springs back
 * and nothing changes.
 */
object DragBadgeLogic {

    /** Release past this distance (dp) clears the unread. */
    const val CLEAR_DISTANCE_DP = 72f

    /** The badge shrinks from 1.0 to this at the clear distance. */
    const val MIN_SCALE = 0.65f

    /** True when a release at [distanceDp] clears the unread. */
    fun shouldClear(distanceDp: Float, thresholdDp: Float = CLEAR_DISTANCE_DP): Boolean =
        distanceDp > thresholdDp

    /** The badge scale at [distanceDp] from its home (1.0 → [MIN_SCALE]). */
    fun scaleFor(distanceDp: Float): Float {
        val t = (distanceDp / CLEAR_DISTANCE_DP).coerceIn(0f, 1f)
        return 1f - (1f - MIN_SCALE) * t
    }
}
