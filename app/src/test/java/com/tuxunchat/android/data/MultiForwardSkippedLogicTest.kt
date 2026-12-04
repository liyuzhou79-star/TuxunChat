package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Branch-selection tests for the multi-select one-by-one forward
 * all-blocked reason (design card §146 F1). The screens map the
 * result to the string; this test locks the decision itself.
 */
class MultiForwardSkippedLogicTest {

    private fun pick(packets: Int, merged: Int, transfers: Int, total: Int) =
        MultiForwardSkippedLogic.pickAllBlocked(packets, merged, transfers, total)

    @Test
    fun mergedOnlyPicksMerged() {
        assertEquals(
            MultiForwardSkippedLogic.AllBlocked.MERGED,
            pick(packets = 0, merged = 2, transfers = 0, total = 2)
        )
    }

    @Test
    fun packetOnlyPicksPacket() {
        assertEquals(
            MultiForwardSkippedLogic.AllBlocked.PACKET,
            pick(packets = 3, merged = 0, transfers = 0, total = 3)
        )
    }

    @Test
    fun transferOnlyPicksTransfer() {
        assertEquals(
            MultiForwardSkippedLogic.AllBlocked.TRANSFER,
            pick(packets = 0, merged = 0, transfers = 1, total = 1)
        )
    }

    @Test
    fun mergedPlusPacketPicksGeneric() {
        assertEquals(
            MultiForwardSkippedLogic.AllBlocked.GENERIC,
            pick(packets = 1, merged = 1, transfers = 0, total = 2)
        )
    }

    @Test
    fun packetPlusTransferPicksGeneric() {
        assertEquals(
            MultiForwardSkippedLogic.AllBlocked.GENERIC,
            pick(packets = 1, merged = 0, transfers = 1, total = 2)
        )
    }

    @Test
    fun undecryptableRowInMixPicksGeneric() {
        // One skipped row that decrypted to nothing: it is neither
        // a packet, a merged record nor a transfer, so no single
        // kind is true of the selection.
        assertEquals(
            MultiForwardSkippedLogic.AllBlocked.GENERIC,
            pick(packets = 1, merged = 0, transfers = 0, total = 2)
        )
    }

    @Test
    fun emptySelectionPicksGeneric() {
        assertEquals(
            MultiForwardSkippedLogic.AllBlocked.GENERIC,
            pick(packets = 0, merged = 0, transfers = 0, total = 0)
        )
    }

    @Test
    fun groupShapePacketOnlyPicksPacket() {
        // Group side: transfers always pass the filter, so the
        // group call passes transfers = 0.
        assertEquals(
            MultiForwardSkippedLogic.AllBlocked.PACKET,
            pick(packets = 2, merged = 0, transfers = 0, total = 2)
        )
    }

    @Test
    fun groupShapeMergedOnlyPicksMerged() {
        assertEquals(
            MultiForwardSkippedLogic.AllBlocked.MERGED,
            pick(packets = 0, merged = 1, transfers = 0, total = 1)
        )
    }
}
