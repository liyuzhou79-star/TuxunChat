package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The order-code payload (§167.3): `tuxunchat://pay?code=<32 hex>`.
 * The code carries only the order pointer — the parser's only job
 * is shape: exactly 32 lowercase hex chars, behind our own prefix
 * or bare. Everything the confirm page shows comes from the server.
 */
class OrderCodeContentTest {

    private val code = "0123456789abcdef0123456789abcdef"

    @Test
    fun `build and parse roundtrip for link and bare code`() {
        val link = OrderCodeContent.build(code)
        assertEquals("tuxunchat://pay?code=$code", link)
        assertEquals(code, OrderCodeContent.parseCode(link))
        assertTrue(OrderCodeContent.isOurs(link))
        // The manual-entry card takes the bare code too.
        assertEquals(code, OrderCodeContent.parseCode(code))
        assertTrue(OrderCodeContent.isOurs(code))
    }

    @Test
    fun `parse tolerates surrounding whitespace`() {
        assertEquals(
            code,
            OrderCodeContent.parseCode("  tuxunchat://pay?code=$code \n")
        )
        assertEquals(code, OrderCodeContent.parseCode("  $code  "))
    }

    @Test
    fun `short and long codes are rejected`() {
        assertNull(OrderCodeContent.parseCode(code.dropLast(1)))
        assertNull(OrderCodeContent.parseCode(code + "a"))
        assertNull(OrderCodeContent.parseCode("tuxunchat://pay?code=" + code.dropLast(1)))
        assertNull(OrderCodeContent.parseCode("tuxunchat://pay?code=" + code + "a"))
    }

    @Test
    fun `non-hex characters are rejected`() {
        assertNull(OrderCodeContent.parseCode("0123456789abcdef0123456789abcdeg"))
        assertNull(OrderCodeContent.parseCode("0123456789abcdef0123456789abcde-"))
        assertNull(
            OrderCodeContent.parseCode(
                "tuxunchat://pay?code=0123456789abcdef0123456789abcdeg"
            )
        )
    }

    @Test
    fun `uppercase hex is rejected`() {
        // The server prints encode(gen_random_bytes(16), 'hex'):
        // lowercase only. Uppercase here is a copying mistake,
        // and the page says so instead of guessing.
        assertNull(OrderCodeContent.parseCode(code.uppercase()))
        assertNull(
            OrderCodeContent.parseCode("tuxunchat://pay?code=" + code.uppercase())
        )
        assertFalse(OrderCodeContent.isValidCode("0123456789ABCDEF0123456789ABCDEF"))
    }

    @Test
    fun `other tuxunchat paths are rejected`() {
        // Mutual exclusion (§75.2): one payload, one branch.
        assertNull(OrderCodeContent.parseCode("tuxunchat://tcpay/lisi"))
        assertNull(OrderCodeContent.parseCode("tuxunchat://tcpay/lisi:50"))
        assertNull(OrderCodeContent.parseCode("tuxunchat://user/lisi"))
        assertNull(OrderCodeContent.parseCode("tuxunchat://key/12345678"))
        assertNull(OrderCodeContent.parseCode("tuxunchat://login/abc"))
        assertNull(OrderCodeContent.parseCode("tuxunchat://group/abc123"))
        assertNull(OrderCodeContent.parseCode("tuxunchat://appreciate/user-1"))
    }

    @Test
    fun `foreign codes are rejected`() {
        assertNull(OrderCodeContent.parseCode("https://example.com/pay?code=$code"))
        assertNull(OrderCodeContent.parseCode("WIFI:T:WPA;S:home;P:secret;;"))
        assertNull(OrderCodeContent.parseCode("tuxunchat://pay?code="))
        assertNull(OrderCodeContent.parseCode("tuxunchat://pay?amount=50"))
    }

    @Test
    fun `empty content is rejected`() {
        assertNull(OrderCodeContent.parseCode(""))
        assertNull(OrderCodeContent.parseCode("   "))
        assertFalse(OrderCodeContent.isValidCode(""))
    }
}
