package com.tuxunchat.android.data

/**
 * Pure text logic for the global search page (design card §9):
 * case-insensitive matching, keyword-highlight splitting and
 * context snippets for chat-record hits.
 */
object SearchLogic {

    /**
     * Result-type filter for the global search page (§102.1).
     * ALL is the grouped view; every other value shows one section
     * only. [labelRes] points at the chip/section label strings
     * (new keys live in strings_v2340.xml; ALL / CONTACTS /
     * FAVORITES reuse the §18.14 keys).
     */
    enum class SearchFilter(val labelRes: Int) {
        ALL(com.tuxunchat.android.R.string.search_filter_all),
        CONTACTS(com.tuxunchat.android.R.string.search_filter_contacts),
        MESSAGES(com.tuxunchat.android.R.string.search_filter_messages),
        IMAGES(com.tuxunchat.android.R.string.search_filter_images),
        FILES(com.tuxunchat.android.R.string.search_filter_files),
        LINKS(com.tuxunchat.android.R.string.search_filter_links),
        FAVORITES(com.tuxunchat.android.R.string.search_filter_favorites)
    }

    /**
     * URL detector for the LINKS type (§102.1): same shape as
     * VideoLinkLogic's inline pattern, kept here as the single
     * source so search and the link cards never drift apart.
     * §149 F1: a bare www. host counts too — the records page's
     * LINK category already listed them, while this regex did
     * not, so the two "链接" surfaces disagreed. The lookbehind
     * keeps a www. inside another word (awww.example.com) out.
     */
    val URL_REGEX = Regex("(?:https?://|(?<![\\p{L}\\p{N}_.])www\\.)[^\\s<>\"'）】」]+")

    /** True when [text] contains at least one http(s) URL or bare www. host. */
    fun containsUrl(text: String): Boolean = URL_REGEX.containsMatchIn(text)

    /**
     * Whether a decrypted row may become a search hit (§159 F1):
     * pats, call logs, share rows and edit rows are system / data
     * rows, never searchable text. Pats and burn / mute rows carry
     * an empty body and could never match anyway; a call-log body
     * is an English sub-kind word ("missed" / "ended") and a share
     * body is one of the "[屏幕共享]" summaries, so without this
     * gate a query for those words surfaced system rows as text
     * hits. The group loop and the history page already had the
     * gate; the 1:1 loop was missing it — one gate, both loops.
     */
    fun isSearchableRow(decoded: TextEnvelope.Decoded): Boolean =
        !decoded.isPat && !decoded.isCallLog &&
            !decoded.isShareRow && !decoded.isMsgEdit

    /**
     * True when the whole [text] is one URL on its own (§150 F2):
     * an http(s) URL or a bare www. host, nothing else. The
     * foreign-code card's "open" button uses this — containsUrl
     * would also match a URL embedded in a longer sentence, which
     * the card cannot open.
     */
    fun isSingleUrl(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        return URL_REGEX.find(trimmed)?.value == trimmed
    }

    /** Every http(s) URL or bare www. host in [text], in order. */
    fun extractUrls(text: String): List<String> =
        URL_REGEX.findAll(text).map { it.value }.toList()

    /**
     * Attachment kinds for the IMAGES / FILES types (§102.1). This
     * app has no document message type — attachments are image /
     * video / voice / sticker only — so FILES means video + voice
     * (the two non-image kinds on the chat-files page), and stickers
     * belong to no search type at all.
     */
    enum class AttachmentKind { IMAGE, VIDEO, VOICE }

    /**
     * Classifies an attachment row from its type predicates, or null
     * when the row is not a searchable attachment (sticker, or a
     * plain text row passed in by mistake).
     */
    fun attachmentKind(
        isImage: Boolean,
        isVoice: Boolean,
        isVideo: Boolean,
        isSticker: Boolean
    ): AttachmentKind? = when {
        isSticker -> null
        isVoice -> AttachmentKind.VOICE
        isVideo -> AttachmentKind.VIDEO
        isImage -> AttachmentKind.IMAGE
        else -> null
    }

    /** A run of text; [highlighted] runs are the matched keyword. */
    data class Segment(val text: String, val highlighted: Boolean)

    /**
     * Width normalization for comparisons (§56 F4): full-width ASCII
     * variants (U+FF01–FF5E) fold to their half-width forms and the
     * ideographic space (U+3000) folds to a plain space. The mapping
     * is strictly one char to one char, so the result always has the
     * same length as the input and indices found in the normalized
     * copy land exactly on the original text.
     */
    fun normalizeForSearch(text: String): String {
        val out = StringBuilder(text.length)
        for (c in text) {
            out.append(
                when {
                    c == '\u3000' -> ' '
                    c in '\uFF01'..'\uFF5E' -> (c.code - 0xFEE0).toChar()
                    else -> c
                }
            )
        }
        return out.toString()
    }

    fun matches(text: String, rawQuery: String): Boolean {
        val query = normalizeForSearch(rawQuery).trim()
        if (query.isEmpty()) return false
        return normalizeForSearch(text).contains(query, ignoreCase = true)
    }

    /**
     * Splits [text] into plain/highlighted segments around every
     * case-insensitive occurrence of [rawQuery]. No match (or a blank
     * query) yields a single plain segment with the whole text.
     * Occurrences are located in the width-normalized copy; because
     * normalization preserves length, the segments are sliced from
     * the ORIGINAL text, so what renders is what the user typed.
     */
    fun splitHighlight(text: String, rawQuery: String): List<Segment> {
        val query = normalizeForSearch(rawQuery).trim()
        if (query.isEmpty() || text.isEmpty()) return listOf(Segment(text, false))
        val haystack = normalizeForSearch(text)
        val out = mutableListOf<Segment>()
        var index = 0
        while (index < text.length) {
            val hit = haystack.indexOf(query, startIndex = index, ignoreCase = true)
            if (hit < 0) {
                out.add(Segment(text.substring(index), false))
                break
            }
            if (hit > index) out.add(Segment(text.substring(index, hit), false))
            out.add(Segment(text.substring(hit, hit + query.length), true))
            index = hit + query.length
        }
        return out.filter { it.text.isNotEmpty() }
    }

    /**
     * A short excerpt of [text] centred on the first match, with
     * ellipses where text was cut. Falls back to the head of the text
     * when there is no match. The match is located in the
     * width-normalized copy and sliced from the original (same
     * length, see [normalizeForSearch]).
     */
    fun makeSnippet(text: String, rawQuery: String, radius: Int = 24): String {
        val flat = text.replace('\n', ' ')
        val query = normalizeForSearch(rawQuery).trim()
        if (flat.length <= radius * 2 + query.length) return flat
        val hit = if (query.isEmpty()) -1 else normalizeForSearch(flat).indexOf(query, ignoreCase = true)
        if (hit < 0) return flat.take(radius * 2) + "…"
        val start = (hit - radius).coerceAtLeast(0)
        val end = (hit + query.length + radius).coerceAtMost(flat.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < flat.length) "…" else ""
        return prefix + flat.substring(start, end) + suffix
    }
}
