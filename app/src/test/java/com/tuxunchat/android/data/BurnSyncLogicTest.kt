package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BurnSyncLogicTest {

    @Test
    fun newBurnSetIds_unseeded_neverTriggers() {
        assertTrue(
            BurnSyncLogic.newBurnSetIds(null, setOf("b1", "b2")).isEmpty()
        )
    }

    @Test
    fun newBurnSetIds_allSeen_empty() {
        assertTrue(
            BurnSyncLogic.newBurnSetIds(
                setOf("b1", "b2"), setOf("b1", "b2")
            ).isEmpty()
        )
    }

    @Test
    fun newBurnSetIds_oneNewId_onlyThatId() {
        assertEquals(
            setOf("b3"),
            BurnSyncLogic.newBurnSetIds(
                setOf("b1", "b2"), setOf("b1", "b2", "b3")
            )
        )
    }

    @Test
    fun newBurnSetIds_emptySeen_everythingIsNew() {
        assertEquals(
            setOf("b1", "b2"),
            BurnSyncLogic.newBurnSetIds(emptySet(), setOf("b1", "b2"))
        )
    }

    @Test
    fun newBurnSetIds_emptyCurrent_empty() {
        assertTrue(
            BurnSyncLogic.newBurnSetIds(setOf("b1"), emptySet()).isEmpty()
        )
    }
}
