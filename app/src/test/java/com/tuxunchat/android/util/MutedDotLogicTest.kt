package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §122.2: the muted-row red dot shows only for muted rows with
 * unread messages — never a number, never for unmuted rows.
 */
class MutedDotLogicTest {

    @Test
    fun mutedWithUnreadShowsDot() {
        assertTrue(MutedDotLogic.showDot(muted = true, unread = 1))
        assertTrue(MutedDotLogic.showDot(muted = true, unread = 126))
    }

    @Test
    fun mutedWithoutUnreadShowsNoDot() {
        assertFalse(MutedDotLogic.showDot(muted = true, unread = 0))
    }

    @Test
    fun unmutedNeverShowsDot() {
        assertFalse(MutedDotLogic.showDot(muted = false, unread = 5))
        assertFalse(MutedDotLogic.showDot(muted = false, unread = 0))
    }

    @Test
    fun dotSizeMatchesWeChatMeasurement() {
        assertEquals(8, MutedDotLogic.DOT_SIZE_DP)
    }
}
