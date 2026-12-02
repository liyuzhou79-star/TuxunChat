package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §55.3 F6/F7: code-point counting and the effectively-blank rule.
 * The zero-width literals are written as unicode escapes on
 * purpose — invisible characters must never hide in source.
 */
class TextLimitsTest {

    @Test
    fun codePointsCountEmojiOnce() {
        assertEquals(0, TextLimits.countCodePoints(""))
        assertEquals(3, TextLimits.countCodePoints("abc"))
        // 😀 is one code point but two UTF-16 units.
        assertEquals(1, TextLimits.countCodePoints("\uD83D\uDE00"))
        assertEquals(3, TextLimits.countCodePoints("a\uD83D\uDE00b"))
        // A ZWJ family sequence is several code points — the cap
        // counts them honestly, and F7 must not call it blank.
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals(5, TextLimits.countCodePoints(family))
    }

    @Test
    fun overLimitBoundary() {
        assertFalse(TextLimits.overLimit("x".repeat(4096), TextLimits.MESSAGE_MAX))
        assertTrue(TextLimits.overLimit("x".repeat(4097), TextLimits.MESSAGE_MAX))
        assertFalse(TextLimits.overLimit("", TextLimits.MESSAGE_MAX))
        // The cap is in code points: 4096 emoji fit, 4097 do not.
        assertFalse(
            TextLimits.overLimit(
                "\uD83D\uDE00".repeat(4096), TextLimits.MESSAGE_MAX
            )
        )
        assertTrue(
            TextLimits.overLimit(
                "\uD83D\uDE00".repeat(4097), TextLimits.MESSAGE_MAX
            )
        )
    }

    @Test
    fun effectivelyBlankTruthTable() {
        assertTrue(TextLimits.isEffectivelyBlank(""))
        assertTrue(TextLimits.isEffectivelyBlank("   \n\t "))
        // Pure zero-width runs: invisible, must count as blank.
        assertTrue(TextLimits.isEffectivelyBlank("\u200B"))
        assertTrue(TextLimits.isEffectivelyBlank("\u200B\u200C\u200D\uFEFF"))
        assertTrue(TextLimits.isEffectivelyBlank(" \u200B "))
        // Anything visible at all is not blank.
        assertFalse(TextLimits.isEffectivelyBlank("a"))
        assertFalse(TextLimits.isEffectivelyBlank("\u200Ba\u200B"))
        assertFalse(TextLimits.isEffectivelyBlank("\uD83D\uDE00"))
        // ZWJ inside an emoji sequence is not blank.
        assertFalse(
            TextLimits.isEffectivelyBlank(
                "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
            )
        )
    }

    @Test
    fun capsAreTheDesignCardValues() {
        assertEquals(4096, TextLimits.MESSAGE_MAX)
        assertEquals(2000, TextLimits.MOMENT_MAX)
        assertEquals(500, TextLimits.COMMENT_MAX)
    }
}
