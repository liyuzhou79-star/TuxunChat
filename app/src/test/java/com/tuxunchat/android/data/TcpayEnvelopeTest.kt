package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TcpayEnvelopeTest {

    @Test
    fun `transfer envelope round-trips id amount and note`() {
        val encoded = TextEnvelope.encodeTransfer(
            transferId = "transfer-1",
            amount = 250L,
            note = "请你喝奶茶"
        )
        val decoded = TextEnvelope.decode(encoded)
        assertTrue(decoded.isTransfer)
        assertEquals("transfer", decoded.kind)
        assertEquals("transfer-1", decoded.transferId)
        assertEquals(250L, decoded.transferAmount)
        assertEquals("请你喝奶茶", decoded.transferNote)
    }

    @Test
    fun `transfer envelope without a note still round-trips`() {
        val decoded = TextEnvelope.decode(
            TextEnvelope.encodeTransfer("transfer-2", 10L, null)
        )
        assertTrue(decoded.isTransfer)
        assertEquals("transfer-2", decoded.transferId)
        assertEquals(10L, decoded.transferAmount)
        assertNull(decoded.transferNote)
    }

    @Test
    fun `the body is a readable fallback for old clients`() {
        // An old client sees no envelope — only this text. It must
        // still say what the message is, and carry the note.
        val encoded = TextEnvelope.encodeTransfer(
            transferId = "transfer-3",
            amount = 88L,
            note = "新年快乐"
        )
        val decoded = TextEnvelope.decode(encoded)
        assertTrue(decoded.body.startsWith("[转账]"))
        assertTrue(decoded.body.contains("新年快乐"))
        val noNote = TextEnvelope.decode(
            TextEnvelope.encodeTransfer("transfer-4", 5L, null)
        )
        assertEquals("[转账]", noNote.body)
    }

    @Test
    fun `a transfer previews and quotes as its kind label only`() {
        val decoded = TextEnvelope.decode(
            TextEnvelope.encodeTransfer("transfer-5", 42L, "秘密备注")
        )
        // The note never leaks into a list preview or a quote.
        assertEquals("[转账]", decoded.previewSummary("剧透"))
        assertFalse(decoded.previewSummary("剧透").contains("秘密备注"))
        assertEquals(
            "[转账]",
            TextEnvelope.summarize(
                isVoice = false,
                isImage = false,
                textBody = decoded.body,
                kind = decoded.kind
            )
        )
    }

    @Test
    fun `plain text is never mistaken for a transfer`() {
        val decoded = TextEnvelope.decode("[转账] 88")
        assertFalse(decoded.isTransfer)
        assertNull(decoded.transferId)
    }
}
