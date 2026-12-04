package com.tuxunchat.android.util

import com.tuxunchat.android.R
import com.tuxunchat.android.data.CallState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §139.3 F1: the call foreground service runs for a real call
 * in any non-idle state, and never for a screen-share-only
 * session (§79) — that carries no audio or camera track and its
 * own mediaProjection service already holds the process.
 */
class CallForegroundLogicTest {

    @Test
    fun idleNeedsNoService() {
        assertFalse(CallForegroundLogic.shouldRun(CallState.Idle))
    }

    @Test
    fun endedNeedsNoService() {
        assertFalse(
            CallForegroundLogic.shouldRun(
                CallState.Ended(com.tuxunchat.android.data.EndReason.HUNG_UP)
            )
        )
    }

    @Test
    fun outgoingCallRuns() {
        assertTrue(
            CallForegroundLogic.shouldRun(
                CallState.Outgoing(peerId = "peer", video = false)
            )
        )
    }

    @Test
    fun incomingCallRuns() {
        assertTrue(
            CallForegroundLogic.shouldRun(
                CallState.Incoming(peerId = "peer", video = true)
            )
        )
    }

    @Test
    fun inCallRuns() {
        assertTrue(
            CallForegroundLogic.shouldRun(
                CallState.InCall(peerId = "peer", video = true, startedMs = 1L)
            )
        )
    }

    @Test
    fun shareOnlyNeverRuns() {
        assertFalse(
            CallForegroundLogic.shouldRun(
                CallState.Outgoing(peerId = "peer", video = false, shareOnly = true)
            )
        )
        assertFalse(
            CallForegroundLogic.shouldRun(
                CallState.Incoming(peerId = "peer", video = false, shareOnly = true)
            )
        )
        assertFalse(
            CallForegroundLogic.shouldRun(
                CallState.InCall(
                    peerId = "peer", video = false, startedMs = 1L, shareOnly = true
                )
            )
        )
    }

    @Test
    fun videoFlagFollowsState() {
        assertTrue(
            CallForegroundLogic.isVideo(
                CallState.InCall(peerId = "peer", video = true, startedMs = 1L)
            )
        )
        assertFalse(
            CallForegroundLogic.isVideo(
                CallState.Outgoing(peerId = "peer", video = false)
            )
        )
        assertFalse(CallForegroundLogic.isVideo(CallState.Idle))
    }

    /**
     * §140.1 F2: the notification title follows the call state —
     * a ringing call must not read as already in progress.
     */
    @Test
    fun incomingVoiceTitleIsIncomingCall() {
        assertEquals(
            R.string.call_voice_incoming,
            CallForegroundLogic.notificationTitleRes(
                CallState.Incoming(peerId = "peer", video = false)
            )
        )
    }

    @Test
    fun incomingVideoTitleIsIncomingCall() {
        assertEquals(
            R.string.call_video_incoming,
            CallForegroundLogic.notificationTitleRes(
                CallState.Incoming(peerId = "peer", video = true)
            )
        )
    }

    @Test
    fun outgoingTitleIsWaiting() {
        assertEquals(
            R.string.call_waiting,
            CallForegroundLogic.notificationTitleRes(
                CallState.Outgoing(peerId = "peer", video = false)
            )
        )
        assertEquals(
            R.string.call_waiting,
            CallForegroundLogic.notificationTitleRes(
                CallState.Outgoing(peerId = "peer", video = true)
            )
        )
    }

    @Test
    fun inCallVoiceTitleIsInProgress() {
        assertEquals(
            R.string.call_ongoing_title_voice,
            CallForegroundLogic.notificationTitleRes(
                CallState.InCall(peerId = "peer", video = false, startedMs = 1L)
            )
        )
    }

    @Test
    fun inCallVideoTitleIsInProgress() {
        assertEquals(
            R.string.call_ongoing_title_video,
            CallForegroundLogic.notificationTitleRes(
                CallState.InCall(peerId = "peer", video = true, startedMs = 1L)
            )
        )
    }

    @Test
    fun idleTitleFallsBackToVoiceInProgress() {
        assertEquals(
            R.string.call_ongoing_title_voice,
            CallForegroundLogic.notificationTitleRes(CallState.Idle)
        )
    }

    /**
     * §165 F1: a Realtime invite that lands while the app is
     * backgrounded must ring through the full-screen call
     * notification — the page's ringtone only runs while the
     * page is composed. Foreground rings on the page, never
     * through the notification; share-only sessions are not
     * calls and never ring.
     */
    @Test
    fun backgroundedIncomingCallRings() {
        assertTrue(
            CallForegroundLogic.shouldRingBackgroundCall(
                CallState.Incoming(peerId = "peer", video = false),
                inForeground = false
            )
        )
        assertTrue(
            CallForegroundLogic.shouldRingBackgroundCall(
                CallState.Incoming(peerId = "peer", video = true),
                inForeground = false
            )
        )
    }

    @Test
    fun foregroundedIncomingCallDoesNotRing() {
        assertFalse(
            CallForegroundLogic.shouldRingBackgroundCall(
                CallState.Incoming(peerId = "peer", video = false),
                inForeground = true
            )
        )
    }

    @Test
    fun backgroundRingNeedsIncomingCall() {
        assertFalse(
            CallForegroundLogic.shouldRingBackgroundCall(
                CallState.Outgoing(peerId = "peer", video = false),
                inForeground = false
            )
        )
        assertFalse(
            CallForegroundLogic.shouldRingBackgroundCall(
                CallState.InCall(peerId = "peer", video = false, startedMs = 1L),
                inForeground = false
            )
        )
        assertFalse(
            CallForegroundLogic.shouldRingBackgroundCall(
                CallState.Idle,
                inForeground = false
            )
        )
    }

    @Test
    fun shareOnlySessionNeverRings() {
        assertFalse(
            CallForegroundLogic.shouldRingBackgroundCall(
                CallState.Incoming(peerId = "peer", video = false, shareOnly = true),
                inForeground = false
            )
        )
    }
}
