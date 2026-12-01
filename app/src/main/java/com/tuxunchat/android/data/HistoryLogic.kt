package com.tuxunchat.android.data

import java.time.Instant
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
        val body: String? = null
    )

    fun inCategory(entry: Entry, category: Category): Boolean = when (category) {
        Category.DATE -> true
        Category.MEDIA -> entry.isImage || entry.isVideo
        Category.FILES -> entry.isImage || entry.isVideo || entry.isVoice
        Category.LINK -> entry.body != null && containsLink(entry.body)
        Category.CARD -> entry.kind == TextEnvelope.KIND_CARD
        Category.LOCATION -> entry.kind == TextEnvelope.KIND_LOC
        Category.STICKER -> entry.isSticker
    }

    /** Entries of one category, newest first. */
    fun filter(entries: List<Entry>, category: Category): List<Entry> =
        entries.filter { inCategory(it, category) }
            .sortedWith(compareByDescending<Entry> { it.createdMs }.thenBy { it.id })

    /** A link inside a text body: a scheme URL or a bare www. host. */
    fun containsLink(body: String): Boolean =
        body.contains("http://") || body.contains("https://") ||
            body.contains("www.")

    /** Keyword hits over decrypted text bodies of this conversation, newest first. */
    fun search(entries: List<Entry>, rawQuery: String): List<Entry> {
        val query = rawQuery.trim()
        if (query.isEmpty()) return emptyList()
        return entries.filter { entry ->
            entry.body != null && SearchLogic.matches(entry.body, query)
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
     */
    fun dayBuckets(entries: List<Entry>, zone: ZoneId): List<DayBucket> =
        entries.groupBy { entry ->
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
}
