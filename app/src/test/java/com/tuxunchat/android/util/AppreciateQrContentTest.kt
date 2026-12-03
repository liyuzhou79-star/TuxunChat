package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §121.18: the appreciation QR payload — `tuxunchat://appreciate/<userId>`.
 * Its own prefix, its own parser: it must never be mistaken for a
 * person, a key, a login code or a receive code, and none of those
 * may be mistaken for an appreciation code.
 */
class AppreciateQrContentTest {

    @Test
    fun `build and parse roundtrip`() {
        val userId = "707e5770-64b8-4137-b674-8ffcb6d116d6"
        val content = AppreciateQrContent.build(userId)
        assertEquals("tuxunchat://appreciate/$userId", content)
        assertEquals(userId, AppreciateQrContent.parseUserId(content))
        assertTrue(AppreciateQrContent.isOurs(content))
    }

    @Test
    fun `foreign codes and other tuxunchat paths are rejected`() {
        assertNull(AppreciateQrContent.parseUserId("https://example.com/appreciate/x"))
        assertNull(AppreciateQrContent.parseUserId("WIFI:T:WPA;S:home;P:secret;;"))
        assertNull(AppreciateQrContent.parseUserId("tuxunchat://user/Tuxun"))
        assertNull(AppreciateQrContent.parseUserId("tuxunchat://tcpay/Tuxun"))
        assertNull(AppreciateQrContent.parseUserId("tuxunchat://tcpay/Tuxun:100"))
        assertNull(AppreciateQrContent.parseUserId("tuxunchat://appreciate/"))
        assertNull(AppreciateQrContent.parseUserId("tuxunchat://appreciate/a/b"))
        assertNull(AppreciateQrContent.parseUserId("tuxunchat://appreciate/has space"))
        assertFalse(AppreciateQrContent.isOurs("hello"))
    }

    @Test
    fun `mutual exclusion with the receive-code and friend parsers`() {
        val appreciate = "tuxunchat://appreciate/707e5770-64b8-4137-b674-8ffcb6d116d6"
        assertNull(QrContent.parseIdentifier(appreciate))
        assertNull(TcpayQrContent.parseIdentifier(appreciate))
        assertNull(TcpayQrContent.parseFixed(appreciate))

        assertNull(AppreciateQrContent.parseUserId("tuxunchat://tcpay/Tuxun"))
        assertNull(AppreciateQrContent.parseUserId("tuxunchat://user/Tuxun"))
    }
}
