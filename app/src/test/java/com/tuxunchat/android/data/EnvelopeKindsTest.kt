package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The v2 envelope's newer kinds (§17.6 / §18.11 / §18.16): pat,
 * contact card, location and call log must round-trip through
 * encode/decode, and plain text must stay exactly what it was.
 */
class EnvelopeKindsTest {

    @Test
    fun patRoundTrips() {
        val encoded = TextEnvelope.encodePat("小明", "小红", "user-2")
        val decoded = TextEnvelope.decode(encoded)
        assertTrue(decoded.isPat)
        assertEquals("小明", decoded.patFrom)
        assertEquals("小红", decoded.patTo)
        assertEquals("user-2", decoded.patTargetId)
        assertFalse(decoded.isCard)
        assertFalse(decoded.isLoc)
        assertFalse(decoded.isCallLog)
    }

    @Test
    fun muteSetRoundTrips() {
        val decoded = TextEnvelope.decode(TextEnvelope.encodeMuteSet("小红"))
        assertTrue(decoded.isMuteNotice)
        assertEquals("muteset", decoded.kind)
        assertEquals("小红", decoded.muteTarget)
        assertFalse(decoded.isBurnSet)
    }

    @Test
    fun muteLiftRoundTrips() {
        val decoded = TextEnvelope.decode(TextEnvelope.encodeMuteLift("小红"))
        assertTrue(decoded.isMuteNotice)
        assertEquals("mutelift", decoded.kind)
        assertEquals("小红", decoded.muteTarget)
        assertFalse(decoded.isBurnSet)
    }

    @Test
    fun botJoinRoundTrips() {
        // §172.3: the bot-join system line carries the bot
        // name snapshot in bn and nothing else.
        val encoded = TextEnvelope.encodeBotJoin("鲸鲸助手")
        assertTrue(encoded.contains("\"bn\":\"鲸鲸助手\""))
        val decoded = TextEnvelope.decode(encoded)
        assertTrue(decoded.isBotJoin)
        assertEquals("botjoin", decoded.kind)
        assertEquals("鲸鲸助手", decoded.botName)
        assertEquals("", decoded.body)
        assertFalse(decoded.isMuteNotice)
        assertFalse(decoded.isPlainText)
    }

    @Test
    fun botJoinBlankNameStillDecodes() {
        val decoded = TextEnvelope.decode(TextEnvelope.encodeBotJoin(""))
        assertTrue(decoded.isBotJoin)
        assertEquals("", decoded.botName)
    }

    @Test
    fun unknownKindDegradesWithoutCrashing() {
        // §172.3: an old build meeting a kind it does not know
        // keeps the envelope (kind + body), never crashes.
        val decoded = TextEnvelope.decode(
            "env2:{\"b\":\"\",\"k\":\"futurekind\",\"bn\":\"x\"}"
        )
        assertEquals("futurekind", decoded.kind)
        assertFalse(decoded.isBotJoin)
        assertFalse(decoded.isPlainText)
    }

    @Test
    fun contactCardRoundTrips() {
        val card = ContactCard(
            userId = "user-9",
            name = "阿华",
            username = "ahua",
            avatarPath = "user-9/avatar.jpg"
        )
        val decoded = TextEnvelope.decode(TextEnvelope.encodeCard(card))
        assertTrue(decoded.isCard)
        assertEquals(card, decoded.card)
    }

    @Test
    fun locationRoundTrips() {
        val location = LocationData(
            lat = 31.2304,
            lng = 121.4737,
            address = "上海市黄浦区"
        )
        val decoded = TextEnvelope.decode(TextEnvelope.encodeLocation(location))
        assertTrue(decoded.isLoc)
        assertEquals(location, decoded.location)
    }

    @Test
    fun callLogRoundTrips() {
        val decoded = TextEnvelope.decode(
            TextEnvelope.encodeCallLog("ended", 125)
        )
        assertTrue(decoded.isCallLog)
        assertEquals("ended", decoded.body)
        assertEquals(125, decoded.callDurationSec)

        val missed = TextEnvelope.decode(
            TextEnvelope.encodeCallLog("missed", 0)
        )
        assertTrue(missed.isCallLog)
        assertEquals("missed", missed.body)
        assertEquals(0, missed.callDurationSec)
    }

    @Test
    fun mentionsRoundTrip() {
        val encoded = TextEnvelope.encode(
            "出来玩 @阿华",
            mentions = listOf("user-9")
        )
        val decoded = TextEnvelope.decode(encoded)
        assertEquals(listOf("user-9"), decoded.mentions)
        assertEquals("出来玩 @阿华", decoded.body)
        assertNull(decoded.patFrom)
    }

    @Test
    fun recallHasNoTimeWindow() {
        // §59.15 (v2.3.0): the owner removed the old two-minute
        // window — any own, not-yet-recalled message may be
        // recalled at any age.
        val sent = 1_000_000L
        val yearMs = 365L * 24 * 60 * 60 * 1000
        assertTrue(RecallLogic.canRecall(true, sent, null, sent))
        assertTrue(RecallLogic.canRecall(true, sent, null, sent + yearMs))
        assertFalse(RecallLogic.canRecall(false, sent, null, sent))
        assertFalse(RecallLogic.canRecall(true, sent, "2026-12-01T00:00:00Z", sent))
        assertFalse(RecallLogic.canRecall(true, 0L, null, sent))
    }

    @Test
    fun mentionSegmentsHighlightOnlyWholeNames() {
        val segments = MentionLogic.segments(
            "hi @阿华 和 @阿华同学 好",
            listOf("阿华", "阿华同学")
        )
        val highlighted = segments.filter { it.mention }.map { it.text }
        assertEquals(listOf("@阿华", "@阿华同学"), highlighted)
        // Reassembling the segments reproduces the body exactly.
        assertEquals(
            "hi @阿华 和 @阿华同学 好",
            segments.joinToString("") { it.text }
        )
    }

    @Test
    fun mentionSegmentsIgnorePartialMatches() {
        val segments = MentionLogic.segments("@阿华x 在吗", listOf("阿华"))
        assertTrue(segments.none { it.mention })
    }
}
