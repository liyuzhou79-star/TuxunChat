package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * §121.14: the daily check-in reminder fires at the next 20:00
 * local time — today when it has not passed yet, tomorrow once it
 * has. Pure time math, tested against fixed instants in the device
 * zone (the alarm itself is "about 20:00", never exact).
 */
class TcpayCheckinReminderTest {

    private val zone = ZoneId.systemDefault()

    private fun at(dayOffset: Long, hour: Int, minute: Int): Long {
        val today = Instant.ofEpochMilli(System.currentTimeMillis())
            .atZone(zone).toLocalDate().plusDays(dayOffset)
        return today.atTime(hour, minute).atZone(zone)
            .toInstant().toEpochMilli()
    }

    @Test
    fun `before 20-00 fires today at 20-00`() {
        assertEquals(at(0, 20, 0), TcpayCheckinReminder.nextFireMs(at(0, 10, 30)))
        assertEquals(at(0, 20, 0), TcpayCheckinReminder.nextFireMs(at(0, 19, 59)))
    }

    @Test
    fun `after 20-00 fires tomorrow at 20-00`() {
        assertEquals(at(1, 20, 0), TcpayCheckinReminder.nextFireMs(at(0, 20, 1)))
        assertEquals(at(1, 20, 0), TcpayCheckinReminder.nextFireMs(at(0, 23, 30)))
    }

    @Test
    fun `exactly 20-00 fires tomorrow, not now`() {
        assertEquals(at(1, 20, 0), TcpayCheckinReminder.nextFireMs(at(0, 20, 0)))
    }
}
