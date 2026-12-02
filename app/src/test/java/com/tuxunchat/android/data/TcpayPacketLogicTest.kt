package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The TCPay packet logic (§86): normal-share splitting, the lucky
 * draw's bounds, the send-form verdicts and the packet lifecycle.
 * All pure — the server re-checks everything, but these are the
 * numbers the pages show before the round trip.
 */
class TcpayPacketLogicTest {

    @Test
    fun `normal shares always add up to the total`() {
        // The remainder lands on the last share, exactly like the
        // server's claim function — the sum must never drift.
        assertEquals(listOf(33L, 33L, 34L), TcpayLogic.splitNormal(100L, 3))
        assertEquals(listOf(50L, 50L), TcpayLogic.splitNormal(100L, 2))
        assertEquals(listOf(7L), TcpayLogic.splitNormal(7L, 1))
        assertEquals(listOf(1L, 1L, 1L, 1L, 1L), TcpayLogic.splitNormal(5L, 5))
        assertEquals(listOf(2L, 2L, 2L, 2L, 2L), TcpayLogic.splitNormal(10L, 5))
        for (total in listOf(1L, 7L, 100L, 1999L, 2000L)) {
            for (count in 1..7) {
                val shares = TcpayLogic.splitNormal(total, count)
                assertEquals(count, shares.size)
                assertEquals(total, shares.sum())
                // Every share is at least 1 coin exactly when the
                // total covers the share count — checkPacket blocks
                // the short case before it can be sent, so the
                // division itself only promises the sum below that.
                if (total >= count) {
                    assertTrue(shares.all { it >= 1L })
                }
            }
        }
    }

    @Test
    fun `normal split rejects nonsense`() {
        assertTrue(TcpayLogic.splitNormal(0L, 3).isEmpty())
        assertTrue(TcpayLogic.splitNormal(100L, 0).isEmpty())
        assertTrue(TcpayLogic.splitNormal(-5L, 2).isEmpty())
    }

    @Test
    fun `lucky bounds follow the double-mean rule`() {
        // 100 coins, 5 shares left: at most 40, at least 1.
        assertEquals(40L, TcpayLogic.luckyMax(100L, 5))
        // 10 coins, 5 left: the 2x mean is 4, and the tail must
        // still get 1 coin each — the cap is the tighter of the two.
        assertEquals(4L, TcpayLogic.luckyMax(10L, 5))
        // Last share takes everything that is left.
        assertEquals(37L, TcpayLogic.luckyMax(37L, 1))
        // 2 coins, 2 left: only 1 is safe for this share.
        assertEquals(1L, TcpayLogic.luckyMax(2L, 2))
        assertEquals(1L, TcpayLogic.luckyMax(0L, 3))
        assertEquals(1L, TcpayLogic.luckyMax(10L, 0))
    }

    @Test
    fun `packet check covers every client-side verdict`() {
        assertEquals(
            TcpayLogic.PacketCheck.EMPTY,
            TcpayLogic.checkPacket(null, 2, TcpayLogic.PacketKind.NORMAL, 100L, 5)
        )
        assertEquals(
            TcpayLogic.PacketCheck.EMPTY,
            TcpayLogic.checkPacket(100L, null, TcpayLogic.PacketKind.NORMAL, 100L, 5)
        )
        assertEquals(
            TcpayLogic.PacketCheck.NOT_POSITIVE,
            TcpayLogic.checkPacket(0L, 2, TcpayLogic.PacketKind.NORMAL, 100L, 5)
        )
        assertEquals(
            TcpayLogic.PacketCheck.NOT_POSITIVE,
            TcpayLogic.checkPacket(100L, 0, TcpayLogic.PacketKind.NORMAL, 100L, 5)
        )
        assertEquals(
            TcpayLogic.PacketCheck.OVER_TOTAL_MAX,
            TcpayLogic.checkPacket(2001L, 2, TcpayLogic.PacketKind.NORMAL, 5000L, 5)
        )
        assertEquals(
            TcpayLogic.PacketCheck.TOO_SMALL,
            TcpayLogic.checkPacket(3L, 5, TcpayLogic.PacketKind.LUCKY, 100L, 5)
        )
        assertEquals(
            TcpayLogic.PacketCheck.TOO_SMALL,
            TcpayLogic.checkPacket(3L, 5, TcpayLogic.PacketKind.NORMAL, 100L, 5)
        )
        assertEquals(
            TcpayLogic.PacketCheck.OK,
            TcpayLogic.checkPacket(5L, 5, TcpayLogic.PacketKind.LUCKY, 100L, 5)
        )
        assertEquals(
            TcpayLogic.PacketCheck.COUNT_OVER_GROUP,
            TcpayLogic.checkPacket(100L, 6, TcpayLogic.PacketKind.NORMAL, 500L, 5)
        )
        assertEquals(
            TcpayLogic.PacketCheck.OK,
            TcpayLogic.checkPacket(100L, 5, TcpayLogic.PacketKind.NORMAL, 500L, 5)
        )
        assertEquals(
            TcpayLogic.PacketCheck.COUNT_INVALID,
            TcpayLogic.checkPacket(100L, 2, TcpayLogic.PacketKind.GIFT, 500L, null)
        )
        assertEquals(
            TcpayLogic.PacketCheck.OVER_BALANCE,
            TcpayLogic.checkPacket(500L, 1, TcpayLogic.PacketKind.NORMAL, 100L, null)
        )
        assertEquals(
            TcpayLogic.PacketCheck.OK,
            TcpayLogic.checkPacket(100L, 1, TcpayLogic.PacketKind.NORMAL, 100L, null)
        )
        assertEquals(
            TcpayLogic.PacketCheck.OK,
            TcpayLogic.checkPacket(2000L, 10, TcpayLogic.PacketKind.LUCKY, 2000L, 10)
        )
    }

