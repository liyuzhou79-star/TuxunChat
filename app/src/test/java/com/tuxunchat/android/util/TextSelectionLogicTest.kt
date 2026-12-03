package com.tuxunchat.android.util

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * §108: link-expansion rules for message text selection.
 * The offsets below are hand-counted against the fixture text;
 * if the fixture changes, recount them — do not "fix" the
 * expectations to match a broken implementation.
 */
class TextSelectionLogicTest {

    // "看 https://example.com/a 和 http://b.co/x 吧"
    //  0: 看  1: space  2..22: "https://example.com/a"
    //  23: space  24: 和  25: space
    //  26..38: "http://b.co/x"  39: space  40: 吧
    private val twoLinks = "看 https://example.com/a 和 http://b.co/x 吧"

    @Test
    fun `long-press inside the first link selects the whole first link`() {
        val got = TextSelectionLogic.normalizeSelection(
            twoLinks, TextRange.Zero, TextRange(5, 10)
        )
        assertEquals(TextRange(2, 23), got)
    }

    @Test
    fun `long-press inside the second link selects the whole second link`() {
        val got = TextSelectionLogic.normalizeSelection(
            twoLinks, TextRange.Zero, TextRange(30, 33)
        )
        assertEquals(TextRange(26, 39), got)
    }

    @Test
    fun `trailing period stays inside the link by the search regex`() {
        // "看 https://example.com. 好": the regex keeps the ASCII
        // period, so the link is 2..21 and the selection is 2..22.
        val text = "看 https://example.com. 好"
        val got = TextSelectionLogic.normalizeSelection(
            text, TextRange.Zero, TextRange(5, 10)
        )
        assertEquals(TextRange(2, 22), got)
    }

    @Test
    fun `a disjoint previous selection still expands a fresh link press`() {
        // The previous range sits inside the second link; the new
        // press is inside the first — a fresh jump, so it expands.
        val got = TextSelectionLogic.normalizeSelection(
            twoLinks, TextRange(30, 33), TextRange(5, 10)
        )
        assertEquals(TextRange(2, 23), got)
    }

    @Test
    fun `a long-press on an already selected link keeps the whole link`() {
        // The previous range already covers the whole link; a
        // fresh word-sized press inside it must not shrink it.
        val got = TextSelectionLogic.normalizeSelection(
            twoLinks, TextRange(2, 23), TextRange(5, 10)
        )
        assertEquals(TextRange(2, 23), got)
    }

    @Test
    fun `a handle drag overlapping the previous range is left alone`() {
        val got = TextSelectionLogic.normalizeSelection(
            twoLinks, TextRange(2, 15), TextRange(2, 18)
        )
        assertEquals(TextRange(2, 18), got)
    }

    @Test
    fun `a selection crossing a link edge is left alone`() {
        val got = TextSelectionLogic.normalizeSelection(
            twoLinks, TextRange.Zero, TextRange(0, 10)
        )
        assertEquals(TextRange(0, 10), got)
    }

    @Test
    fun `a selection nowhere near a link is left alone`() {
        val got = TextSelectionLogic.normalizeSelection(
            twoLinks, TextRange.Zero, TextRange(24, 25)
        )
        assertEquals(TextRange(24, 25), got)
    }

    @Test
    fun `a collapsed selection is returned as-is`() {
        val got = TextSelectionLogic.normalizeSelection(
            twoLinks, TextRange.Zero, TextRange(5, 5)
        )
        assertEquals(TextRange(5, 5), got)
    }
}
