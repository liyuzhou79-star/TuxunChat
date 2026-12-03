package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §138.3 F1/F2: the system-share intake merge — append + dedupe
 * by (platform, videoId). A repeat share of the same link merges
 * into an identical list (nothing lost, nothing doubled); two
 * different batches accumulate instead of the second clobbering
 * the first.
 */
class ShareIntakeLogicTest {

    private fun link(platform: String, videoId: String) =
        VideoLinkLogic.Parsed.Supported(
            platform = platform,
            videoId = videoId,
            sourceUrl = "https://example.invalid/$videoId"
        )

    @Test
    fun emptyExistingPlusOneBatch() {
        val merged = ShareIntakeLogic.mergeBatches(
            emptyList(),
            listOf(link("youtube", "aaa"), link("youtube", "bbb"))
        )
        assertEquals(listOf("aaa", "bbb"), merged.map { it.videoId })
    }

    @Test
    fun twoBatchesAccumulate() {
        val merged = ShareIntakeLogic.mergeBatches(
            listOf(link("youtube", "aaa")),
            listOf(link("youtube", "bbb"), link("youtube", "ccc"))
        )
        assertEquals(listOf("aaa", "bbb", "ccc"), merged.map { it.videoId })
    }

    @Test
    fun sameVideoDeduped() {
        val merged = ShareIntakeLogic.mergeBatches(
            listOf(link("youtube", "aaa")),
            listOf(link("youtube", "aaa"), link("youtube", "bbb"))
        )
        assertEquals(listOf("aaa", "bbb"), merged.map { it.videoId })
    }

    @Test
    fun sameVideoIdDifferentPlatformKept() {
        val merged = ShareIntakeLogic.mergeBatches(
            listOf(link("youtube", "aaa")),
            listOf(link("bilibili", "aaa"))
        )
        assertEquals(2, merged.size)
        assertTrue(
            merged.any { it.platform == "youtube" && it.videoId == "aaa" } &&
                merged.any { it.platform == "bilibili" && it.videoId == "aaa" }
        )
    }

    @Test
    fun emptyIncomingKeepsExisting() {
        val existing = listOf(link("youtube", "aaa"))
        assertEquals(existing, ShareIntakeLogic.mergeBatches(existing, emptyList()))
        assertEquals(emptyList<VideoLinkLogic.Parsed.Supported>(), ShareIntakeLogic.mergeBatches(emptyList(), emptyList()))
    }
}
