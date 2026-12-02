package com.tuxunchat.android.util

/**
 * User-text limits and blank rules (design card §55.1/§55.3 F6/F7).
 *
 * Every user-typed text surface has a hard cap, counted in Unicode
 * code points (one emoji = one, however many UTF-16 units it takes).
 * Over-limit text is refused at the send/publish moment with a
 * plain-words message; the text and its draft stay untouched —
 * nothing is ever silently truncated and sent.
 *
 * [isEffectivelyBlank] closes the zero-width hole: U+200B/U+FEFF
 * and friends are not Unicode whitespace, so trim()/isNotBlank()
 * wave them through and the user could send an invisible "empty"
 * message (and the send pill would light up for it). A text is
 * effectively blank when nothing remains after dropping whitespace
 * and zero-width/format characters. The check only fires when
 * NOTHING else is there, so ZWJ emoji sequences (which legitimately
 * contain U+200D between visible emoji) are unaffected.
 */
object TextLimits {

    /** Chat message body cap (one-to-one, group, broadcast). */
    const val MESSAGE_MAX = 4096

    /** Moments post body cap. */
    const val MOMENT_MAX = 2000

    /** Moments comment cap. */
    const val COMMENT_MAX = 500

    /** Length in Unicode code points: a surrogate pair counts once. */
    fun countCodePoints(text: String): Int =
        text.codePointCount(0, text.length)

    fun overLimit(text: String, max: Int): Boolean =
        countCodePoints(text) > max

    private fun isZeroWidth(c: Char): Boolean =
        c == '\u200B' || c == '\u200C' || c == '\u200D' || c == '\uFEFF'

    /** True when [text] holds nothing a reader could ever see. */
    fun isEffectivelyBlank(text: String): Boolean =
        text.none { !it.isWhitespace() && !isZeroWidth(it) }
}
