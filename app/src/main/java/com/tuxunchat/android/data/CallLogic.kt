package com.tuxunchat.android.data

/**
 * Pure call policies (§57): kept free of Android and WebRTC types so
 * unit tests can pin them. The controller owns the machinery (jobs,
 * peer connections); these objects own the decisions.
 */

/**
 * Ringing is bounded (§57.2): an outgoing ring nobody answers and an
 * incoming ring whose caller vanished both end on their own after
 * [RING_TIMEOUT_MS] instead of ringing forever (§49 left the missing
 * outgoing timeout on the books; this is its fix). 60 s matches the
 * usual no-answer window (WeChat rings about a minute).
 */
object CallTimeoutPolicy {
    const val RING_TIMEOUT_MS: Long = 60_000L

    /** Only the two ringing states are timed; a live call is not. */
    fun appliesTo(state: CallState): Boolean =
        state is CallState.Outgoing || state is CallState.Incoming
}

/**
 * Simultaneous dial (glare, §57.2): both sides are Outgoing when the
 * other's invite lands. Exactly one side must yield and become the
 * callee, or both would busy-kill each other. The tie-break is a
 * plain uid comparison, so both devices compute the same answer
 * with no extra signaling: the lexicographically smaller uid yields.
 */
object CallGlarePolicy {
    fun yields(myId: String, peerId: String): Boolean = myId < peerId
}

/**
 * The cancel/accept race (§57.2): the callee accepts at the same
 * moment the caller cancels. The cancel signal then lands on a side
 * that is already InCall. Honour it as a teardown only while the
 * call is this young — the crossing window is inherently short. An
 * older "cancel" is treated as a stale signal and ignored: the
 * signaling payload carries no call id, so age is the only guard
 * available without changing the wire form.
 */
object CallRacePolicy {
    const val CANCEL_IN_CALL_WINDOW_MS: Long = 15_000L

    fun cancelEndsYoungCall(startedMs: Long, nowMs: Long): Boolean =
        nowMs - startedMs in 0..CANCEL_IN_CALL_WINDOW_MS
}

/**
 * The accept-queue decision (§124.1): a push-woken incoming call
 * has no offer SDP yet — the callee's accept tap waits for it
 * instead of failing the call. Pure JVM, unit-tested.
 */
object CallAcceptLogic {
    /** True when accept must wait for the offer (none landed yet). */
    fun waitForOffer(offerSdp: String?): Boolean = offerSdp.isNullOrBlank()
}

/**
 * SDP inspection for the screen-share renegotiation (§71 F2). In an
 * audio call the only video track that can ever appear is the peer's
 * screen share; when the share stops, the sharer removes the track
 * and renegotiates, and the video media section stays in the offer
 * with port 0 (rejected). So "the offer carries an active video
 * section" is exactly "the share is live", decidable from the SDP
 * text alone — no wire change, no extra signal.
 */
object CallSdpLogic {
    /** True when [sdp] has an `m=video` section whose port is not 0. */
    fun hasActiveVideoSection(sdp: String): Boolean =
        sdp.split('\n').any { rawLine ->
            val line = rawLine.trim()
            if (!line.startsWith("m=video")) {
                false
            } else {
                val port = line.removePrefix("m=video").trim()
                    .split(' ', '\t').firstOrNull()
                port != null && port != "0"
            }
        }
}
