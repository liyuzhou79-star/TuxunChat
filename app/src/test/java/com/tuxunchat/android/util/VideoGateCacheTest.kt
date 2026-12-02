package com.tuxunchat.android.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * §69 F1: the video gate's session verdict cache. The contract
 * is one-sided on purpose: only a REACHABLE verdict may ever be
 * reused, only briefly; a "cannot reach" verdict must never be
 * cached, or a recovered network would stay locked out until
 * the cache forgot it.
 */
class VideoGateCacheTest {

    @Before
    fun reset() {
        VideoGateCache.clear()
    }

    @Test
    fun freshReachableVerdictIsReused() {
        VideoGateCache.stamp(YoutubeProbeLogic.Verdict.REACHABLE, 1_000_000L)
        assertTrue(VideoGateCache.freshReachable(1_000_000L))
        assertTrue(
            VideoGateCache.freshReachable(
                1_000_000L + VideoGateCache.REACHABLE_TTL_MS - 1
            )
        )
    }

    @Test
    fun staleReachableVerdictIsNotReused() {
        VideoGateCache.stamp(YoutubeProbeLogic.Verdict.REACHABLE, 1_000_000L)
        assertFalse(
            VideoGateCache.freshReachable(
                1_000_000L + VideoGateCache.REACHABLE_TTL_MS
            )
        )
        assertFalse(VideoGateCache.freshReachable(9_999_999L))
    }

    @Test
    fun unreachableAndErrorAreNeverCached() {
        VideoGateCache.stamp(YoutubeProbeLogic.Verdict.UNREACHABLE, 5_000L)
        assertFalse(VideoGateCache.freshReachable(5_000L))
        VideoGateCache.stamp(YoutubeProbeLogic.Verdict.ERROR, 5_000L)
        assertFalse(VideoGateCache.freshReachable(5_000L))
    }

    @Test
    fun nothingStampedMeansNoReuse() {
        assertFalse(VideoGateCache.freshReachable(123_456L))
    }

    @Test
    fun clockRunningBackwardsDoesNotReuse() {
        VideoGateCache.stamp(YoutubeProbeLogic.Verdict.REACHABLE, 2_000_000L)
        assertFalse(VideoGateCache.freshReachable(1_000_000L))
    }

    @Test
    fun aNewStampReplacesTheOldOne() {
        VideoGateCache.stamp(YoutubeProbeLogic.Verdict.REACHABLE, 1_000_000L)
        VideoGateCache.stamp(YoutubeProbeLogic.Verdict.REACHABLE, 3_000_000L)
        assertTrue(
            VideoGateCache.freshReachable(
                3_000_000L + VideoGateCache.REACHABLE_TTL_MS - 1
            )
        )
        assertFalse(
            VideoGateCache.freshReachable(
                1_000_000L + VideoGateCache.REACHABLE_TTL_MS
            )
        )
    }
}
