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
