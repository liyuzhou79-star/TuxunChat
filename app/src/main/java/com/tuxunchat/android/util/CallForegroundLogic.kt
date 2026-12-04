package com.tuxunchat.android.util

import com.tuxunchat.android.data.CallState

/**
 * §139.3 F1: whether a live call needs the call foreground
 * service alive.
 *
 * A call used to live only inside the app process: with no
 * foreground service at all, Android 12+ takes the microphone
 * (and the camera) away the moment the call goes to the
 * background, and the process itself can be killed outright,
 * dropping the call. The service keeps the call alive while the
 * app is not in the foreground.
 *
 * Share-only sessions (§79) never need it — a screen share
 * carries no audio or camera track, and its own mediaProjection
 * foreground service already holds the process.
 */
object CallForegroundLogic {

    /** True for a real call in any non-idle state. */
    fun shouldRun(state: CallState): Boolean = when (state) {
        is CallState.Idle -> false
        is CallState.Ended -> false
        is CallState.Outgoing -> !state.shareOnly
        is CallState.Incoming -> !state.shareOnly
        is CallState.InCall -> !state.shareOnly
    }

    /** Video title or voice title for the ongoing-call notification. */
    fun isVideo(state: CallState): Boolean = when (state) {
        is CallState.Outgoing -> state.video
        is CallState.Incoming -> state.video
        is CallState.InCall -> state.video
        else -> false
    }
}
