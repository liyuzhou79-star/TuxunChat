package com.tuxunchat.android.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** App-lock relock rules and PIN shape (design card §18.2). */
class AppLockLogicTest {

    // ---- shouldRelock: lock off ----

    @Test
    fun relock_disabled_neverRelocks() {
        assertFalse(AppLockLogic.shouldRelock(false, null, 1_000_000L, 1))
        assertFalse(AppLockLogic.shouldRelock(false, 0L, 1_000_000L, 0))
        assertFalse(AppLockLogic.shouldRelock(false, 0L, 1_000_000L, 5))
    }

    // ---- shouldRelock: cold start ----

    @Test
    fun relock_coldStart_alwaysRelocks() {
        assertTrue(AppLockLogic.shouldRelock(true, null, 1_000_000L, 0))
        assertTrue(AppLockLogic.shouldRelock(true, null, 1_000_000L, 1))
        assertTrue(AppLockLogic.shouldRelock(true, null, 1_000_000L, 5))
    }

    // ---- shouldRelock: immediate (0 minutes) ----

    @Test
    fun relock_immediate_relocksAfterAnyBackgroundStay() {
        assertTrue(AppLockLogic.shouldRelock(true, 1_000L, 1_001L, 0))
        assertTrue(AppLockLogic.shouldRelock(true, 1_000L, 1_000L, 0))
        assertTrue(AppLockLogic.shouldRelock(true, 500_000L, 900_000L, 0))
    }

    // ---- shouldRelock: timed delays ----

    @Test
    fun relock_oneMinute_boundary() {
        val backgroundAt = 1_000_000L
        assertFalse(
            AppLockLogic.shouldRelock(true, backgroundAt, backgroundAt + 59_999L, 1)
        )
        // Exactly at the limit is not yet "over" it.
        assertFalse(
            AppLockLogic.shouldRelock(true, backgroundAt, backgroundAt + 60_000L, 1)
        )
        assertTrue(
            AppLockLogic.shouldRelock(true, backgroundAt, backgroundAt + 60_001L, 1)
        )
        assertTrue(
            AppLockLogic.shouldRelock(true, backgroundAt, backgroundAt + 600_000L, 1)
        )
    }

    @Test
    fun relock_fiveMinutes_boundary() {
        val backgroundAt = 2_000_000L
        assertFalse(
            AppLockLogic.shouldRelock(true, backgroundAt, backgroundAt + 60_000L, 5)
        )
        assertFalse(
            AppLockLogic.shouldRelock(true, backgroundAt, backgroundAt + 299_999L, 5)
        )
        assertFalse(
            AppLockLogic.shouldRelock(true, backgroundAt, backgroundAt + 300_000L, 5)
        )
        assertTrue(
            AppLockLogic.shouldRelock(true, backgroundAt, backgroundAt + 300_001L, 5)
        )
    }

    // ---- isPinShape ----

    @Test
    fun pinShape_acceptsFourToSixDigits() {
        assertTrue(AppLockLogic.isPinShape("1234"))
        assertTrue(AppLockLogic.isPinShape("12345"))
        assertTrue(AppLockLogic.isPinShape("123456"))
        assertTrue(AppLockLogic.isPinShape("0000"))
    }

    @Test
    fun pinShape_rejectsWrongLengths() {
        assertFalse(AppLockLogic.isPinShape(""))
        assertFalse(AppLockLogic.isPinShape("1"))
        assertFalse(AppLockLogic.isPinShape("123"))
        assertFalse(AppLockLogic.isPinShape("1234567"))
        assertFalse(AppLockLogic.isPinShape("12345678"))
    }

    @Test
    fun pinShape_rejectsNonDigits() {
        assertFalse(AppLockLogic.isPinShape("12a4"))
        assertFalse(AppLockLogic.isPinShape("12 4"))
        assertFalse(AppLockLogic.isPinShape("１２３４"))
        assertFalse(AppLockLogic.isPinShape("-123"))
        assertFalse(AppLockLogic.isPinShape("12.4"))
    }
}
