package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §46 F4: the receipt-stamp plan decides — purely from the rows'
 * current stamps — which ids still need a read stamp and which
 * still need a delivered stamp, so the repository can batch what
 * used to be one round trip (and one full-store rewrite) per row.
 */
class ReceiptStampPlanTest {

    private fun message(
        id: String,
        deliveredAt: String? = null,
        readAt: String? = null
    ) = LocalMessage(
        id = id,
        senderId = "peer",
        recipientId = "me",
        ciphertext = "cipher-$id",
        createdAt = "2026-12-02T00:00:00Z",
        createdMs = 0L,
        deliveredAt = deliveredAt,
        readAt = readAt
    )

    @Test
    fun unstampedRowsNeedBothStamps() {
        val plan = ReceiptStampPlan.plan(listOf(message("a"), message("b")))
        assertEquals(listOf("a", "b"), plan.needsReadStamp)
        assertEquals(listOf("a", "b"), plan.needsDeliveredStamp)
    }

    @Test
    fun deliveredRowsOnlyNeedTheReadStamp() {
        val plan = ReceiptStampPlan.plan(
            listOf(message("a", deliveredAt = "2026-12-02T00:01:00Z"))
        )
        assertEquals(listOf("a"), plan.needsReadStamp)
        assertTrue(plan.needsDeliveredStamp.isEmpty())
    }

    @Test
    fun fullyStampedRowsNeedNothing() {
        val plan = ReceiptStampPlan.plan(
            listOf(
                message(
                    "a",
                    deliveredAt = "2026-12-02T00:01:00Z",
                    readAt = "2026-12-02T00:02:00Z"
                )
            )
        )
        assertTrue(plan.needsReadStamp.isEmpty())
        assertTrue(plan.needsDeliveredStamp.isEmpty())
    }

    @Test
    fun localOnlyRowsAreNeverStampedOnTheServer() {
        val plan = ReceiptStampPlan.plan(
            listOf(message(LocalChatStore.LOCAL_ID_PREFIX + "tmp-1"))
        )
        assertTrue(plan.needsReadStamp.isEmpty())
        assertTrue(plan.needsDeliveredStamp.isEmpty())
    }

    @Test
    fun chunkingRespectsTheBatchSize() {
        val ids = (1..450).map { "id-$it" }
        val chunks = ReceiptStampPlan.chunked(ids)
        assertEquals(
            listOf(ReceiptStampPlan.CHUNK_SIZE, ReceiptStampPlan.CHUNK_SIZE, 50),
            chunks.map { it.size }
        )
        assertEquals(ids, chunks.flatten())
        assertTrue(ReceiptStampPlan.chunked(emptyList()).isEmpty())
    }
}
