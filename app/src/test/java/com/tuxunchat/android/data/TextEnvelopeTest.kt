package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextEnvelopeTest {

    @Test
    fun plainText_passesThroughUnchanged() {
        // v1 behaviour: no quote, no forward flag -> bare body, so old
        // versions and every existing code path see the same string.
        assertEquals("你好", TextEnvelope.encode("你好"))
        val decoded = TextEnvelope.decode("你好")
        assertEquals("你好", decoded.body)
        assertNull(decoded.quote)
        assertFalse(decoded.forwarded)
    }

    @Test
    fun quote_roundtrip() {
        val quote = QuoteData(
            messageId = "msg-1",
            senderName = "小明",
            summary = "明天见"
        )
        val encoded = TextEnvelope.encode("好的，明天见", quote = quote)
        assertTrue(encoded.startsWith("env2:"))
        val decoded = TextEnvelope.decode(encoded)
        assertEquals("好的，明天见", decoded.body)
        assertEquals(quote, decoded.quote)
        assertFalse(decoded.forwarded)
    }

    @Test
    fun forwarded_roundtrip() {
        val encoded = TextEnvelope.encode("转给你", forwarded = true)
        val decoded = TextEnvelope.decode(encoded)
        assertEquals("转给你", decoded.body)
        assertTrue(decoded.forwarded)
        assertNull(decoded.quote)
    }

    @Test
    fun quoteAndForwarded_together() {
        val quote = QuoteData("m9", "阿华", "[图片]")
        val decoded = TextEnvelope.decode(
            TextEnvelope.encode("看这个", quote = quote, forwarded = true)
        )
        assertEquals("看这个", decoded.body)
        assertEquals(quote, decoded.quote)
        assertTrue(decoded.forwarded)
    }

    @Test
    fun brokenEnvelope_fallsBackToWholeString() {
        val garbage = "env2:{not json at all"
        val decoded = TextEnvelope.decode(garbage)
        assertEquals(garbage, decoded.body)
        assertNull(decoded.quote)
        assertFalse(decoded.forwarded)
    }

    @Test
    fun emptyBodyWithQuote_stillEncodes() {
        val quote = QuoteData("m1", "我", "第一句")
        val decoded = TextEnvelope.decode(TextEnvelope.encode("", quote = quote))
        assertEquals("", decoded.body)
        assertEquals(quote, decoded.quote)
    }

    @Test
    fun summarize_collapsesWhitespaceAndNewlines() {
        assertEquals(
            "第一行 第二行 第三行",
            TextEnvelope.summarizeText("第一行\n  第二行\r\n第三行")
        )
    }

    @Test
    fun summarize_truncatesAtSixtyChars() {
        val long = "字".repeat(100)
        val summary = TextEnvelope.summarizeText(long)
        assertEquals(61, summary.length)
        assertTrue(summary.endsWith("…"))
    }

    @Test
    fun summarize_shortTextUnchanged() {
        assertEquals("短句", TextEnvelope.summarizeText("短句"))
    }

    @Test
    fun summarize_kindLabelsFallBackToLegacyConstantsWithoutResources() {
        // §35.1: unit tests run without Android resources, so
        // Str.get returns "" and the historic constants must come
        // through verbatim — Chinese-locale behaviour (and every
        // snapshot written before this change) is byte-identical.
        assertEquals(
            "[图片]",
            TextEnvelope.summarize(isVoice = false, isImage = true, textBody = null)
        )
        assertEquals(
            "[语音]",
            TextEnvelope.summarize(isVoice = true, isImage = false, textBody = null)
        )
        assertEquals(
            "[视频]",
            TextEnvelope.summarize(
                isVoice = false, isImage = false, textBody = null, isVideo = true
            )
        )
        assertEquals(
            "这条消息解不开",
            TextEnvelope.summarize(isVoice = false, isImage = false, textBody = null)
        )
        assertEquals(
            TextEnvelope.UNDECRYPTABLE_SUMMARY,
            TextEnvelope.summarize(isVoice = false, isImage = false, textBody = null)
        )
        assertEquals(
            "正文",
            TextEnvelope.summarize(isVoice = false, isImage = false, textBody = "正文")
        )
    }

    @Test
    fun quoteSummarySnapshotIsOpaqueToDecode() {
        // A summary written by a sender in another language is a
        // snapshot: decode must carry it verbatim, never rewrite
        // it into the reader's language (§35.1).
        val quote = QuoteData("m10", "Alice", "[Image]")
        val decoded = TextEnvelope.decode(TextEnvelope.encode("look", quote = quote))
        assertEquals("[Image]", decoded.quote?.summary)
        assertEquals("Alice", decoded.quote?.senderName)
    }

    @Test
    fun pat_suffixRoundtrips() {
        val wire = TextEnvelope.encodePat("阿明", "阿龙", "user-2", "的手机")
        val decoded = TextEnvelope.decode(wire)
        assertTrue(decoded.isPat)
        assertEquals("阿明", decoded.patFrom)
        assertEquals("阿龙", decoded.patTo)
        assertEquals("user-2", decoded.patTargetId)
        assertEquals("的手机", decoded.patSuffix)
    }

    @Test
    fun pat_withoutSuffixStaysPlain() {
        val wire = TextEnvelope.encodePat("阿明", "阿龙", "user-2")
        val decoded = TextEnvelope.decode(wire)
        assertTrue(decoded.isPat)
        assertEquals(null, decoded.patSuffix)
        // A blank suffix is dropped at encode time, never snapshotted.
        val blank = TextEnvelope.decode(
            TextEnvelope.encodePat("阿明", "阿龙", "user-2", "   ")
        )
        assertEquals(null, blank.patSuffix)
    }

    @Test
    fun liveQuote_dropsRecalledTarget() {
        // §55.3 F3: quoted, then recalled before sending — the
        // quote must not re-publish the recalled summary.
        val quote = QuoteData(
            messageId = "msg-1",
            senderName = "小明",
            summary = "明天见"
        )
        assertNull(TextEnvelope.liveQuote(quote, targetRecalled = true))
    }

    @Test
    fun liveQuote_keepsLiveTarget() {
        val quote = QuoteData(
            messageId = "msg-1",
            senderName = "小明",
            summary = "明天见"
        )
        assertEquals(quote, TextEnvelope.liveQuote(quote, targetRecalled = false))
        assertNull(TextEnvelope.liveQuote(null, targetRecalled = false))
        assertNull(TextEnvelope.liveQuote(null, targetRecalled = true))
    }

    @Test
    fun pat_legacyWireWithoutSuffixFieldDecodes() {
        // Envelopes written before §29.3 have no "ps" key at all.
        val legacy = TextEnvelope.PREFIX +
            """{"b":"","k":"pat","pf":"阿明","pt":"阿龙","pu":"user-2"}"""
        val decoded = TextEnvelope.decode(legacy)
        assertTrue(decoded.isPat)
        assertEquals(null, decoded.patSuffix)
    }
}
