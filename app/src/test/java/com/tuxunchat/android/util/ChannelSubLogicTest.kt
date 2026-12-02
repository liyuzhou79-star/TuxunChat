package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §59.25: channel subscriptions — input classification, channel
 * page extraction, RSS parsing, refresh throttle, storage caps
 * and the feed merge. The merge table is the contract the feed
 * page renders by: a shared copy always wins over a subscription
 * copy of the same video, and nothing ever appears twice.
 */
class ChannelSubLogicTest {

    private val uc = "UC" + "a".repeat(22)

    // ---------------- input parsing ----------------

    @Test
    fun bareIdAndChannelLinksAreDirect() {
        assertEquals(
            ChannelSubLogic.ChannelInput.Direct(uc),
            ChannelSubLogic.parseChannelInput(uc)
        )
        assertEquals(
            ChannelSubLogic.ChannelInput.Direct(uc),
            ChannelSubLogic.parseChannelInput("https://www.youtube.com/channel/$uc")
        )
        assertEquals(
            ChannelSubLogic.ChannelInput.Direct(uc),
            ChannelSubLogic.parseChannelInput("https://www.youtube.com/channel/$uc/videos")
        )
    }

    @Test
    fun handlesAndLegacyPathsResolve() {
        assertEquals(
            ChannelSubLogic.ChannelInput.Resolve("https://www.youtube.com/@SomeChannel"),
            ChannelSubLogic.parseChannelInput("https://www.youtube.com/@SomeChannel")
        )
        assertEquals(
            ChannelSubLogic.ChannelInput.Resolve("https://www.youtube.com/@SomeChannel"),
            ChannelSubLogic.parseChannelInput("@SomeChannel")
        )
        assertEquals(
            ChannelSubLogic.ChannelInput.Resolve("https://www.youtube.com/c/OldName"),
            ChannelSubLogic.parseChannelInput("https://www.youtube.com/c/OldName")
        )
        assertEquals(
            ChannelSubLogic.ChannelInput.Resolve("https://www.youtube.com/user/OldUser"),
            ChannelSubLogic.parseChannelInput("https://www.youtube.com/user/OldUser")
        )
    }

    @Test
    fun nonChannelInputIsInvalid() {
        val invalid = listOf(
            "",
            "   ",
            "hello",
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ",
            "https://www.bilibili.com/video/BV1xx411c7mD",
            "@ab",
            "https://example.com/@SomeChannel"
        )
        for (raw in invalid) {
            assertEquals(
                "expected Invalid for: $raw",
                ChannelSubLogic.ChannelInput.Invalid,
                ChannelSubLogic.parseChannelInput(raw)
            )
        }
    }

    // ---------------- page extraction ----------------

    @Test
    fun channelIdComesOutOfPageHtml() {
        val withVar = """{"channelId":"$uc","isOwnerViewing":false}"""
        assertEquals(uc, ChannelSubLogic.extractChannelId(withVar))
        val withCanonical =
            """<link rel="canonical" href="https://www.youtube.com/channel/$uc">"""
        assertEquals(uc, ChannelSubLogic.extractChannelId(withCanonical))
        assertNull(ChannelSubLogic.extractChannelId("<html>nothing here</html>"))
    }

    @Test
    fun avatarComesOutOfPageHtml() {
        val html = """{"avatar":{"thumbnails":[{"url":"https://yt3.googleusercontent.com/abc123","width":88}]}}"""
        assertEquals(
            "https://yt3.googleusercontent.com/abc123",
            ChannelSubLogic.extractAvatarUrl(html)
        )
        assertNull(ChannelSubLogic.extractAvatarUrl("<html>no avatar</html>"))
    }

    // ---------------- RSS parsing ----------------

