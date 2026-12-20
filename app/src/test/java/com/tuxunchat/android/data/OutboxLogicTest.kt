package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reconnect backoff + outbox selection rules (design card §23.2). */
class OutboxLogicTest {

    private val me = "me"
    private val other = "other"

    private fun entry(id: String, sender: String, ms: Long) =
        OutboxLogic.Entry(id = id, senderId = sender, createdMs = ms)

    // ---- backoff ladder ----

    @Test
    fun backoff_doublesFromOneSecond() {
        assertEquals(1_000L, OutboxLogic.backoffMs(0))
        assertEquals(2_000L, OutboxLogic.backoffMs(1))
        assertEquals(4_000L, OutboxLogic.backoffMs(2))
        assertEquals(8_000L, OutboxLogic.backoffMs(3))
        assertEquals(16_000L, OutboxLogic.backoffMs(4))
    }

    @Test
    fun backoff_capsAtThirtySeconds() {
        assertEquals(30_000L, OutboxLogic.backoffMs(5))
        assertEquals(30_000L, OutboxLogic.backoffMs(6))
        assertEquals(30_000L, OutboxLogic.backoffMs(100))
    }

    @Test
    fun backoff_negativeAttemptFallsBackToFirstStep() {
        assertEquals(1_000L, OutboxLogic.backoffMs(-3))
    }

    // ---- queue selection ----

    @Test
    fun pickRetryable_onlyMyOwnRows() {
        // Audit D1: a foreign row that leaked into my store must
        // never be re-sent on my account's behalf.
        val picked = OutboxLogic.pickRetryable(
            listOf(
                entry("a", me, 100L),
                entry("b", other, 50L),
                entry("c", me, 200L)
            ),
            myId = me
        )
        assertEquals(listOf("a", "c"), picked.map { it.id })
    }

    @Test
    fun pickRetryable_oldestFirst() {
        val picked = OutboxLogic.pickRetryable(
            listOf(
                entry("new", me, 300L),
                entry("old", me, 100L),
                entry("mid", me, 200L)
            ),
            myId = me
        )
        assertEquals(listOf("old", "mid", "new"), picked.map { it.id })
    }

    @Test
    fun pickRetryable_capsTheRound() {
        val entries = (1..(OutboxLogic.MAX_PER_ROUND + 25)).map {
            entry("m$it", me, it.toLong())
        }
        val picked = OutboxLogic.pickRetryable(entries, myId = me)
        assertEquals(OutboxLogic.MAX_PER_ROUND, picked.size)
        // The cap keeps the OLDEST rows, never the newest.
        assertEquals("m1", picked.first().id)
        assertTrue(picked.none { it.id == "m${OutboxLogic.MAX_PER_ROUND + 1}" })
    }

    // ---- permanent-failure skip (§62 F7) ----

    @Test
    fun maySkipFailedRow_onlyPermanentRejections() {
        // A row the server permanently refuses can never land;
        // the round may move past it so it cannot starve the
        // rows queued behind it.
        assertTrue(OutboxLogic.maySkipFailedRow(SendFailureKind.SERVER_REJECTED))
        // §168 F4: an attachment that cannot be re-uploaded is
        // skipped for the round too — one dead file must not
        // starve every later row in every conversation.
        assertTrue(
            OutboxLogic.maySkipFailedRow(SendFailureKind.ATTACHMENT_UNAVAILABLE)
        )
        // Everything else still stops the round: a dead network
        // must not be hammered, and an unclassified failure keeps
        // the strict reading.
        assertFalse(OutboxLogic.maySkipFailedRow(SendFailureKind.NETWORK))
        assertFalse(OutboxLogic.maySkipFailedRow(SendFailureKind.KEY))
        assertFalse(OutboxLogic.maySkipFailedRow(SendFailureKind.UNKNOWN))
        assertFalse(OutboxLogic.maySkipFailedRow(null))
    }

    @Test
    fun pickRetryable_emptyQueueStaysEmpty() {
        assertTrue(OutboxLogic.pickRetryable(emptyList(), myId = me).isEmpty())
        assertTrue(
            OutboxLogic.pickRetryable(listOf(entry("x", other, 1L)), myId = me)
                .isEmpty()
        )
    }
}
