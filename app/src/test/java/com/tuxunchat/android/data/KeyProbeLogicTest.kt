package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §46 F2: the stale-key probe set is the peer's NEWEST text rows,
 * bounded — never the whole history scanned from the oldest.
 */
class KeyProbeLogicTest {

    private fun message(
        id: String,
        senderId: String,
        msgType: String = MessageRow.TYPE_TEXT,
        createdMs: Long = 0L
    ) = LocalMessage(
        id = id,
        senderId = senderId,
        recipientId = if (senderId == "me") "peer" else "me",
        msgType = msgType,
        ciphertext = "cipher-$id",
        createdAt = "2026-12-02T00:00:00Z",
        createdMs = createdMs
    )

    @Test
    fun probeTakesOnlyThePeersNewestTextRows() {
        val rows = (1..25).map { i ->
            message("m$i", senderId = "peer", createdMs = i.toLong())
        }
        val probe = KeyProbeLogic.probeSlice(rows, "peer")
        assertEquals(KeyProbeLogic.MAX_PROBE, probe.size)
        assertEquals("m16", probe.first().id)
        assertEquals("m25", probe.last().id)
    }

    @Test
    fun probeSkipsMyRowsAndMediaRows() {
        val rows = listOf(
            message("a", senderId = "peer", createdMs = 1),
            message("b", senderId = "me", createdMs = 2),
            message("c", senderId = "peer", msgType = MessageRow.TYPE_IMAGE, createdMs = 3),
            message("d", senderId = "peer", createdMs = 4)
        )
        val probe = KeyProbeLogic.probeSlice(rows, "peer")
        assertEquals(listOf("a", "d"), probe.map { it.id })
    }

    @Test
    fun probeIsEmptyWhenThePeerSentNoText() {
        val rows = listOf(
            message("a", senderId = "me", createdMs = 1),
            message("b", senderId = "peer", msgType = MessageRow.TYPE_IMAGE, createdMs = 2)
        )
        assertTrue(KeyProbeLogic.probeSlice(rows, "peer").isEmpty())
        assertTrue(KeyProbeLogic.probeSlice(emptyList(), "peer").isEmpty())
    }

    @Test
    fun probeKeepsEverythingWhenFewRowsExist() {
        val rows = (1..3).map { i ->
            message("m$i", senderId = "peer", createdMs = i.toLong())
        }
        assertEquals(
            listOf("m1", "m2", "m3"),
            KeyProbeLogic.probeSlice(rows, "peer").map { it.id }
        )
    }
}
