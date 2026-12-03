package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §59.24: the short-video link parser and the connectivity
 * probe classification. The parser is the gate for all three
 * intake roads (paste, batch paste, system share), so its
 * sample table is the contract: YouTube shapes in, known-but-
 * unsupported platforms answered honestly, everything else
 * invalid — never a crash, never a guess.
 */
class VideoLinkLogicTest {

    private fun supportedId(raw: String): String? =
        (VideoLinkLogic.parse(raw) as? VideoLinkLogic.Parsed.Supported)?.videoId

    @Test
    fun watchShapesParse() {
        assertEquals(
            "dQw4w9WgXcQ",
            supportedId("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            supportedId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            supportedId("https://music.youtube.com/watch?v=dQw4w9WgXcQ")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            supportedId("https://m.youtube.com/watch?v=dQw4w9WgXcQ")
        )
    }

    @Test
    fun shortAndPathShapesParse() {
        assertEquals(
            "dQw4w9WgXcQ", supportedId("https://youtu.be/dQw4w9WgXcQ")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            supportedId("https://youtu.be/dQw4w9WgXcQ?si=abcdef")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            supportedId("https://www.youtube.com/shorts/dQw4w9WgXcQ")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            supportedId("https://www.youtube.com/live/dQw4w9WgXcQ")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            supportedId("https://www.youtube.com/embed/dQw4w9WgXcQ")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            supportedId("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ")
        )
    }

    @Test
    fun supportedCarriesThePlatformShape() {
        val parsed = VideoLinkLogic.parse("https://youtu.be/dQw4w9WgXcQ")
        assertTrue(parsed is VideoLinkLogic.Parsed.Supported)
        val supported = parsed as VideoLinkLogic.Parsed.Supported
        assertEquals(VideoLinkLogic.PLATFORM_YOUTUBE, supported.platform)
        assertEquals("https://youtu.be/dQw4w9WgXcQ", supported.sourceUrl)
    }

    @Test
    fun knownPlatformsAreUnsupportedNotInvalid() {
        assertEquals(
            VideoLinkLogic.Parsed.Unsupported(VideoLinkLogic.PLATFORM_BILIBILI),
            VideoLinkLogic.parse("https://www.bilibili.com/video/BV1xx411c7mD")
        )
        assertEquals(
            VideoLinkLogic.Parsed.Unsupported(VideoLinkLogic.PLATFORM_BILIBILI),
            VideoLinkLogic.parse("https://b23.tv/abc1234")
        )
        assertEquals(
            VideoLinkLogic.Parsed.Unsupported(VideoLinkLogic.PLATFORM_DOUYIN),
            VideoLinkLogic.parse("https://www.douyin.com/video/7300000000000000000")
        )
        assertEquals(
            VideoLinkLogic.Parsed.Unsupported(VideoLinkLogic.PLATFORM_DOUYIN),
            VideoLinkLogic.parse("https://www.tiktok.com/@someone/video/7300000000000000000")
        )
    }

    @Test
    fun junkIsInvalid() {
        assertEquals(
            VideoLinkLogic.Parsed.Invalid, VideoLinkLogic.parse("")
        )
        assertEquals(
            VideoLinkLogic.Parsed.Invalid, VideoLinkLogic.parse("hello world")
        )
        assertEquals(
            VideoLinkLogic.Parsed.Invalid,
            VideoLinkLogic.parse("https://example.com/watch?v=dQw4w9WgXcQ")
        )
        assertEquals(
            VideoLinkLogic.Parsed.Invalid,
            VideoLinkLogic.parse("https://www.youtube.com/feed/subscriptions")
        )
        assertEquals(
            VideoLinkLogic.Parsed.Invalid,
            VideoLinkLogic.parse("https://www.youtube.com/watch?v=short")
        )
    }

    @Test
    fun batchExtractsEveryYoutubeLinkAndCountsTheRest() {
        val blob = """
            快看这个 https://www.youtube.com/watch?v=dQw4w9WgXcQ 还有
            https://youtu.be/abc123XYZ_- 以及B站的
            https://www.bilibili.com/video/BV1xx411c7mD 和一个普通网页
            https://example.com/page 最后重复一次
            https://www.youtube.com/watch?v=dQw4w9WgXcQ
        """.trimIndent()
        val batch = VideoLinkLogic.extractBatch(blob)
        assertEquals(2, batch.supported.size)
        assertEquals("dQw4w9WgXcQ", batch.supported[0].videoId)
        assertEquals("abc123XYZ_-", batch.supported[1].videoId)
        assertEquals(1, batch.unsupportedCount)
        assertEquals(1, batch.unrecognizedCount)
    }

    @Test
    fun batchOnBareLinkWithoutSchemeStillTries() {
        val batch = VideoLinkLogic.extractBatch("youtu.be/dQw4w9WgXcQ")
        assertEquals(1, batch.supported.size)
        assertEquals("dQw4w9WgXcQ", batch.supported[0].videoId)
    }

    @Test
    fun batchOnPureTextFindsNothing() {
        val batch = VideoLinkLogic.extractBatch("今天天气不错")
        assertTrue(batch.supported.isEmpty())
        assertEquals(0, batch.unsupportedCount)
        assertEquals(1, batch.unrecognizedCount)
    }

    @Test
    fun derivedUrlsAreDeterministic() {
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            VideoLinkLogic.canonicalUrl("dQw4w9WgXcQ")
        )
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            VideoLinkLogic.thumbUrl("dQw4w9WgXcQ")
        )
        assertTrue(
            // §65 F2: the embed runs on the privacy-enhanced
            // nocookie host, never the tracking host.
            VideoLinkLogic.embedUrl("dQw4w9WgXcQ")
                .startsWith("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ?")
        )
        assertTrue(
            VideoLinkLogic.embedHtml("dQw4w9WgXcQ")
                .contains("https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ")
        )
    }

    @Test
    fun embedLoadCarriesQualifiedReferer() {
        // §74.11: error 153 is YouTube's answer to a referer-less
        // embed request. The direct load (§73 F4) must state a
        // qualified origin explicitly — exactly one header, the
        // youtube.com origin shape.
        assertEquals(
            mapOf("Referer" to "https://www.youtube.com/"),
            VideoLinkLogic.embedHeaders()
        )
    }

    @Test
    fun configErrorProbeTargetsErrorSurfaceAnd153() {
        // §74.11: the detection probe keys on YouTube's player
        // error surface AND the 153 code — either alone would
        // misfire (other errors keep the generic copy).
        val js = VideoLinkLogic.embedErrorProbeJs()
        assertTrue(js.contains(".ytp-error"))
        assertTrue(js.contains("153"))
    }

    @Test
    fun playerErrorProbeTargetsErrorSurfaceAndSpares153() {
        // §127.9 ⑥: the in-player error probe reads the error
        // surface's own text for a three-digit code — and hands
        // 153 back to the §74.11 probe, so the two fallbacks
        // never fight over the same page.
        val js = VideoLinkLogic.embedPlayerErrorProbeJs()
        assertTrue(js.contains(".ytp-error"))
        assertTrue(js.contains("153"))
        assertTrue(js.contains("match"))
    }

    @Test
    fun playerErrorKindTable() {
        // §127.9 ⑥: the owner-disabled-embedding family (101 /
        // 150 / 152) is BLOCKED — retrying never helps, only
        // "watch on YouTube" does. 100 is a gone video.
        assertEquals(
            VideoLinkLogic.PlayerErrorKind.BLOCKED,
            VideoLinkLogic.playerErrorKind("101")
        )
        assertEquals(
            VideoLinkLogic.PlayerErrorKind.BLOCKED,
            VideoLinkLogic.playerErrorKind("150")
        )
        assertEquals(
            VideoLinkLogic.PlayerErrorKind.BLOCKED,
            VideoLinkLogic.playerErrorKind("152")
        )
        assertEquals(
            VideoLinkLogic.PlayerErrorKind.GONE,
            VideoLinkLogic.playerErrorKind("100")
        )
        assertEquals(
            VideoLinkLogic.PlayerErrorKind.OTHER,
            VideoLinkLogic.playerErrorKind("999")
        )
        assertEquals(
            VideoLinkLogic.PlayerErrorKind.OTHER,
            VideoLinkLogic.playerErrorKind("true")
        )
    }

    @Test
    fun probeClassificationTable() {
        // §67 F5: only YouTube's own 204 is reachable. Any other
        // HTTP answer means a middlebox replied instead — the
        // block-page case — and lands on the explanation page.
        assertEquals(
            YoutubeProbeLogic.Verdict.REACHABLE,
            YoutubeProbeLogic.classify(
                true, YoutubeProbeLogic.Outcome.HTTP_ANSWER, 204
            )
        )
        assertEquals(
            YoutubeProbeLogic.Verdict.UNREACHABLE,
            YoutubeProbeLogic.classify(
                true, YoutubeProbeLogic.Outcome.HTTP_ANSWER, 200
            )
        )
        assertEquals(
            YoutubeProbeLogic.Verdict.UNREACHABLE,
            YoutubeProbeLogic.classify(
                true, YoutubeProbeLogic.Outcome.HTTP_ANSWER, 403
            )
        )
        assertEquals(
            YoutubeProbeLogic.Verdict.UNREACHABLE,
            YoutubeProbeLogic.classify(
                true, YoutubeProbeLogic.Outcome.HTTP_ANSWER
            )
        )
        assertEquals(
            YoutubeProbeLogic.Verdict.UNREACHABLE,
            YoutubeProbeLogic.classify(
                true, YoutubeProbeLogic.Outcome.TRANSPORT_FAILURE
            )
        )
        assertEquals(
            YoutubeProbeLogic.Verdict.ERROR,
            YoutubeProbeLogic.classify(
                true, YoutubeProbeLogic.Outcome.UNEXPECTED
            )
        )
        // No usable local network is always the ERROR page, even
        // if the request somehow answered.
        assertEquals(
            YoutubeProbeLogic.Verdict.ERROR,
            YoutubeProbeLogic.classify(
                false, YoutubeProbeLogic.Outcome.HTTP_ANSWER, 204
            )
        )
        assertEquals(
            YoutubeProbeLogic.Verdict.ERROR,
            YoutubeProbeLogic.classify(
                false, YoutubeProbeLogic.Outcome.TRANSPORT_FAILURE
            )
        )
    }
}