    @Test
    fun `packet kind and status parse honestly`() {
        assertEquals(TcpayLogic.PacketKind.LUCKY, TcpayLogic.packetKindOf("lucky"))
        assertEquals(TcpayLogic.PacketKind.GIFT, TcpayLogic.packetKindOf("gift"))
        assertEquals(TcpayLogic.PacketKind.NORMAL, TcpayLogic.packetKindOf("normal"))
        assertEquals(TcpayLogic.PacketKind.NORMAL, TcpayLogic.packetKindOf("weird"))
        assertEquals(TcpayLogic.PacketKind.NORMAL, TcpayLogic.packetKindOf(null))
        assertEquals(TcpayLogic.PacketStatus.ACTIVE, TcpayLogic.packetStatusOf("active"))
        assertEquals(TcpayLogic.PacketStatus.DRAINED, TcpayLogic.packetStatusOf("drained"))
        assertEquals(TcpayLogic.PacketStatus.CLOSED, TcpayLogic.packetStatusOf("closed"))
        assertEquals(TcpayLogic.PacketStatus.UNKNOWN, TcpayLogic.packetStatusOf("weird"))
        assertEquals(TcpayLogic.PacketStatus.UNKNOWN, TcpayLogic.packetStatusOf(null))
    }

    @Test
    fun `an active packet flips to closed once its expiry passes`() {
        assertEquals(
            TcpayLogic.PacketStatus.CLOSED,
            TcpayLogic.displayPacketStatus(
                TcpayLogic.PacketStatus.ACTIVE, 1000L, 1001L
            )
        )
        assertEquals(
            TcpayLogic.PacketStatus.ACTIVE,
            TcpayLogic.displayPacketStatus(
                TcpayLogic.PacketStatus.ACTIVE, 1000L, 999L
            )
        )
        // Settled states never flip back.
        assertEquals(
            TcpayLogic.PacketStatus.DRAINED,
            TcpayLogic.displayPacketStatus(
                TcpayLogic.PacketStatus.DRAINED, 1000L, 99999L
            )
        )
        assertEquals(
            TcpayLogic.PacketStatus.CLOSED,
            TcpayLogic.displayPacketStatus(
                TcpayLogic.PacketStatus.CLOSED, 1000L, 999L
            )
        )
    }

    @Test
    fun `gift skins round-trip by key`() {
        assertEquals(
            TcpayLogic.GiftSkin.ROCKET,
            TcpayLogic.GiftSkin.ofKey("rocket")
        )
        assertEquals(
            TcpayLogic.GiftSkin.FLOWER,
            TcpayLogic.GiftSkin.ofKey("flower")
        )
        // Unknown keys fall back to the first skin, never crash.
        assertEquals(TcpayLogic.GiftSkin.FLOWER, TcpayLogic.GiftSkin.ofKey("weird"))
        assertEquals(TcpayLogic.GiftSkin.FLOWER, TcpayLogic.GiftSkin.ofKey(null))
        assertEquals(6, TcpayLogic.GiftSkin.entries.size)
        assertEquals(
            setOf("flower", "cake", "star", "trophy", "heart", "rocket"),
            TcpayLogic.GiftSkin.entries.map { it.key }.toSet()
        )
    }

    @Test
    fun `packet caps are the tentative design values`() {
        // §86.0: same tentative family as the v1 caps — the server
        // constants and these move together.
        assertEquals(2000L, TcpayLogic.MAX_PACKET_TOTAL)
    }
}
