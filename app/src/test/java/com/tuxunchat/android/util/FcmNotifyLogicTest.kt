package com.tuxunchat.android.util

import com.tuxunchat.android.data.CallState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §139.2 F2: the FCM data-message gate — the same rule the
 * Realtime path already uses, applied to the push copy. While
 * the app is alive Realtime owns live delivery, so the FCM copy
 * is dropped in the foreground; the master switch kills
 * everything; quiet hours and a muted conversation kill
 * everything except a strong reminder.
 */
class FcmNotifyLogicTest {

    private fun post(
        inForeground: Boolean = false,
        notificationsEnabled: Boolean = true,
        quietHoursActive: Boolean = false,
        conversationMuted: Boolean = false,
        strongReminder: Boolean = false
    ) = FcmNotifyLogic.shouldPostMessage(
        inForeground = inForeground,
        notificationsEnabled = notificationsEnabled,
        quietHoursActive = quietHoursActive,
        conversationMuted = conversationMuted,
        strongReminder = strongReminder
    )

    @Test
    fun deadProcessAllClearPosts() {
        assertTrue(post())
    }

    @Test
    fun foregroundDropsThePushCopy() {
        assertFalse(post(inForeground = true))
    }

    @Test
    fun masterSwitchOffDrops() {
        assertFalse(post(notificationsEnabled = false))
    }

    @Test
    fun quietHoursDropsWithoutStrongReminder() {
        assertFalse(post(quietHoursActive = true))
    }

    @Test
    fun strongReminderBreaksQuietHours() {
        assertTrue(post(quietHoursActive = true, strongReminder = true))
    }

    @Test
    fun mutedConversationDropsWithoutStrongReminder() {
        assertFalse(post(conversationMuted = true))
    }

    @Test
    fun strongReminderBreaksMute() {
        assertTrue(post(conversationMuted = true, strongReminder = true))
    }

    @Test
    fun foregroundStillDropsEvenWithStrongReminder() {
        assertFalse(post(inForeground = true, strongReminder = true))
    }

    /**
     * §153 F1: a call push rings only while Idle. While a call
     * is already live (Incoming/Outgoing/InCall) the push stays
     * silent — the Realtime path already replied busy, and the
     * full-screen notification must not yank the user off the
     * live call page.
     */
    @Test
    fun shouldRingCall_onlyIdleRings() {
        assertTrue(FcmNotifyLogic.shouldRingCall(CallState.Idle))
        assertFalse(
            FcmNotifyLogic.shouldRingCall(CallState.Outgoing("peer", video = false))
        )
        assertFalse(
            FcmNotifyLogic.shouldRingCall(CallState.Incoming("peer", video = false))
        )
        assertFalse(
            FcmNotifyLogic.shouldRingCall(
                CallState.InCall("peer", video = false, startedMs = 0L)
            )
        )
    }
}
