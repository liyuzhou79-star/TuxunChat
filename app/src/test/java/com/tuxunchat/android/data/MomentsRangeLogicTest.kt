package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §70 F1: the client range layer must mirror the server exactly —
 * Postgres calendar months (`now() - interval '1 month'`) and a
 * strict `created_at > cutoff`. The old fixed 30/182-day spans
 * drifted from the server by up to ~3 days at the boundary and
 * hid moments the server had deliberately returned.
 */
class MomentsRangeLogicTest {

    private fun ms(iso: String): Long = ChatLogic.parseIsoMs(iso)

    @Test
    fun cutoff_allAndUnknownRangesHaveNoCutoff() {
        val now = ms("2026-12-02T12:00:00Z")
        assertNull(MomentsRangeLogic.cutoffMs(Profile.RANGE_ALL, now))
        assertNull(MomentsRangeLogic.cutoffMs(null, now))
        assertNull(MomentsRangeLogic.cutoffMs("nonsense", now))
        assertTrue(MomentsRangeLogic.visible(0L, Profile.RANGE_ALL, now))
    }

    @Test
    fun cutoff_threeDaysIsExactHours() {
        val now = ms("2026-12-02T12:00:00Z")
        assertEquals(
            now - 3 * MomentsRangeLogic.DAY_MS,
            MomentsRangeLogic.cutoffMs(Profile.RANGE_3D, now)
        )
    }

    @Test
    fun cutoff_oneMonthClampsToShortFebruary() {
        // Mar 31 − 1 calendar month = Feb 28 (2026 is not a leap
        // year) — a fixed 30-day span would say Mar 1 instead.
        assertEquals(
            ms("2026-02-28T12:00:00Z"),
            MomentsRangeLogic.cutoffMs(Profile.RANGE_1M, ms("2026-03-31T12:00:00Z"))
        )
        // Leap year: the same day clamps to Feb 29.
        assertEquals(
            ms("2024-02-29T12:00:00Z"),
            MomentsRangeLogic.cutoffMs(Profile.RANGE_1M, ms("2024-03-31T12:00:00Z"))
        )
    }

    @Test
    fun cutoff_oneMonthCrossesYearBoundary() {
        assertEquals(
            ms("2025-12-31T08:30:00Z"),
            MomentsRangeLogic.cutoffMs(Profile.RANGE_1M, ms("2026-01-31T08:30:00Z"))
        )
        assertEquals(
            ms("2026-04-15T00:00:00Z"),
            MomentsRangeLogic.cutoffMs(Profile.RANGE_1M, ms("2026-05-15T00:00:00Z"))
        )
    }

    @Test
    fun cutoff_sixMonthsCalendarArithmetic() {
        assertEquals(
            ms("2026-02-28T23:59:00Z"),
            MomentsRangeLogic.cutoffMs(Profile.RANGE_6M, ms("2026-08-31T23:59:00Z"))
        )
        assertEquals(
            ms("2025-08-15T00:00:00Z"),
            MomentsRangeLogic.cutoffMs(Profile.RANGE_6M, ms("2026-02-15T00:00:00Z"))
        )
        assertEquals(
            ms("2024-07-01T00:00:00Z"),
            MomentsRangeLogic.cutoffMs(Profile.RANGE_6M, ms("2025-01-01T00:00:00Z"))
        )
    }

    @Test
    fun cutoff_preservesTimeOfDayAndMillis() {
        val now = ms("2026-03-31T12:00:00Z") + 123L
        assertEquals(
            ms("2026-02-28T12:00:00Z") + 123L,
            MomentsRangeLogic.cutoffMs(Profile.RANGE_1M, now)
        )
    }

    @Test
    fun visible_boundaryIsStrictLikeTheServer() {
        val now = ms("2026-12-02T12:00:00Z")
        val cutoff = MomentsRangeLogic.cutoffMs(Profile.RANGE_3D, now)!!
        // `created_at > cutoff`: exactly ON the cutoff is out.
        assertFalse(MomentsRangeLogic.visible(cutoff, Profile.RANGE_3D, now))
        assertTrue(MomentsRangeLogic.visible(cutoff + 1, Profile.RANGE_3D, now))
        assertFalse(MomentsRangeLogic.visible(cutoff - 1, Profile.RANGE_3D, now))
    }

    @Test
    fun visible_momentTheServerReturnsIsNotHiddenByTheClient() {
        // The shipped drift: range 1m at Mar 31 — the server's
        // cutoff is Feb 28 12:00, so a Feb 28 13:00 moment IS
        // returned; the old fixed-30-day client cutoff (Mar 1)
        // hid it again.
        val now = ms("2026-03-31T12:00:00Z")
        assertTrue(
            MomentsRangeLogic.visible(
                ms("2026-02-28T13:00:00Z"), Profile.RANGE_1M, now
            )
        )
        assertFalse(
            MomentsRangeLogic.visible(
                ms("2026-02-28T11:00:00Z"), Profile.RANGE_1M, now
            )
        )
    }
}
