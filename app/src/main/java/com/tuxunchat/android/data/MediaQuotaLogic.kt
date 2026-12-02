package com.tuxunchat.android.data

/**
 * The server-media quota state machine (§59.19④), pure logic.
 *
 * The site runs on a free tier (1 GB total storage), so per-user
 * uploads get a warning line and a red line (defaults in
 * [Defaults], adjustable by the admin through site_config):
 *
 *  - NORMAL: below the warning line.
 *  - WARN: at/over the warning line — a home banner + settings
 *    dot until the user cleans up. The warning text itself
 *    states the red line and what follows, so the thinking time
 *    starts here.
 *  - OVER: at/over the red line. The first crossing is stamped
 *    (profiles.media_over_since) and a one-month grace runs with
 *    a notice on every app entry.
 *  - AUTO_CLEANED: grace expired while still over — the app
 *    deletes the user's oldest server files until back under
 *    the red line, and reports what it did.
 *  - BLOCKED: still over the red line after an auto-clean (new
 *    files piled back up) — media sending is disabled (text
 *    still works) until usage drops below the red line.
 *
 * Cleaning below the red line at any point returns to NORMAL /
 * WARN and clears the stamp.
 */
object MediaQuotaLogic {

    object Defaults {
        /** 80 MB per user: warning line. */
        const val WARN_BYTES = 80L * 1024 * 1024

        /** 150 MB per user: red line. */
        const val LIMIT_BYTES = 150L * 1024 * 1024

        /** Grace after first crossing the red line: one month. */
        const val GRACE_MS = 30L * 24 * 60 * 60 * 1000
    }

    enum class State { NORMAL, WARN, OVER_GRACE, AUTO_CLEAN_DUE, BLOCKED }

    /**
     * @param usageBytes my current server-side uploads total
     * @param overSinceMs when the red line was first crossed (0 = not crossed / unstamped)
     * @param autoCleaned whether an auto-clean already ran for this crossing
     */
    fun state(
        usageBytes: Long,
        warnBytes: Long,
        limitBytes: Long,
        overSinceMs: Long,
        autoCleaned: Boolean,
        nowMs: Long
    ): State {
        if (usageBytes < warnBytes) return State.NORMAL
        if (usageBytes < limitBytes) return State.WARN
        // Over the red line.
        if (overSinceMs <= 0L) return State.OVER_GRACE // stamp not written yet
        if (autoCleaned) return State.BLOCKED
        return if (nowMs - overSinceMs >= Defaults.GRACE_MS) {
            State.AUTO_CLEAN_DUE
        } else {
            State.OVER_GRACE
        }
    }

    /** Media (image/video/file) sending is allowed in every state except BLOCKED. */
    fun mediaSendAllowed(state: State): Boolean = state != State.BLOCKED

    /** Whole days of grace left (0 when the grace has run out). */
    fun graceDaysLeft(overSinceMs: Long, nowMs: Long): Int {
        if (overSinceMs <= 0L) return 30
        val remaining = Defaults.GRACE_MS - (nowMs - overSinceMs)
        if (remaining <= 0L) return 0
        val dayMs = 24L * 60 * 60 * 1000
        return ((remaining + dayMs - 1) / dayMs).toInt()
    }

    /** Files to delete (oldest first) to get [usageBytes] under [limitBytes]. */
    fun pickAutoCleanVictims(
        filesOldestFirst: List<Pair<String, Long>>,
        usageBytes: Long,
        limitBytes: Long
    ): List<String> {
        var remaining = usageBytes
        val victims = mutableListOf<String>()
        for ((path, size) in filesOldestFirst) {
            if (remaining < limitBytes) break
            victims += path
            remaining -= size
        }
        return victims
    }
}
