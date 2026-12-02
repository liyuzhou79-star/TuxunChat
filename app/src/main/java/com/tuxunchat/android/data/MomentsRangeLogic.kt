package com.tuxunchat.android.data

/**
 * Moments visibility time range (§59.7): how far back a friend
 * may see into an author's moments — 全部 / 最近三天 / 最近一個月 /
 * 最近半年， WeChat's four options. Enforced twice: the schema-v15
 * RLS policies gate the reads server-side, and this pure logic
 * filters again client-side (the second layer the permission
 * work has used since §37). The author always sees everything.
 */
object MomentsRangeLogic {

    const val DAY_MS = 24L * 60 * 60 * 1000

    /** Oldest visible moment time for [range] at [nowMs]; null = no cutoff. */
    fun cutoffMs(range: String?, nowMs: Long): Long? = when (range) {
        Profile.RANGE_3D -> nowMs - 3 * DAY_MS
        Profile.RANGE_1M -> nowMs - 30 * DAY_MS
        Profile.RANGE_6M -> nowMs - 182 * DAY_MS
        else -> null
    }

    /** True when a moment created at [createdMs] is inside [range] at [nowMs]. */
    fun visible(createdMs: Long, range: String?, nowMs: Long): Boolean {
        val cutoff = cutoffMs(range, nowMs) ?: return true
        return createdMs >= cutoff
    }
}
