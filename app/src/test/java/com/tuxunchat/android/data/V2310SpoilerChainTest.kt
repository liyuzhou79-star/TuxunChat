package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §67 (v2.3.10): the spoiler chain, pinned end to end at the
 * envelope level.
 *
 * Item 2 of the owner's report ("spoiler toggled off, message
 * still won't send") had no defect in the send chain — these
 * tests pin the facts: ranges on encode and survive; ranges off
 * produce the BARE body, byte-identical to a message that never
 * had spoiler on, and decode back to no ranges. The failure the
 * owner saw was the status publish (a server privilege gap),
 * whose symptom does not depend on the toggle.
 *
 * Item 3 pins the display side: every summary a surface outside
 * the conversation can show is the mask, never the body.
 */
class V2310SpoilerChainTest {

    @Test
    fun toggleOnThenOff_sendsBareBody() {
        // The composer snapshots ranges at send time; with the
        // toggle off the snapshot is empty, and encode must fall
        // back to the bare body — no envelope, no residue.
        val sent = TextEnvelope.encode(
            "hello world",
            spoilerRanges = emptyList()
        )
        assertEquals("hello world", sent)
        assertFalse(sent.startsWith(TextEnvelope.PREFIX))
        val decoded = TextEnvelope.decode(sent)
        assertEquals("hello world", decoded.body)
        assertTrue(decoded.spoilerRanges.isEmpty())
        assertFalse(decoded.hasSpoiler)
    }

    @Test
    fun toggleOn_rangesRoundTrip() {
        val ranges = listOf(6..10)
        val sent = TextEnvelope.encode("hello world", spoilerRanges = ranges)
        assertTrue(sent.startsWith(TextEnvelope.PREFIX))
        val decoded = TextEnvelope.decode(sent)
        assertEquals("hello world", decoded.body)
        assertEquals(ranges, decoded.spoilerRanges)
        assertTrue(decoded.hasSpoiler)
    }

    @Test
    fun previewSummary_masksSpoilerBody() {
        val decoded = TextEnvelope.Decoded(
            body = "the secret ending",
            spoilerRanges = listOf(0..16)
        )
        assertEquals("MASK", decoded.previewSummary("MASK"))
        // A plain message summarizes to its folded body as before.
        val plain = TextEnvelope.Decoded(body = "hello world")
        assertEquals("hello world", plain.previewSummary("MASK"))
    }

    @Test
    fun quoteSummary_masksSpoilerBody() {
        // Str is uninitialised under unit tests, so summarize
        // falls back to the SPOILER_SUMMARY constant.
        assertEquals(
            TextEnvelope.SPOILER_SUMMARY,
            TextEnvelope.summarize(
                isVoice = false,
                isImage = false,
                textBody = "the secret ending",
                hasSpoiler = true
            )
        )
        assertEquals(
            "hello world",
            TextEnvelope.summarize(
                isVoice = false,
                isImage = false,
                textBody = "hello world",
                hasSpoiler = false
            )
        )
    }

    @Test
    fun rangeList_roundTripsAndDropsGarbage() {
        val ranges = listOf(0..3, 6..10, 12..12)
        val flat = TextEnvelope.encodeRangeList(ranges)
        assertEquals("0-3,6-10,12-12", flat)
        assertEquals(ranges, TextEnvelope.parseRangeList(flat))
        assertEquals(emptyList<IntRange>(), TextEnvelope.parseRangeList(""))
        assertEquals(emptyList<IntRange>(), TextEnvelope.parseRangeList(null))
        assertEquals(
            listOf(1..2),
            TextEnvelope.parseRangeList("junk,1-2,9-4,-1-3")
        )
    }
}
