package com.tuxunchat.android.util

import com.tuxunchat.android.data.CallState

/**
 * §139.2 F2: the gate the FCM data-message path checks before
 * posting a message notification.
 *
 * The Realtime path has always gone through [NotifyRules]
 * (master switch, quiet hours, per-conversation mute, strong
 * reminder, in-call, on-screen). The FCM path skipped all of
 * it and posted straight from the service — so while the app
 * was alive, a message popped twice (once gated, once ungated),
 * and even with notifications switched off, in quiet hours, or
 * while looking at that very conversation, the FCM copy still
 * popped.
 *
 * FCM's job is to wake a dead process. While the app is alive
 * Realtime owns live delivery, so the FCM copy is dropped when
 * the app is in the foreground. The remaining gates mirror
 * NotifyRules: the master switch kills everything, quiet hours
 * and per-conversation mute kill everything except a strong
 * reminder, and a strong reminder breaks through both — the
 * same rule the in-app path already uses.
 */
object FcmNotifyLogic {

    fun shouldPostMessage(
        inForeground: Boolean,
        notificationsEnabled: Boolean,
        quietHoursActive: Boolean,
        conversationMuted: Boolean,
        strongReminder: Boolean
    ): Boolean {
        if (inForeground) return false
        if (!notificationsEnabled) return false
        if (quietHoursActive && !strongReminder) return false
        if (conversationMuted && !strongReminder) return false
        return true
    }

    /**
     * §153 F1: a call push must not ring while a call is already
     * live. The Realtime path (CallController.onSignal invite)
     * replies busy when busy, but the FCM path posted the
     * full-screen incoming-call notification unconditionally — a
     * second call's push would yank the user off the live call
     * page. Only Idle rings; Incoming/Outgoing/InCall stay
     * silent. (CallState.Ended is never assigned anywhere, so it
     * needs no branch.)
     */
    fun shouldRingCall(state: CallState): Boolean = state is CallState.Idle
}
