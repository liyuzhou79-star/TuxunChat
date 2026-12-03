package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TcpayQrContentTest {

    @Test
    fun `build and parse roundtrip for both generations`() {
        // New codes carry the TChatID, old codes the username —
        // the parser accepts either shape, like the friend code.
        val byTchat = TcpayQrContent.build("Tuxun")
        assertEquals("tuxunchat://tcpay/Tuxun", byTchat)
        assertEquals("Tuxun", TcpayQrContent.parseIdentifier(byTchat))
        assertTrue(TcpayQrContent.isOurs(byTchat))

        val byName = TcpayQrContent.build("zhang_san9")
        assertEquals("zhang_san9", TcpayQrContent.parseIdentifier(byName))
    }

    @Test
    fun `parse tolerates surrounding whitespace`() {
        assertEquals(
            "lisi",
            TcpayQrContent.parseIdentifier("  tuxunchat://tcpay/lisi \n")
        )
    }

    @Test
    fun `foreign codes and other tuxunchat paths are rejected`() {
        assertNull(TcpayQrContent.parseIdentifier("https://example.com/tcpay/lisi"))
        assertNull(TcpayQrContent.parseIdentifier("WIFI:T:WPA;S:home;P:secret;;"))
        assertNull(TcpayQrContent.parseIdentifier("tuxunchat://user/lisi"))
        assertNull(TcpayQrContent.parseIdentifier("tuxunchat://key/12345678"))
        assertNull(TcpayQrContent.parseIdentifier("tuxunchat://login/abc"))
        assertNull(TcpayQrContent.parseIdentifier("tuxunchat://tcpay/"))
        assertNull(TcpayQrContent.parseIdentifier("tuxunchat://tcpay/a/b"))
        assertNull(TcpayQrContent.parseIdentifier("tuxunchat://tcpay/has space"))
        assertFalse(TcpayQrContent.isOurs("hello"))
    }

    @Test
    fun `mutual exclusion with the other three parsers`() {
        // §75.2: a receive code must never be mistaken for a person,
        // a key or a login code — and none of those may be mistaken
        // for a receive code.
        val tcpayCode = "tuxunchat://tcpay/Tuxun"
        assertNull(QrContent.parseIdentifier(tcpayCode))
        assertNull(KeyQrContent.parseCode(tcpayCode))
        assertNull(LoginQrContent.parseSealed(tcpayCode))

        val friendCode = "tuxunchat://user/Tuxun"
        val keyCode = "tuxunchat://key/12345678901234567890123456789012"
        val loginCode = "tuxunchat://login/sealedblob"
        assertNull(TcpayQrContent.parseIdentifier(friendCode))
        assertNull(TcpayQrContent.parseIdentifier(keyCode))
        assertNull(TcpayQrContent.parseIdentifier(loginCode))
    }

    // ---------- §121.8: the fixed-amount receive code ----------

    @Test
    fun `fixed code roundtrips with its amount`() {
        val content = TcpayQrContent.buildFixed("Tuxun", 100L)
        assertEquals("tuxunchat://tcpay/Tuxun:100", content)
        assertEquals("Tuxun" to 100L, TcpayQrContent.parseFixed(content))
    }

    @Test
    fun `fixed code accepts the whole single-receive range`() {
        assertEquals("lisi" to 1L, TcpayQrContent.parseFixed("tuxunchat://tcpay/lisi:1"))
        assertEquals(
            "lisi" to 1000L,
            TcpayQrContent.parseFixed("tuxunchat://tcpay/lisi:1000")
        )
    }

    @Test
    fun `plain codes are not fixed codes`() {
        assertNull(TcpayQrContent.parseFixed("tuxunchat://tcpay/Tuxun"))
        assertNull(TcpayQrContent.parseFixed("tuxunchat://tcpay/"))
    }

    @Test
    fun `fixed code rejects out-of-range and malformed amounts`() {
        assertNull(TcpayQrContent.parseFixed("tuxunchat://tcpay/lisi:0"))
        assertNull(TcpayQrContent.parseFixed("tuxunchat://tcpay/lisi:1001"))
        assertNull(TcpayQrContent.parseFixed("tuxunchat://tcpay/lisi:abc"))
        assertNull(TcpayQrContent.parseFixed("tuxunchat://tcpay/lisi:"))
        assertNull(TcpayQrContent.parseFixed("tuxunchat://tcpay/lisi:10.5"))
        assertNull(TcpayQrContent.parseFixed("tuxunchat://tcpay/:100"))
        assertNull(TcpayQrContent.parseFixed("tuxunchat://tcpay/a/b:100"))
        assertNull(TcpayQrContent.parseFixed("tuxunchat://tcpay/has space:100"))
        assertNull(TcpayQrContent.parseFixed("https://example.com/tcpay/lisi:100"))
    }

    @Test
    fun `the plain parser rejects the fixed shape`() {
        // The ":amount" suffix is not a valid identifier, so the
        // plain path never swallows a fixed code — the scanner and
        // the deep-link gate must check parseFixed first.
        assertNull(TcpayQrContent.parseIdentifier("tuxunchat://tcpay/Tuxun:100"))
        assertFalse(TcpayQrContent.isOurs("tuxunchat://tcpay/Tuxun:100"))
    }
}
