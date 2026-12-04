package com.tuxunchat.android.data

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * Pure classification for the categorized chat-history pages
 * (design card §29.2). The UI reduces every message of one
 * conversation — one-to-one or group — to an [Entry] after local
 * decryption; everything testable lives here.
 *
 * Only message kinds this app really has get a category: media
 * (images + videos), files (the attachment list: images, videos,
 * voice), links inside text, contact cards, locations and
 * stickers. There is no document-file message kind in this app,
 * so no such category is faked. Recalled rows, pats, call logs
 * and the local friend notice never become entries at all — the
 * UI filters them before classification.
 *
 * §114: the date view has its own rules. A recalled row becomes
 * a placeholder entry ([Entry.isRecalled], no body, no kind, no
 * media flags) so the day list can show the recall note without
 * ever touching the original content; a burn-after-reading row
 * ([Entry.isBurn]) never enters the date view at all — it forms
 * no day bucket, no calendar dot and no day-list row.
 */
object HistoryLogic {

    enum class Category { DATE, MEDIA, FILES, LINK, CARD, LOCATION, STICKER }

    /** The grid order on the category page (WeChat layout). */
    val GRID_ORDER: List<Category> = listOf(
        Category.DATE, Category.MEDIA, Category.FILES,
        Category.LINK, Category.CARD, Category.LOCATION,
        Category.STICKER
    )

    /**
     * One message reduced to what classification needs. [kind] and
     * [body] come from the decrypted text envelope (null for media
     * rows); the four flags mirror the LocalMessage/LocalGroupMessage
     * payload checks and are mutually exclusive.
     */
    data class Entry(
        val id: String,
        val createdMs: Long,
        val senderId: String,
        val isImage: Boolean = false,
        val isVideo: Boolean = false,
        val isVoice: Boolean = false,
        val isSticker: Boolean = false,
        val kind: String? = null,
        val body: String? = null,
        /**
         * §114: burn-after-reading. Such a row never enters the
         * date view — no bucket, no dot, no day-list row.
         */
        val isBurn: Boolean = false,
        /**
         * §114: recalled placeholder. Carries no body, no kind
         * and no media flags — only the recall note (kept in the
         * UI row, never here) may show.
         */
        val isRecalled: Boolean = false
    )

    fun inCategory(entry: Entry, category: Category): Boolean = when (category) {
        // §114: the date view takes every row except burn rows;
        // recalled placeholders belong here (the day list shows
        // them as a recall note, never the original content).
        Category.DATE -> !entry.isBurn
        Category.MEDIA -> !entry.isRecalled && (entry.isImage || entry.isVideo)
        Category.FILES -> !entry.isRecalled &&
            (entry.isImage || entry.isVideo || entry.isVoice)
        Category.LINK -> !entry.isRecalled && entry.body != null &&
            containsLink(entry.body)
        Category.CARD -> !entry.isRecalled && entry.kind == TextEnvelope.KIND_CARD
        Category.LOCATION -> !entry.isRecalled && entry.kind == TextEnvelope.KIND_LOC
        Category.STICKER -> !entry.isRecalled && entry.isSticker
    }

    /** Entries of one category, newest first. */
    fun filter(entries: List<Entry>, category: Category): List<Entry> =
        entries.filter { inCategory(it, category) }
            .sortedWith(compareByDescending<Entry> { it.createdMs }.thenBy { it.id })

    /**
     * A link inside a text body (§149 F1): delegates to the single
     * source, [SearchLogic.containsUrl] — the old hand-rolled
     * scheme-or-www. check drifted from search's LINKS filter,
     * which only recognised http(s) URLs.
     */
    fun containsLink(body: String): Boolean = SearchLogic.containsUrl(body)

