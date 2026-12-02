package com.tuxunchat.android.util

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage

/**
 * Wipes the video player's web-data residue (§65 F2).
 *
 * The app's single embedded player (the §59.24 controlled
 * exception) is the only component that ever touches the
 * platform web store, and that store is per-app, not
 * per-account: cookies and DOM storage written by the embed
 * would otherwise outlive sessions, account switches and even
 * account removal, leaving a video-site tracking residue
 * inside a chat app. Since §73 F4 the player allows first-party
 * cookies for its own session (third-party still refused), so
 * this cleaner is the load-bearing half of that posture —
 * called when a player is destroyed, when the app lands back
 * on the sign-in gate, and when a saved account is removed.
 *
 * Everything here is best-effort: a failure to clear must
 * never break playback or sign-out, hence runCatching
 * throughout and no return value.
 */
object PlayerDataCleaner {

    fun clear(context: Context) {
        // CookieManager is process-global; the Context parameter
        // exists so call sites read naturally and any future
        // per-profile store has somewhere to hang off.
        runCatching {
            val cookies = CookieManager.getInstance()
            cookies.removeAllCookies(null)
            cookies.flush()
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
    }
}