    private val sampleFeed = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns="http://www.w3.org/2005/Atom">
         <id>yt:channel:$uc</id>
         <title>Test Channel</title>
         <author><name>Test Channel</name></author>
         <entry>
          <yt:videoId>abcdefghijk</yt:videoId>
          <title>First &amp; Video</title>
          <published>2026-01-02T03:04:05+00:00</published>
         </entry>
         <entry>
          <yt:videoId>lmnopqrstuv</yt:videoId>
          <title>Second</title>
          <published>2026-01-01T00:00:00+00:00</published>
         </entry>
         <entry>
          <title>No id, must be skipped</title>
          <published>2026-01-03T00:00:00+00:00</published>
         </entry>
        </feed>
    """.trimIndent()

    @Test
    fun feedParsesNameAndEntries() {
        val parsed = ChannelSubLogic.parseFeed(sampleFeed)
        assertEquals("Test Channel", parsed.channelName)
        assertEquals(2, parsed.entries.size)
        assertEquals("abcdefghijk", parsed.entries[0].videoId)
        assertEquals("First & Video", parsed.entries[0].title)
        // 2026-01-02T03:04:05Z in epoch millis.
        assertEquals(1767323045000L, parsed.entries[0].publishedMs)
        assertEquals(1767225600000L, parsed.entries[1].publishedMs)
    }

    @Test
    fun malformedFeedDegradesToEmpty() {
        val parsed = ChannelSubLogic.parseFeed("this is not xml at all")
        assertEquals("", parsed.channelName)
        assertTrue(parsed.entries.isEmpty())
    }

    @Test
    fun feedUrlShape() {
        assertEquals(
            "https://www.youtube.com/feeds/videos.xml?channel_id=$uc",
            ChannelSubLogic.feedUrl(uc)
        )
    }

    // ---------------- throttle ----------------

    @Test
    fun autoRefreshThrottle() {
        val now = 10_000_000_000L
        assertTrue(ChannelSubLogic.shouldAutoRefresh(0L, now))
        assertTrue(
            ChannelSubLogic.shouldAutoRefresh(
                now - ChannelSubLogic.REFRESH_MIN_INTERVAL_MS, now
            )
        )
        assertTrue(
            !ChannelSubLogic.shouldAutoRefresh(
                now - ChannelSubLogic.REFRESH_MIN_INTERVAL_MS + 1, now
            )
        )
    }

    // ---------------- caps ----------------

    @Test
    fun perChannelCapKeepsNewest() {
        // 20 items of one channel, publishedMs = index.
        val items = (0 until 20).map { "chan" to it.toLong() }
        val keep = ChannelSubLogic.cappedKeepIndices(items)
        assertEquals(ChannelSubLogic.ITEMS_PER_CHANNEL, keep.size)
        assertTrue(keep.contains(19))
        assertTrue(!keep.contains(4))
    }

    @Test
    fun globalCapKeepsNewestAcrossChannels() {
        // 25 channels x 15 items = 375, all with distinct times.
        val items = (0 until 25).flatMap { channel ->
            (0 until 15).map { i -> "chan$channel" to (channel * 100 + i).toLong() }
        }
        val keep = ChannelSubLogic.cappedKeepIndices(items)
        assertEquals(ChannelSubLogic.MAX_ITEMS, keep.size)
        // The globally newest item (chan24, i=14) survives; the
        // globally oldest (chan0, i=0) does not.
        assertTrue(keep.contains(24 * 15 + 14))
        assertTrue(!keep.contains(0))
    }

    // ---------------- merge ----------------

    private fun shared(index: Int, id: String, ms: Long) =
        ChannelSubLogic.SharedRef(index, id, ms)

    private fun sub(index: Int, id: String, addedAt: Long, ms: Long) =
        ChannelSubLogic.SubRef(index, id, addedAt, ms)

    @Test
    fun mergeSortsNewestFirst() {
        val merged = ChannelSubLogic.mergeOrder(
            shared = listOf(shared(0, "A", 100), shared(1, "B", 90)),
            subs = listOf(sub(0, "C", addedAt = 1, ms = 110))
        )
        assertEquals(
            listOf(
                ChannelSubLogic.MergedRef.Sub(0),
                ChannelSubLogic.MergedRef.Shared(0),
                ChannelSubLogic.MergedRef.Shared(1)
            ),
            merged
        )
    }

    @Test
    fun sharedCopyWinsOverSubscriptionCopy() {
        val merged = ChannelSubLogic.mergeOrder(
            shared = listOf(shared(0, "B", 90)),
            subs = listOf(sub(0, "B", addedAt = 1, ms = 95))
        )
        assertEquals(listOf(ChannelSubLogic.MergedRef.Shared(0)), merged)
    }

    @Test
    fun sameVideoFromTwoChannelsShowsOnce() {
        val merged = ChannelSubLogic.mergeOrder(
            shared = emptyList(),
            subs = listOf(
                sub(0, "X", addedAt = 200, ms = 50),
                sub(1, "X", addedAt = 100, ms = 50)
            )
        )
        // Credited to the channel subscribed earliest (index 1).
        assertEquals(listOf(ChannelSubLogic.MergedRef.Sub(1)), merged)
    }

    // ---------------- usable-feed verdict (§69 F4) ----------------

    @Test
    fun emptyParseIsNotAUsableFeed() {
        // What a filtering middlebox's block page parses to:
        // no channel name, no entries. It must count as a
        // failed pull everywhere, never as a successful empty
        // feed that replaces a channel's cached items.
        assertTrue(
            !ChannelSubLogic.isUsableFeed(
                ChannelSubLogic.FeedParse("", emptyList())
            )
        )
        assertTrue(
            ChannelSubLogic.isUsableFeed(
                ChannelSubLogic.FeedParse("Some Channel", emptyList())
            )
        )
        assertTrue(
            ChannelSubLogic.isUsableFeed(
                ChannelSubLogic.FeedParse(
                    "",
                    listOf(ChannelSubLogic.FeedEntry("vid", "t", 1L))
                )
            )
        )
    }

    @Test
    fun tiesPutSharedFirst() {
        val merged = ChannelSubLogic.mergeOrder(
            shared = listOf(shared(0, "A", 100)),
            subs = listOf(sub(0, "C", addedAt = 1, ms = 100))
        )
        assertEquals(
            listOf(
                ChannelSubLogic.MergedRef.Shared(0),
                ChannelSubLogic.MergedRef.Sub(0)
            ),
            merged
        )
    }
}
