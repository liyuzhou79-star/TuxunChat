package com.tuxunchat.android.util

import android.content.Context

/**
 * Home-screen launcher badge (§118.1): the unread count on the
 * app icon, via ShortcutBadger. The number follows the same
 * total as the bottom tab badge (muted conversations excluded);
 * zero removes it.
 *
 * Honest limit: ShortcutBadger has no Meizu implementation —
 * on the user's Meizu 20 the number may not appear (Flyme
 * generally gives third-party apps only a notification dot,
 * which this app's own message notifications already drive);
 * Samsung / Huawei / OPPO / Vivo and the rest show the number.
 * Every call is guarded — a launcher that refuses the badge
 * must never crash the app.
 */
object LauncherBadge {

    /**
     * Sets the icon badge to [count] (0 removes it). Returns
     * whether the launcher accepted the request.
     */
    fun apply(context: Context, count: Int): Boolean {
        return try {
            if (count <= 0) {
                me.leolin.shortcutbadger.ShortcutBadger.removeCount(context)
            } else {
                me.leolin.shortcutbadger.ShortcutBadger.applyCount(context, count)
            }
        } catch (e: Exception) {
            false
        }
    }

    /** Removes the icon badge, if any. */
    fun clear(context: Context): Boolean = apply(context, 0)
}
