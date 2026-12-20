package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The TXBot pairing payload (§170.3):
 * `tuxunchat://txbot/pair?v=1&sid=<uuid>&code=<64 hex>`.
 * The payload carries only a session pointer and a one-time
 * code — the parser's only job is shape. Everything the
 * confirm page shows comes from the server preview.
 */
class TxBotQrContentTest {

    private val sid = "123e4567-e89b-42d3-a456-426614174000"
    private val code =
        "0123456789abcdef0123456789abcdef" +
            "0123456789abcdef0123456789abcdef"

    @Test
    fun `build and parse roundtrip`() {
        val link = TxBotQrContent.build(sid, code)
        assertEquals(
            "tuxunchat://txbot/pair?v=1&sid=$sid&code=$code", link
        )
        assertEquals(TxBotQrContent.Pair(sid, code), TxBotQrContent.parse(link))
        assertTrue(TxBotQrContent.isOurs(link))
    }

    @Test
    fun `parse tolerates surrounding whitespace`() {
        assertEquals(
            TxBotQrContent.Pair(sid, code),
            TxBotQrContent.parse("  ${TxBotQrContent.build(sid, code)} \n")
        )
    }

    @Test
    fun `uppercase code and sid are rejected`() {
        assertNull(
            TxBotQrContent.parse(
                "tuxunchat://txbot/pair?v=1&sid=$sid&code=${code.uppercase()}"
            )
        )
        assertNull(
            TxBotQrContent.parse(
                "tuxunchat://txbot/pair?v=1&sid=${sid.uppercase()}&code=$code"
            )
        )
    }

    @Test
    fun `short long and non-hex codes are rejected`() {
        assertNull(
            TxBotQrContent.parse(
                "tuxunchat://txbot/pair?v=1&sid=$sid&code=${code.dropLast(1)}"
            )
        )
        assertNull(
            TxBotQrContent.parse(
                "tuxunchat://txbot/pair?v=1&sid=$sid&code=${code}0"
            )
        )
        assertNull(
            TxBotQrContent.parse(
                "tuxunchat://txbot/pair?v=1&sid=$sid&code=${"g".repeat(64)}"
            )
        )
    }

    @Test
    fun `malformed sid is rejected`() {
        assertNull(
            TxBotQrContent.parse(
                "tuxunchat://txbot/pair?v=1&sid=not-a-uuid&code=$code"
            )
        )
        assertNull(
            TxBotQrContent.parse(
                "tuxunchat://txbot/pair?v=1&sid=${sid.replace("-", "")}&code=$code"
            )
        )
    }

    @Test
    fun `extra parameters and wrong version are rejected`() {
        assertNull(
            TxBotQrContent.parse(
                "${TxBotQrContent.build(sid, code)}&name=official"
            )
        )
        assertNull(
            TxBotQrContent.parse(
                "tuxunchat://txbot/pair?v=2&sid=$sid&code=$code"
            )
        )
        assertNull(
            TxBotQrContent.parse(
                "tuxunchat://txbot/pair?sid=$sid&code=$code"
            )
        )
    }

    @Test
    fun `lookalikes are ours but do not parse`() {
        // The scan page must show the invalid-code card for
        // these, never the foreign card with the raw text.
        val lookalikes = listOf(
            "tuxunchat://txbot/pair?v=1&sid=$sid&code=short",
            "tuxunchat://txbot/anything",
            "tuxunchat://txbot/"
        )
        for (text in lookalikes) {
            assertTrue(text, TxBotQrContent.isOurs(text))
            assertNull(text, TxBotQrContent.parse(text))
        }
    }

    @Test
    fun `foreign codes are not ours`() {
        assertFalse(TxBotQrContent.isOurs("https://example.com"))
        assertFalse(TxBotQrContent.isOurs("tuxunchat://user/someone"))
        assertFalse(TxBotQrContent.isOurs("tuxunchat://pay?code=$code"))
        assertNull(TxBotQrContent.parse("https://example.com"))
    }
}
