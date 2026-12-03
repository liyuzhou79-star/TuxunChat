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

    // ---- §76.5: the pat verb rides the same envelope ----

    @Test
    fun patVerb_roundtrip_andLegacyHasNone() {
        val encoded = TextEnvelope.encodePat(
            "阿明", "阿龙", "user-2", suffix = "肩膀", verb = "hug"
        )
        val decoded = TextEnvelope.decode(encoded)
        assertTrue(decoded.isPat)
        assertEquals("hug", decoded.patVerb)
        assertEquals("肩膀", decoded.patSuffix)
        // A pre-2.3.19 pat has no verb key: null, and the renderers
        // fall back to the original 拍了拍 wording (§76.5).
        val legacy = TextEnvelope.PREFIX +
            """{"b":"","k":"pat","pf":"阿明","pt":"阿龙","pu":"user-2","ps":"肩膀"}"""
        assertEquals(null, TextEnvelope.decode(legacy).patVerb)
    }

    // ---- §76.3/§76.4: poll & chain payloads ----

    @Test
    fun pollHeader_roundtrip() {
        val encoded = TextEnvelope.encodePoll(
            question = "周末去哪",
            pollId = "p-1",
            options = listOf("爬山", "看电影"),
            multi = true,
            expiresMs = 1_700_000_000_000L
        )
        val decoded = TextEnvelope.decode(encoded)
        assertTrue(decoded.isPoll)
        assertFalse(decoded.isGroupDataRow)
        assertEquals("周末去哪", decoded.body)
        assertEquals("p-1", decoded.pollId)
        assertEquals(listOf("爬山", "看电影"), decoded.pollOptions)
        assertTrue(decoded.pollMulti)
        assertEquals(1_700_000_000_000L, decoded.pollExpiresMs)
    }

    @Test
    fun pollVoteAndClose_areDataRows() {
        val vote = TextEnvelope.decode(
            TextEnvelope.encodePollVote("p-1", listOf(0, 2))
        )
        assertTrue(vote.isPollVote)
        assertTrue(vote.isGroupDataRow)
        assertEquals(listOf(0, 2), vote.voteSelections)
        val close = TextEnvelope.decode(TextEnvelope.encodePollClose("p-1"))
        assertTrue(close.isPollClose)
        assertTrue(close.isGroupDataRow)
    }

    @Test
    fun chainHeaderAndJoin_roundtrip() {
        val header = TextEnvelope.decode(
            TextEnvelope.encodeChain("聚餐报名", "c-1", "名字 - 人数")
        )
        assertTrue(header.isChain)
        assertFalse(header.isGroupDataRow)
        assertEquals("聚餐报名", header.body)
        assertEquals("名字 - 人数", header.chainFormat)
        val join = TextEnvelope.decode(
            TextEnvelope.encodeChainJoin("c-1", "阿明 - 2")
        )
        assertTrue(join.isChainJoin)
        assertTrue(join.isGroupDataRow)
        assertEquals("阿明 - 2", join.body)
        assertEquals("c-1", join.chainId)
    }

    @Test
    fun chainDescription_roundtrip() {
        val header = TextEnvelope.decode(
            TextEnvelope.encodeChain(
                "聚餐报名", "c-1", "名字 - 人数", "周六晚上七点，老地方见"
            )
        )
        assertTrue(header.isChain)
        assertEquals("周六晚上七点，老地方见", header.chainDesc)
    }

    @Test
    fun chainDescription_blankIsNone() {
        val blank = TextEnvelope.decode(
            TextEnvelope.encodeChain("聚餐报名", "c-1", null, "   ")
        )
        assertEquals(null, blank.chainDesc)
    }

    @Test
    fun chainLeaveAndClose_areDataRows() {
        val leave = TextEnvelope.decode(
            TextEnvelope.encodeChainLeave("c-1")
        )
        assertTrue(leave.isChainLeave)
        assertTrue(leave.isGroupDataRow)
        assertEquals("c-1", leave.chainId)
        val close = TextEnvelope.decode(
            TextEnvelope.encodeChainClose("c-1")
        )
        assertTrue(close.isChainClose)
        assertTrue(close.isGroupDataRow)
        assertEquals("c-1", close.chainId)
    }

    @Test
    fun mergeForward_roundtrip() {
        // §112.1: a four-item record (text + image + voice +
        // video) plus the source name survives the wire.
        val items = listOf(
            MergeItem(
                type = MergeForwardLogic.ITEM_TEXT,
                senderName = "小明",
                sentMs = 1000L,
                body = "你好"
            ),
            MergeItem(
                type = MergeForwardLogic.ITEM_IMAGE,
                senderName = "阿华",
                sentMs = 2000L,
                pointer = "img2:nonce:key:path"
            ),
            MergeItem(
                type = MergeForwardLogic.ITEM_VOICE,
                senderName = "小明",
                sentMs = 3000L,
                pointer = "aud2:nonce:key:path",
                durationSec = 12
            ),
            MergeItem(
                type = MergeForwardLogic.ITEM_VIDEO,
                senderName = "阿华",
                sentMs = 4000L,
                pointer = "vid2:nonce:key:path",
                durationSec = 45
            )
        )
        val decoded = TextEnvelope.decode(
            TextEnvelope.encodeMergeForward(items, "阿华")
        )
        assertTrue(decoded.isMergeForward)
        assertEquals(TextEnvelope.MERGE_SUMMARY, decoded.body)
        assertEquals("阿华", decoded.mergeSourceName)
        assertEquals(items, decoded.mergeItems)
    }

    @Test
    fun mergeForward_emptyItemsNotRecognised() {
        // §112.1: a kind with no items is a damaged envelope, not
        // a record — it renders as plain text, never as a card.
        val decoded = TextEnvelope.decode(
            TextEnvelope.encodeMergeForward(emptyList(), "阿华")
        )
        assertEquals(TextEnvelope.MERGE_SUMMARY, decoded.body)
        assertFalse(decoded.isMergeForward)
    }

    @Test
    fun mergeForward_previewSummaryReturnsTitle() {
        // §112.1: the list / search preview of a record is its
        // title only — the inner items never leak into a summary.
        val decoded = TextEnvelope.decode(
            TextEnvelope.encodeMergeForward(
                listOf(
                    MergeItem(
                        type = MergeForwardLogic.ITEM_TEXT,
                        senderName = "小明",
                        sentMs = 1000L,
                        body = "秘密正文"
                    )
                ),
                null
            )
        )
        assertEquals(
            TextEnvelope.MERGE_SUMMARY,
            decoded.previewSummary("")
        )
        assertFalse(decoded.previewSummary("").contains("秘密正文"))
    }

    @Test
    fun msgEdit_roundtrip() {
        // §113.1: an edit row carries the target id under "ei"
        // and the new text as its body; the fold can find it.
        val encoded = TextEnvelope.encodeMsgEdit("msg-1", "改好了")
        val decoded = TextEnvelope.decode(encoded)
        assertTrue(decoded.isMsgEdit)
        assertEquals("msg-1", decoded.editTargetId)
        assertEquals("改好了", decoded.body)
        // The group data-row gate counts edit rows, so the group
        // timeline, history and search all skip them (§113.1).
        assertTrue(decoded.isGroupDataRow)
    }

    @Test
    fun msgEdit_emptyTargetIdNotRecognised() {
        // §113.1: a kind with no target id is a damaged envelope,
        // not an edit — it renders as plain text and folds onto
        // nothing.
        val wire = TextEnvelope.PREFIX +
            """{"b":"改好了","k":"msgedit","ei":""}"""
        val decoded = TextEnvelope.decode(wire)
        assertEquals("改好了", decoded.body)
        assertFalse(decoded.isMsgEdit)
    }

    @Test
    fun msgEdit_previewSummaryReturnsNewText() {
        // §113.1: the list preview of an edit row is its new text
        // — that is what makes the conversation-list preview follow
        // an edit with no extra code (the edit row is always the
        // newest row of the conversation).
        val decoded = TextEnvelope.decode(
            TextEnvelope.encodeMsgEdit("msg-1", "改好了")
        )
        assertEquals("改好了", decoded.previewSummary(""))
    }

    @Test
    fun pollPayload_decodesOnOldShapeUnknownKeysIgnored() {
        // An envelope carrying keys this build does not know must
        // still decode (env2 ignores unknown keys) — the property
        // that lets new kinds ship without breaking old installs.
        val wire = TextEnvelope.PREFIX +
            """{"b":"问题","k":"poll","pi":"p-9","po":["甲","乙"],"zz":"未来字段"}"""
        val decoded = TextEnvelope.decode(wire)
        assertTrue(decoded.isPoll)
        assertEquals(listOf("甲", "乙"), decoded.pollOptions)
    }
}
