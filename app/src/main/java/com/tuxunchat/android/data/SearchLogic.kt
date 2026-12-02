package com.tuxunchat.android.data

/**
 * Pure text logic for the global search page (design card §9):
 * case-insensitive matching, keyword-highlight splitting and
 * context snippets for chat-record hits.
 */
object SearchLogic {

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
