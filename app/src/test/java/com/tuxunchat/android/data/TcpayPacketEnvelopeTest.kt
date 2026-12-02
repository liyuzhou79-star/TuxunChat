package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TcpayPacketEnvelopeTest {

    @Test
    fun `packet envelope round-trips every field`() {
        val encoded = TextEnvelope.encodePacket(
            packetId = "packet-1",
            totalAmount = 100L,
            totalCount = 5,
            kind = "lucky",
            skin = null,
            blessing = "恭喜发财"
        )
        val decoded = TextEnvelope.decode(encoded)
        assertTrue(decoded.isPacket)
        assertFalse(decoded.isGift)
        assertEquals("packet", decoded.kind)
        assertEquals("packet-1", decoded.packetId)
        assertEquals(100L, decoded.packetAmount)
        assertEquals(5, decoded.packetCount)
        assertEquals("lucky", decoded.packetKind)
        assertNull(decoded.packetSkin)
        assertEquals("恭喜发财", decoded.packetBlessing)
    }

    @Test
    fun `gift envelope round-trips the skin`() {
        val decoded = TextEnvelope.decode(
            TextEnvelope.encodePacket(
                packetId = "packet-2",
                totalAmount = 88L,
                totalCount = 1,
                kind = "gift",
                skin = "rocket",
                blessing = "送你"
            )
        )
        assertTrue(decoded.isPacket)
        assertTrue(decoded.isGift)
        assertEquals("gift", decoded.packetKind)
        assertEquals("rocket", decoded.packetSkin)
        assertEquals(88L, decoded.packetAmount)
        assertEquals(1, decoded.packetCount)
    }

    @Test
    fun `the body is a readable fallback for old clients`() {
        // An old client sees no envelope — only this text. It must
        // still say what the message is, and carry the blessing.
        val decoded = TextEnvelope.decode(
            TextEnvelope.encodePacket("packet-3", 50L, 2, "normal", null, "新年快乐")
        )
        assertTrue(decoded.body.startsWith("[红包]"))
        assertTrue(decoded.body.contains("新年快乐"))
        val gift = TextEnvelope.decode(
            TextEnvelope.encodePacket("packet-4", 5L, 1, "gift", "heart", null)
        )
        assertEquals("[礼物]", gift.body)
        val noBlessing = TextEnvelope.decode(
            TextEnvelope.encodePacket("packet-5", 5L, 1, "normal", null, null)
        )
        assertEquals("[红包]", noBlessing.body)
    }

    @Test
    fun `a packet previews and quotes as its kind label only`() {
        val decoded = TextEnvelope.decode(
            TextEnvelope.encodePacket(
                "packet-6", 42L, 3, "lucky", null, "秘密祝福"
            )
        )
        // The blessing never leaks into a list preview or a quote.
        assertEquals("[红包]", decoded.previewSummary("剧透"))
        assertFalse(decoded.previewSummary("剧透").contains("秘密祝福"))
        assertEquals(
            "[红包]",
            TextEnvelope.summarize(
                isVoice = false,
                isImage = false,
                textBody = decoded.body,
                kind = decoded.kind
            )
        )
        val gift = TextEnvelope.decode(
            TextEnvelope.encodePacket(
                "packet-7", 42L, 1, "gift", "star", "秘密祝福"
            )
        )
        assertEquals("[礼物]", gift.previewSummary("剧透"))
        assertEquals(
            "[礼物]",
            TextEnvelope.summarize(
                isVoice = false,
                isImage = false,
                textBody = gift.body,
                kind = gift.kind
            )
        )
    }

    @Test
    fun `plain text is never mistaken for a packet`() {
        val decoded = TextEnvelope.decode("[红包] 88")
        assertFalse(decoded.isPacket)
        assertNull(decoded.packetId)
        val transfer = TextEnvelope.decode(
            TextEnvelope.encodeTransfer("transfer-1", 10L, null)
        )
        assertFalse(transfer.isPacket)
    }
}
