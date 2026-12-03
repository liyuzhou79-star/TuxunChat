package com.tuxunchat.android.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure group-mute helpers (§97): the "until lifted" sentinel, the
 * four menu durations, and the muted-until label the muted person
 * (and the member tile) reads. Everything here is unit-tested; the
 * mute itself lives in the v6 RPC (`group_set_member_mute`) and
 * the server-side send block, both untouched by this version.
 */
object GroupMuteLogic {

    /**
     * "Muted until lifted", as an epoch-ms sentinel:
     * 9999-12-31T23:59:59.999Z. Postgres timestamptz runs to year
     * 294276, so the server stores it as-is; [isMuted] on the row
     * keeps working (the deadline is still in the future). The
     * year itself is never shown to a user — [formatMutedUntil]
     * renders the sentinel as "until lifted".
     */
    const val INDEFINITE_UNTIL_MS = 253402300799999L

    fun isIndefinite(untilMs: Long): Boolean = untilMs >= INDEFINITE_UNTIL_MS

    /**
     * The four durations the mute menu offers, in ms: 10 minutes,
     * 1 hour, 1 day, and the indefinite sentinel. The menu loops
     * the first three and offers the fourth as "until lifted".
     */
    val DURATIONS_MS = listOf(600_000L, 3_600_000L, 86_400_000L, INDEFINITE_UNTIL_MS)

    /** What a muted-until deadline means to the reader. */
    sealed interface MutedUntilLabel {
        /** Muted until an admin lifts it. */
        data object Indefinite : MutedUntilLabel

        /** Muted until a moment worth showing, already worded. */
        data class Until(val text: String) : MutedUntilLabel

        /** No live mute: no deadline, an expired one, or an unreadable one. */
        data object Expired : MutedUntilLabel
    }

    /** Parses an ISO mute deadline to epoch ms; null when unreadable. */
    fun parseMutedUntilMs(untilIso: String?): Long? =
        untilIso?.let {
            runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
        }

    /**
     * Words a mute deadline for the muted person: today →
     * "today HH:mm", tomorrow → "tomorrow HH:mm", any other day →
     * "M月d日 HH:mm" / "MMM d HH:mm" — always in the device zone,
     * always in the caller's locale. The sentinel reads as
     * [MutedUntilLabel.Indefinite]; a missing, expired or broken
     * deadline reads as [MutedUntilLabel.Expired], exactly like
     * [GroupMemberRow.isMuted] treats it (no mute is claimed).
     */
    fun formatMutedUntil(
        untilIso: String?,
        nowMs: Long,
        locale: Locale = Locale.getDefault(),
        zone: ZoneId = ZoneId.systemDefault()
    ): MutedUntilLabel {
        val untilMs = parseMutedUntilMs(untilIso) ?: return MutedUntilLabel.Expired
        if (isIndefinite(untilMs)) return MutedUntilLabel.Indefinite
        if (untilMs <= nowMs) return MutedUntilLabel.Expired
        val untilZoned = Instant.ofEpochMilli(untilMs).atZone(zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val time = DateTimeFormatter.ofPattern("HH:mm", locale).format(untilZoned)
        val zh = locale.language == "zh"
        val dayWord = when {
            untilZoned.toLocalDate() == today ->
                if (zh) "今天" else "Today"
            untilZoned.toLocalDate() == today.plusDays(1) ->
                if (zh) "明天" else "Tomorrow"
            else -> DateTimeFormatter.ofPattern(
                if (zh) "M月d日" else "MMM d", locale
            ).format(untilZoned.toLocalDate())
        }
        return MutedUntilLabel.Until("$dayWord $time")
    }
}
