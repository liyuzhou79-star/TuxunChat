package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §118.1: long-press arbitration — menu or selection, never both. */
class LongPressArbitrationTest {

    @Test
    fun activeSelectionBlocksMenu() {
        assertFalse(LongPressArbitration.shouldOpenMenu(true))
    }

    @Test
    fun noSelectionOpensMenu() {
        assertTrue(LongPressArbitration.shouldOpenMenu(false))
    }

    @Test
    fun arbitrationDelayIs120Ms() {
        assertEquals(120L, LongPressArbitration.MENU_OPEN_ARBITRATION_DELAY_MS)
    }
}
