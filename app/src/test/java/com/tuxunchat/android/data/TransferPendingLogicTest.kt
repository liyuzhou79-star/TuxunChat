package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** §118.1: unclaimed-transfer bookkeeping — pending, latest, window. */
class TransferPendingLogicTest {

    private val now = 1_000_000_000L
    private val fresh = now - 60_000L // sent a minute ago
    private val stale = now - 25L * 60 * 60 * 1000 // sent 25 h ago

    private fun state(status: TcpayLogic.TransferStatus) =
        TcpayRepository.TransferState(status = status, amount = 10L)

    @Test
    fun cachePendingIsPending() {
        assertTrue(
            TransferPendingLogic.isPending(
                "t1", fresh, mapOf("t1" to state(TcpayLogic.TransferStatus.PENDING)), now
            )
        )
    }

    @Test
    fun cacheClaimedIsNotPending() {
        assertFalse(
            TransferPendingLogic.isPending(
                "t1", fresh, mapOf("t1" to state(TcpayLogic.TransferStatus.CLAIMED)), now
            )
        )
    }

    @Test
    fun cacheRefundedIsNotPending() {
        assertFalse(
            TransferPendingLogic.isPending(
                "t1", fresh, mapOf("t1" to state(TcpayLogic.TransferStatus.REFUNDED)), now
            )
        )
    }

    @Test
    fun noCacheEntryWithinWindowIsPending() {
        // The cache has never seen it — a fresh transfer is pending.
        assertTrue(TransferPendingLogic.isPending("t1", fresh, emptyMap(), now))
    }

    @Test
    fun noCacheEntryPastWindowIsNotPending() {
        // Past the 24 h claim window the server has refunded it.
        assertFalse(TransferPendingLogic.isPending("t1", stale, emptyMap(), now))
    }

    @Test
    fun emptyTransfersHaveNonePending() {
        assertFalse(TransferPendingLogic.hasPendingTransfer(null, emptyMap(), now))
        assertFalse(TransferPendingLogic.hasPendingTransfer(emptyMap(), emptyMap(), now))
    }

    @Test
    fun latestPendingPicksNewest() {
        val candidates = mapOf(
            "m-old" to ("t-old" to (now - 120_000L)),
            "m-new" to ("t-new" to (now - 60_000L)),
            "m-claimed" to ("t-claimed" to (now - 30_000L))
        )
        val states = mapOf(
            "t-claimed" to state(TcpayLogic.TransferStatus.CLAIMED)
        )
        assertEquals(
            "m-new",
            TransferPendingLogic.latestPendingMessageId(candidates, states, now)
        )
        assertNull(
            TransferPendingLogic.latestPendingMessageId(emptyMap(), emptyMap(), now)
        )
    }

    @Test
    fun exactlyAtWindowBoundaryIsNotPending() {
        val edge = now - TransferPendingLogic.TRANSFER_TTL_MS
        assertFalse(TransferPendingLogic.isPending("t1", edge, emptyMap(), now))
    }
}
