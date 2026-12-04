package com.tuxunchat.android.util

import com.tuxunchat.android.R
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

    /**
     * §165 F1: whether a Realtime invite that lands while the app
     * is backgrounded must ring through the full-screen call
     * notification. The page's ringtone only runs while the page
     * is composed, and the FCM sender that owns the other ring
     * path is not built yet — without this, a call to a
     * backgrounded app rings nowhere (the call foreground
     * service's low-priority ongoing notification is a shade
     * entry, not a ring). Foreground rings on the page (a
     * notification too would double-ring); share-only sessions
     * are not calls and never ring.
     */
    fun shouldRingBackgroundCall(state: CallState, inForeground: Boolean): Boolean =
        state is CallState.Incoming && !state.shareOnly && !inForeground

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

    /**
     * §140.1 F2: the ongoing-call notification's title follows
     * the call state, not just the video flag. Before this, a
     * still-ringing call already read "Voice call in progress"
     * in the shade — the call had not connected yet. Ringing
     * states get their own wording; only a connected call says
     * it is in progress. Idle/Ended fall back to the voice
     * in-progress title (the service is stopped by then, so the
     * value is never shown). All four strings already exist in
     * both locales; no new copy is added.
     */
    fun notificationTitleRes(state: CallState): Int = when (state) {
        is CallState.Incoming ->
            if (state.video) R.string.call_video_incoming
            else R.string.call_voice_incoming
        is CallState.Outgoing -> R.string.call_waiting
        is CallState.InCall ->
            if (state.video) R.string.call_ongoing_title_video
            else R.string.call_ongoing_title_voice
        else -> R.string.call_ongoing_title_voice
    }
}
