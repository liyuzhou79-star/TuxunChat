package com.tuxunchat.android.util

import androidx.compose.ui.text.TextRange
import com.tuxunchat.android.data.SearchLogic

/**
 * Pure rules for message text selection (§108).
 *
 * The field itself (a read-only BasicTextField) does the word
 * selection on long-press and the handle dragging; this object
 * only corrects one thing the framework cannot know: a long-press
 * that lands inside a link must select the whole link, not the
 * word under the finger. Handle drags must never be corrected —
 * the user is already steering, and expanding mid-drag would
 * fight them.
 */
object TextSelectionLogic {

    /** Every http(s) URL range in [text], in order — the same regex as search (§102). */
    fun urlRanges(text: String): List<IntRange> =
        SearchLogic.URL_REGEX.findAll(text).map { it.range }.toList()

    /**
     * Normalizes a fresh selection [next] reported by the field,
     * given the selection [previous] it replaces.
     *
     * - [next] collapsed (a tap that put down a cursor): returned as-is.
     * - [next] fully inside a URL and [previous] already holds that
     *   whole URL: [previous] is kept, so a fresh long-press on an
     *   already-selected link never shrinks it back to one word.
     * - [next] fully inside a URL and [previous] overlaps it: a
     *   handle drag (drag steps always overlap), returned as-is.
     * - [next] fully inside a URL and [previous] is collapsed or
     *   disjoint from it: a fresh long-press jump, expanded to the
     *   whole URL.
     * - Anything else (selection crossing a URL edge, selection
     *   nowhere near a URL): returned as-is.
     */
    fun normalizeSelection(text: String, previous: TextRange, next: TextRange): TextRange {
        if (next.collapsed) return next
        val start = minOf(next.start, next.end)
        val end = maxOf(next.start, next.end)
        val url = urlRanges(text).firstOrNull { start in it && end - 1 in it } ?: return next
        val prevStart = minOf(previous.start, previous.end)
        val prevEnd = maxOf(previous.start, previous.end)
        if (prevStart <= url.first && prevEnd >= url.last + 1) {
            return TextRange(prevStart, prevEnd)
        }
        if (!previous.collapsed && prevStart < end && start < prevEnd) return next
        return TextRange(url.first, url.last + 1)
    }
}
