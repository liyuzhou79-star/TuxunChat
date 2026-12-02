package com.tuxunchat.android.data

/**
 * Moments visibility time range (§59.7): how far back a friend
 * may see into an author's moments — 全部 / 最近三天 / 最近一個月 /
 * 最近半年， WeChat's four options. Enforced twice: the schema-v15
 * RLS policies gate the reads server-side, and this pure logic
 * filters again client-side (the second layer the permission
 * work has used since §37). The author always sees everything.
 *
 * §70 F1: the two layers must agree EXACTLY. The server computes
 * its cutoff with calendar months (`now() - interval '1 month'`)
 * and a strict `created_at > cutoff`; the old client mirror used
 * fixed 30/182-day spans and `>=`, so near the boundary the
 * client hid moments the server had deliberately returned (up
 * to ~3 days of drift on the 6-month range). The cutoff below
 * is computed with the same UTC calendar arithmetic Postgres
 * applies (Supabase's database timezone is UTC): subtract whole
 * calendar months, clamp the day to the target month's length,
 * keep the time of day.
 */
object MomentsRangeLogic {

    const val DAY_MS = 24L * 60 * 60 * 1000

    /** Oldest visible moment time for [range] at [nowMs]; null = no cutoff. */
    fun cutoffMs(range: String?, nowMs: Long): Long? = when (range) {
        Profile.RANGE_3D -> nowMs - 3 * DAY_MS
        Profile.RANGE_1M -> minusMonthsUtc(nowMs, 1)
        Profile.RANGE_6M -> minusMonthsUtc(nowMs, 6)
        else -> null
    }

    /** True when a moment created at [createdMs] is inside [range] at [nowMs]. */
    fun visible(createdMs: Long, range: String?, nowMs: Long): Boolean {
        val cutoff = cutoffMs(range, nowMs) ?: return true
        // Strict, like the server's `created_at > cutoff`: a
        // moment exactly ON the cutoff is already out of range.
        return createdMs > cutoff
    }

    /**
     * [nowMs] minus [months] whole calendar months in UTC, the
     * way Postgres computes `timestamptz - interval 'N months'`
     * in a UTC database: same time of day, day clamped to the
     * target month's last day (Mar 31 − 1 month = Feb 28/29).
     * Civil-date conversions are Howard Hinnant's algorithms —
     * pure arithmetic, no java.time (low-API safe).
     */
    internal fun minusMonthsUtc(nowMs: Long, months: Int): Long {
        val days = Math.floorDiv(nowMs, DAY_MS)
        val timeOfDay = Math.floorMod(nowMs, DAY_MS)
        // civil-from-days: (year, month, day) of the UTC date.
        val z = days + 719468
        val era = Math.floorDiv(z, 146097)
        val doe = z - era * 146097 // [0, 146096]
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365 // [0, 399]
        val y = yoe + era * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100) // [0, 365]
        val mp = (5 * doy + 2) / 153 // [0, 11]
        val day = doy - (153 * mp + 2) / 5 + 1 // [1, 31]
        val month = if (mp < 10) mp + 3 else mp - 9 // [1, 12]
        val year = if (month <= 2) y + 1 else y
        // Subtract the months on the (year, month) pair.
        val totalMonths = year * 12 + (month - 1) - months
        val newYear = Math.floorDiv(totalMonths, 12)
        // floorMod(long, int) returns Int in Java — the 12L keeps
        // newMonth a Long like every other civil value here.
        val newMonth = Math.floorMod(totalMonths, 12L) + 1
        val newDay = minOf(day, daysInMonth(newYear, newMonth))
        return daysFromCivil(newYear, newMonth, newDay) * DAY_MS + timeOfDay
    }

    /** Days from civil (Hinnant): epoch days of (year, month, day) in UTC. */
    private fun daysFromCivil(y0: Long, m: Long, d: Long): Long {
        val y = if (m <= 2) y0 - 1 else y0
        val era = Math.floorDiv(y, 400)
        val yoe = y - era * 400 // [0, 399]
        val mp = if (m > 2) m - 3 else m + 9 // [0, 11]
        val doy = (153 * mp + 2) / 5 + d - 1 // [0, 365]
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }

    private fun daysInMonth(year: Long, month: Long): Long = when (month) {
        1L, 3L, 5L, 7L, 8L, 10L, 12L -> 31L
        4L, 6L, 9L, 11L -> 30L
        else -> if (isLeapYear(year)) 29L else 28L
    }

    private fun isLeapYear(year: Long): Boolean =
        (year % 4 == 0L && year % 100 != 0L) || year % 400 == 0L
}
