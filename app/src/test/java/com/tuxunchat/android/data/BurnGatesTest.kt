package com.tuxunchat.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BurnGatesTest {

    @Test
    fun isBurnRow_null_notBurning() {
        assertFalse(BurnGates.isBurnRow(null))
    }

    @Test
    fun isBurnRow_zero_notBurning() {
        assertFalse(BurnGates.isBurnRow(0))
    }

    @Test
    fun isBurnRow_oneSecond_burning() {
        assertTrue(BurnGates.isBurnRow(1))
    }

    @Test
    fun isBurnRow_oneHour_burning() {
        assertTrue(BurnGates.isBurnRow(3600))
    }

    @Test
    fun canMultiSelect_sessionOn_burningRow_blocked() {
        assertFalse(BurnGates.canMultiSelect(true, 60))
    }

    @Test
    fun canMultiSelect_sessionOn_plainRow_blocked() {
        assertFalse(BurnGates.canMultiSelect(true, null))
    }

    @Test
    fun canMultiSelect_sessionOff_burningRow_blocked() {
        assertFalse(BurnGates.canMultiSelect(false, 60))
    }

    @Test
    fun canMultiSelect_sessionOff_plainRow_allowed() {
        assertTrue(BurnGates.canMultiSelect(false, null))
    }

    @Test
    fun canFavorite_null_allowed() {
        assertTrue(BurnGates.canFavorite(null))
    }

    @Test
    fun canFavorite_zero_allowed() {
        assertTrue(BurnGates.canFavorite(0))
    }

    @Test
    fun canFavorite_burningRow_blocked() {
        assertFalse(BurnGates.canFavorite(30))
    }
}
