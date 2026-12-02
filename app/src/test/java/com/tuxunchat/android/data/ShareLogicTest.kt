package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** §79: the share card's state derivation is pure and order-proof. */
class ShareLogicTest {

    private fun row(
        id: String,
        sender: String,
        ms: Long,
        kind: String?,
        ref: String? = null
    ) = ShareLogic.Row(
        id, sender, ms,
        TextEnvelope.Decoded(body = "", kind = kind, shareRef = ref)
    )

    private fun request(ms: Long) =
        row("r1", "alice", ms, TextEnvelope.KIND_SHARE_REQ)

    @Test
    fun pending_whenNoOutcomeYet() {
        val req = request(1_000L)
        assertEquals(
            ShareLogic.State.PENDING,
            ShareLogic.stateOf(req, listOf(req), nowMs = 2_000L)
        )
    }

    @Test
    fun expired_onlyAfterTheTimeoutBoundary() {
        val req = request(0L)
        assertEquals(
            ShareLogic.State.PENDING,
            ShareLogic.stateOf(
                req, listOf(req),
                nowMs = ShareLogic.REQUEST_TIMEOUT_MS
            )
        )
        assertEquals(
            ShareLogic.State.EXPIRED,
            ShareLogic.stateOf(
                req, listOf(req),
                nowMs = ShareLogic.REQUEST_TIMEOUT_MS + 1
            )
        )
    }

    @Test
    fun rejected_evenLongAfterTheTimeout() {
        val req = request(0L)
        val rej = row("x1", "bob", 100L, TextEnvelope.KIND_SHARE_REJ, ref = "r1")
        assertEquals(
            ShareLogic.State.REJECTED,
            ShareLogic.stateOf(
                req, listOf(req, rej),
                nowMs = ShareLogic.REQUEST_TIMEOUT_MS * 10
            )
        )
    }

    @Test
    fun sharing_afterBegin() {
        val req = request(0L)
        val begin = row("x1", "bob", 100L, TextEnvelope.KIND_SHARE_BEGIN, ref = "r1")
        assertEquals(
            ShareLogic.State.SHARING,
            ShareLogic.stateOf(req, listOf(req, begin), nowMs = 200L)
        )
    }

    @Test
    fun ended_outranksBegin_whateverTheArrivalOrder() {
        val req = request(0L)
        val begin = row("x1", "bob", 100L, TextEnvelope.KIND_SHARE_BEGIN, ref = "r1")
        val end = row("x2", "bob", 200L, TextEnvelope.KIND_SHARE_END, ref = "r1")
        assertEquals(
            ShareLogic.State.ENDED,
            ShareLogic.stateOf(req, listOf(req, begin, end), nowMs = 300L)
        )
        assertEquals(
            ShareLogic.State.ENDED,
            ShareLogic.stateOf(req, listOf(end, req, begin), nowMs = 300L)
        )
    }

    @Test
    fun outcomesOfAnotherRequestDoNotCount() {
        val req = request(0L)
        val foreign = row("x1", "bob", 100L, TextEnvelope.KIND_SHARE_END, ref = "other")
        assertEquals(
            ShareLogic.State.PENDING,
            ShareLogic.stateOf(req, listOf(req, foreign), nowMs = 200L)
        )
    }
}