    /** Keyword hits over decrypted text bodies of this conversation, newest first. */
    fun search(entries: List<Entry>, rawQuery: String): List<Entry> {
        val query = rawQuery.trim()
        if (query.isEmpty()) return emptyList()
        return entries.filter { entry ->
            // §114: recalled rows carry no body, and the guard
            // pins the rule even if one ever gains one.
            !entry.isRecalled && entry.body != null &&
                SearchLogic.matches(entry.body, query)
        }.sortedWith(compareByDescending<Entry> { it.createdMs }.thenBy { it.id })
    }

    /** One calendar day that has messages, with its jump target. */
    data class DayBucket(
        val dayStartMs: Long,
        val count: Int,
        /** The day's earliest message — where a tap lands. */
        val firstMessageId: String
    )

    /**
     * Days with messages, newest day first. [DayBucket.firstMessageId]
     * is the earliest message of that day (the chat list is
     * oldest-first, so the jump lands at the day's start).
     *
     * §114: burn rows form no bucket — they leave no trace in
     * the date view. Recalled placeholders count: they are rows
     * in the timeline, and the day list shows them as a recall
     * note.
     */
    fun dayBuckets(entries: List<Entry>, zone: ZoneId): List<DayBucket> =
        entries.filter { !it.isBurn }.groupBy { entry ->
            Instant.ofEpochMilli(entry.createdMs).atZone(zone)
                .toLocalDate()
                .atStartOfDay(zone)
                .toInstant()
                .toEpochMilli()
        }.map { (dayStart, dayEntries) ->
            DayBucket(
                dayStartMs = dayStart,
                count = dayEntries.size,
                firstMessageId = dayEntries.minWithOrNull(
                    compareBy<Entry> { it.createdMs }.thenBy { it.id }
                )!!.id
            )
        }.sortedByDescending { it.dayStartMs }

    /**
     * §114: one day's rows for the day list, oldest first — the
     * order the chat itself shows them in. Burn rows are out
     * (same rule as [dayBuckets]); recalled placeholders stay.
     * Ties on the timestamp break on the id, the same tie-break
     * [dayBuckets] uses for a day's first message.
     */
    fun entriesOnDay(
        entries: List<Entry>,
        day: LocalDate,
        zone: ZoneId
    ): List<Entry> {
        val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val nextStart = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return entries.filter { entry ->
            !entry.isBurn && entry.createdMs in dayStart..<nextStart
        }.sortedWith(compareBy<Entry> { it.createdMs }.thenBy { it.id })
    }

    /**
     * §114: one month as a 6 × 7 calendar grid, weeks starting
     * on Sunday (the WeChat calendar's weekday header is
     * 日一二三四五六）. Cells outside the month are null. The
     * 1st lands at index `dayOfWeek.value % 7` (Sunday 0).
     */
    fun monthGrid(month: YearMonth): List<LocalDate?> {
        val first = month.atDay(1)
        val lead = first.dayOfWeek.value % 7
        val cells = ArrayList<LocalDate?>(42)
        repeat(lead) { cells.add(null) }
        for (day in 1..month.lengthOfMonth()) cells.add(month.atDay(day))
        while (cells.size < 42) cells.add(null)
        return cells
    }

    /**
     * §114: the months the calendar may flip through — from the
     * earliest month that holds a non-burn row to the current
     * month. Null when there is no non-burn row at all (the date
     * view then shows its empty state and never opens a
     * calendar). A future-dated earliest row clamps to the
     * current month so the range never runs backwards.
     */
    fun visibleMonthRange(
        entries: List<Entry>,
        zone: ZoneId,
        nowMs: Long
    ): Pair<YearMonth, YearMonth>? {
        val earliest = entries.filter { !it.isBurn }
            .minOfOrNull { it.createdMs } ?: return null
        val minMonth = YearMonth.from(
            Instant.ofEpochMilli(earliest).atZone(zone).toLocalDate()
        )
        val maxMonth = YearMonth.from(
            Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        )
        return if (minMonth > maxMonth) maxMonth to maxMonth else minMonth to maxMonth
    }
}
