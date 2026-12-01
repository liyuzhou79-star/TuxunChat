package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrContentTest {

    @Test
    fun `build and parse roundtrip`() {
        val content = QrContent.build("zhang_san9")
        assertEquals("tuxunchat://user/zhang_san9", content)
        assertEquals("zhang_san9", QrContent.parseUsername(content))
        assertTrue(QrContent.isOurs(content))
    }

    @Test
    fun `parse tolerates surrounding whitespace`() {
        assertEquals("lisi", QrContent.parseUsername("  tuxunchat://user/lisi \n"))
    }

    @Test
    fun `foreign codes are rejected`() {
        assertNull(QrContent.parseUsername("https://example.com/user/lisi"))
        assertNull(QrContent.parseUsername("WIFI:T:WPA;S:home;P:secret;;"))
        assertNull(QrContent.parseUsername("tuxunchat://group/lisi"))
        assertFalse(QrContent.isOurs("hello"))
    }

    @Test
    fun `malformed payloads are rejected`() {
        assertNull(QrContent.parseUsername("tuxunchat://user/"))
        assertNull(QrContent.parseUsername("tuxunchat://user/ab"))
        assertNull(QrContent.parseUsername("tuxunchat://user/has space"))
        assertNull(QrContent.parseUsername("tuxunchat://user/a/b"))
        assertNull(QrContent.parseUsername("tuxunchat://user/用户名"))
    }
}
