package com.tuxunchat.android.data

import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The group-mute helpers (§97): the "until lifted" sentinel, the
 * four menu durations, and the muted-until label. All clocks are
 * fixed (UTC) so the today / tomorrow / later-day wording is
 * deterministic.
 */
class GroupMuteLogicTest {

    private val zone = ZoneId.of("UTC")
    private val zh = Locale.CHINESE
    private val en = Locale.ENGLISH

    /** 2026-12-03T10:00:00Z. */
    private val nowMs = 1_796_292_000_000L

    @Test
    fun indefiniteSentinel_isOnlyTheSentinel() {
        assertTrue(GroupMuteLogic.isIndefinite(GroupMuteLogic.INDEFINITE_UNTIL_MS))
        assertFalse(
            GroupMuteLogic.isIndefinite(GroupMuteLogic.INDEFINITE_UNTIL_MS - 1)
        )
        assertFalse(GroupMuteLogic.isIndefinite(0L))
        assertEquals(253402300799999L, GroupMuteLogic.INDEFINITE_UNTIL_MS)
    }

    @Test
    fun durations_areTenMinutesOneHourOneDayAndIndefinite() {
        assertEquals(
            listOf(600_000L, 3_600_000L, 86_400_000L, GroupMuteLogic.INDEFINITE_UNTIL_MS),
            GroupMuteLogic.DURATIONS_MS
        )
    }

    @Test
    fun formatMutedUntil_todayTomorrowAndLaterDay() {
        assertEquals(
            GroupMuteLogic.MutedUntilLabel.Until("今天 18:20"),
            GroupMuteLogic.formatMutedUntil("2026-12-03T18:20:00Z", nowMs, zh, zone)
        )
        assertEquals(
            GroupMuteLogic.MutedUntilLabel.Until("Today 18:20"),
            GroupMuteLogic.formatMutedUntil("2026-12-03T18:20:00Z", nowMs, en, zone)
        )
        assertEquals(
            GroupMuteLogic.MutedUntilLabel.Until("明天 09:00"),
            GroupMuteLogic.formatMutedUntil("2026-12-04T09:00:00Z", nowMs, zh, zone)
        )
        assertEquals(
            GroupMuteLogic.MutedUntilLabel.Until("Tomorrow 09:00"),
            GroupMuteLogic.formatMutedUntil("2026-12-04T09:00:00Z", nowMs, en, zone)
        )
        assertEquals(
            GroupMuteLogic.MutedUntilLabel.Until("12月10日 09:00"),
            GroupMuteLogic.formatMutedUntil("2026-12-10T09:00:00Z", nowMs, zh, zone)
        )
        assertEquals(
            GroupMuteLogic.MutedUntilLabel.Until("Dec 10 09:00"),
            GroupMuteLogic.formatMutedUntil("2026-12-10T09:00:00Z", nowMs, en, zone)
        )
    }

    @Test
    fun formatMutedUntil_sentinelExpiredAndBroken() {
        assertEquals(
            GroupMuteLogic.MutedUntilLabel.Indefinite,
            GroupMuteLogic.formatMutedUntil("9999-12-31T23:59:59.999Z", nowMs, zh, zone)
        )
        assertEquals(
            GroupMuteLogic.MutedUntilLabel.Expired,
            GroupMuteLogic.formatMutedUntil("2026-12-03T09:59:59Z", nowMs, zh, zone)
        )
        assertEquals(
            GroupMuteLogic.MutedUntilLabel.Expired,
            GroupMuteLogic.formatMutedUntil(null, nowMs, zh, zone)
        )
        assertEquals(
            GroupMuteLogic.MutedUntilLabel.Expired,
            GroupMuteLogic.formatMutedUntil("not-a-date", nowMs, zh, zone)
        )
    }
}
