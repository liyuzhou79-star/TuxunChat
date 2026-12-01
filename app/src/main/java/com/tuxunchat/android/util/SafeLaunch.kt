package com.tuxunchat.android.util

import android.content.Context
import android.content.Intent
import androidx.activity.result.ActivityResultLauncher

/**
 * The only legal exits out of the app (design card §22): system
 * camera / album / file pickers, permission dialogs, settings
 * pages, browsers and share sheets all go through here.
 *
 * A vendor ROM can refuse any of them — Meizu's camera rejects
 * VIDEO_CAPTURE when the caller does not hold CAMERA permission
 * (SecurityException, v2.0.2 field crash), a device may have no
 * browser or file manager (ActivityNotFoundException). A refusal
 * must surface as an in-page message via [onFailed], never as a
 * crash. StructureGuardTest enforces that no raw `.launch(` or
 * `startActivity(` call sites exist outside this file.
 */
object SafeLaunch {

    /** Starts an external activity; false (and [onFailed]) instead of throwing. */
    fun startActivity(
        context: Context,
        intent: Intent,
        onFailed: () -> Unit = {}
    ): Boolean =
        try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            onFailed()
            false
        }

    /** Launches an activity-result contract; false (and [onFailed]) instead of throwing. */
    fun <I> launch(
        launcher: ActivityResultLauncher<I>,
        input: I,
        onFailed: () -> Unit = {}
    ): Boolean =
        try {
            launcher.launch(input)
            true
        } catch (e: Exception) {
            onFailed()
            false
        }
}
