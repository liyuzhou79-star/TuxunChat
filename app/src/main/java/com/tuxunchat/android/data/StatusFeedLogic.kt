package com.tuxunchat.android.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pure assembly for the friends status feed (§84.3): who is in a
 * status, grouped the WeChat way — friends sharing the same
 * status (same emoji AND same text) land in one group — and the
 * relative-day label each status circle carries (today /
 * yesterday / weekday). No IO here; the page fetches friendships,
 * profiles and statuses, this object only shapes them.
 */
object StatusFeedLogic {

    /** One friend currently in a status. */
    data class Entry(val profile: Profile, val status: StatusRow)

    /** A same-status group: the shared emoji/text plus its members. */
    data class Group(
        val emoji: String,
        val body: String,
        val members: List<Entry>
    )

    /** The group key: identical emoji AND identical text group together. */
    fun groupKey(status: StatusRow): String = status.emoji + "\u0000" + status.body

    /**
     * §109: the feeling words — a status whose text IS one of
     * these takes 「觉得」 ("X 个朋友觉得不错"), everything else
     * takes 「在」 ("X 个朋友在听歌"). The §84 design card said
     * 「在/觉得」 but the implementation only ever used 「在」,
     * so an adjective status read as 「1 个朋友在不错」.
     */
    val FEELING_WORDS: Set<String> = setOf(
        "不错", "开心", "难过", "累", "生气", "无聊", "郁闷",
        "焦虑", "兴奋", "幸福", "孤单", "烦", "丧", "困", "饿"
    )

    /** True when [body] is a feeling word (→ 觉得), false when it is an activity (→ 在). */
    fun groupVerb(body: String): Boolean = FEELING_WORDS.contains(body)

    /**
     * Groups [entries] by status identity. Entries are first
     * ordered newest-status-first, and groups keep that order (the
     * most recently refreshed status leads); members inside a
     * group keep the same newest-first order.
     */
    fun groups(entries: List<Entry>): List<Group> {
        val sorted = entries.sortedByDescending { createdMs(it.status) ?: 0L }
        val byKey = LinkedHashMap<String, MutableList<Entry>>()
        for (entry in sorted) {
            byKey.getOrPut(groupKey(entry.status)) { mutableListOf() } += entry
        }
        return byKey.values.map { members ->
            Group(
                emoji = members.first().status.emoji,
                body = members.first().status.body,
                members = members
            )
        }
    }

    /** Epoch ms of a status row's creation stamp; null when absent/unparseable. */
    fun createdMs(status: StatusRow): Long? =
        status.createdAt?.let { stamp ->
            runCatching { Instant.parse(stamp).toEpochMilli() }.getOrNull()
        }

    /** Which relative day a status circle is labelled with. */
    sealed interface DayLabel {
        data object Today : DayLabel
        data object Yesterday : DayLabel
        data class Weekday(val day: DayOfWeek) : DayLabel
        data object Older : DayLabel
    }

    /**
     * The label for a status created at [createdMs], relative to
     * [nowMs] in [zone]: same local day = Today, the day before =
     * Yesterday, within the last seven days = its weekday,
     * anything older (or unparseable) = Older (the page shows no
     * label rather than inventing one).
     */
    fun dayLabel(createdMs: Long?, nowMs: Long, zone: ZoneId): DayLabel {
        if (createdMs == null) return DayLabel.Older
        val created = Instant.ofEpochMilli(createdMs).atZone(zone).toLocalDate()
        val today: LocalDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return when {
            created == today -> DayLabel.Today
            created == today.minusDays(1) -> DayLabel.Yesterday
            created.isAfter(today.minusDays(7)) -> DayLabel.Weekday(created.dayOfWeek)
            else -> DayLabel.Older
        }
    }
}
