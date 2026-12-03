package com.tuxunchat.android.util

/**
 * The muted-row red dot (§122.2): WeChat shows a small dot, not
 * a number, on the avatar of a muted conversation that has unread
 * messages. The bell at the preview end stays; the dot is purely
 * additive — it never replaces the count badge, which muted rows
 * never had.
 */
object MutedDotLogic {

    /** The dot's diameter (dp), measured off WeChat (§122.0). */
    const val DOT_SIZE_DP = 8

    /** True only when the row is muted and has unread messages. */
    fun showDot(muted: Boolean, unread: Int): Boolean =
        muted && unread > 0
}
