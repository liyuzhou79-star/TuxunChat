package com.tuxunchat.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §75.6: the gate card's re-prompt cadence — first card at once, then every five more held. */
class KeyGateLogicTest {

    @Test
    fun firstCardStampsImmediately() {
        assertTrue(KeyGateLogic.shouldStampCard(heldCount = 0, heldAtLastCard = 0, hasCard = false))
        assertTrue(KeyGateLogic.shouldStampCard(heldCount = 3, heldAtLastCard = 0, hasCard = false))
    }

    @Test
    fun noCardBeforeFiveMoreHeld() {
        assertFalse(KeyGateLogic.shouldStampCard(heldCount = 1, heldAtLastCard = 0, hasCard = true))
        assertFalse(KeyGateLogic.shouldStampCard(heldCount = 4, heldAtLastCard = 0, hasCard = true))
    }

    @Test
    fun cardAtEveryFiveMore() {
        assertTrue(KeyGateLogic.shouldStampCard(heldCount = 5, heldAtLastCard = 0, hasCard = true))
        assertFalse(KeyGateLogic.shouldStampCard(heldCount = 9, heldAtLastCard = 5, hasCard = true))
        assertTrue(KeyGateLogic.shouldStampCard(heldCount = 10, heldAtLastCard = 5, hasCard = true))
        assertTrue(KeyGateLogic.shouldStampCard(heldCount = 23, heldAtLastCard = 10, hasCard = true))
    }

    @Test
    fun shrinkingCountNeverStamps() {
        assertFalse(KeyGateLogic.shouldStampCard(heldCount = 2, heldAtLastCard = 5, hasCard = true))
        assertFalse(KeyGateLogic.shouldStampCard(heldCount = 5, heldAtLastCard = 5, hasCard = true))
    }
}
