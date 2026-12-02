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
        assertEquals("zhang_san9", QrContent.parseIdentifier(content))
        assertTrue(QrContent.isOurs(content))
    }

    @Test
    fun `parse tolerates surrounding whitespace`() {
        assertEquals("lisi", QrContent.parseIdentifier("  tuxunchat://user/lisi \n"))
    }

    @Test
    fun `foreign codes are rejected`() {
        assertNull(QrContent.parseIdentifier("https://example.com/user/lisi"))
        assertNull(QrContent.parseIdentifier("WIFI:T:WPA;S:home;P:secret;;"))
        assertNull(QrContent.parseIdentifier("tuxunchat://group/lisi"))
        assertFalse(QrContent.isOurs("hello"))
    }

    @Test
    fun `malformed payloads are rejected`() {
        assertNull(QrContent.parseIdentifier("tuxunchat://user/"))
        assertNull(QrContent.parseIdentifier("tuxunchat://user/has space"))
        assertNull(QrContent.parseIdentifier("tuxunchat://user/a/b"))
        assertNull(QrContent.parseIdentifier("tuxunchat://user/用户名"))
        assertNull(QrContent.parseIdentifier("tuxunchat://user/waytoolongidentifier12345"))
    }

    // ---- §59.11 addendum: dual-generation identifiers ----

    @Test
    fun `new generation tchatid payloads parse`() {
        // Short TChatIDs (1–16 alnum) were NOT valid usernames
        // (min 3 chars) — the dual-shape parse accepts them now.
        assertEquals("ab", QrContent.parseIdentifier("tuxunchat://user/ab"))
        assertEquals("A1", QrContent.parseIdentifier("tuxunchat://user/A1"))
        assertEquals(
            "Tuxun2026",
            QrContent.parseIdentifier("tuxunchat://user/Tuxun2026")
        )
    }

    @Test
    fun `legacy payloads still parse`() {
        // Username-shaped (incl. underscore legacy TChatIDs).
        assertEquals("zhang_san9", QrContent.parseIdentifier("tuxunchat://user/zhang_san9"))
        assertEquals("_0001", QrContent.parseIdentifier("tuxunchat://user/_0001"))
        assertEquals("zjz", QrContent.parseIdentifier("tuxunchat://user/zjz"))
    }

    @Test
    fun `friend code id prefers the tchatid`() {
        assertEquals("Tuxun", QrContent.friendCodeId("Tuxun", "tuxun_internal"))
        assertEquals("zjz", QrContent.friendCodeId(null, "zjz"))
        assertEquals("zjz", QrContent.friendCodeId("  ", "zjz"))
        assertEquals("Ab12", QrContent.friendCodeId(" Ab12 ", "ignored"))
    }
}
