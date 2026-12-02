package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §57: the pure call policies — timeouts, glare, race windows. */
class CallLogicTest {

    @Test
    fun ringTimeoutIsSixtySeconds() {
        assertEquals(60_000L, CallTimeoutPolicy.RING_TIMEOUT_MS)
    }

    @Test
    fun ringTimeoutAppliesOnlyToRingingStates() {
        assertTrue(CallTimeoutPolicy.appliesTo(CallState.Outgoing("peer", false)))
        assertTrue(CallTimeoutPolicy.appliesTo(CallState.Incoming("peer", true)))
        assertFalse(CallTimeoutPolicy.appliesTo(CallState.Idle))
        assertFalse(
            CallTimeoutPolicy.appliesTo(CallState.InCall("peer", false, 1_000L))
        )
        assertFalse(
            CallTimeoutPolicy.appliesTo(CallState.Ended(EndReason.FAILED))
        )
    }

    @Test
    fun glareExactlyOneSideYields() {
        // Both devices run the same comparison on the same pair, so
        // exactly one of the two mirrored answers may be "yield".
        val pairs = listOf("alice" to "bob", "uid-1" to "uid-2", "zz" to "aa")
        for ((a, b) in pairs) {
            assertTrue(
                "exactly one of $a/$b yields",
                CallGlarePolicy.yields(a, b) != CallGlarePolicy.yields(b, a)
            )
        }
    }

    @Test
    fun glareNeverYieldsToSelf() {
        assertFalse(CallGlarePolicy.yields("same", "same"))
    }

    @Test
    fun cancelWindowHonoursYoungCall() {
        val started = 100_000L
        assertTrue(CallRacePolicy.cancelEndsYoungCall(started, started))
        assertTrue(
            CallRacePolicy.cancelEndsYoungCall(
                started, started + CallRacePolicy.CANCEL_IN_CALL_WINDOW_MS
            )
        )
    }

    @Test
    fun cancelWindowRejectsOldCallAndClockSkew() {
        val started = 100_000L
        assertFalse(
            CallRacePolicy.cancelEndsYoungCall(
                started, started + CallRacePolicy.CANCEL_IN_CALL_WINDOW_MS + 1
            )
        )
        // A cancel timestamped before the call started (clock skew)
        // is never a teardown reason.
        assertFalse(CallRacePolicy.cancelEndsYoungCall(started, started - 1))
    }

    // ---- §71 F2: the renegotiation SDP is the share's truth ----

    @Test
    fun sdpActiveVideoSectionMeansShareLive() {
        val offer = "v=0\r\n" +
            "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\n" +
            "m=video 9 UDP/TLS/RTP/SAVPF 96\r\n" +
            "a=rtpmap:96 VP8/90000\r\n"
        assertTrue(CallSdpLogic.hasActiveVideoSection(offer))
    }

    @Test
    fun sdpRejectedVideoSectionMeansShareStopped() {
        // removeTrack + renegotiate keeps the section, port 0.
        val offer = "v=0\r\n" +
            "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\n" +
            "m=video 0 UDP/TLS/RTP/SAVPF 96\r\n"
        assertFalse(CallSdpLogic.hasActiveVideoSection(offer))
    }

    @Test
    fun sdpWithoutVideoSectionIsNotSharing() {
        val offer = "v=0\nm=audio 9 UDP/TLS/RTP/SAVPF 111\n"
        assertFalse(CallSdpLogic.hasActiveVideoSection(offer))
        assertFalse(CallSdpLogic.hasActiveVideoSection(""))
    }
}
