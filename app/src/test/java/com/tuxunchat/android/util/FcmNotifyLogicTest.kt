package com.tuxunchat.android.util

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
}
