package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupInviteQrContentTest {

    private val token = "0123456789abcdef0123456789abcdef"

    @Test
    fun `build and parse roundtrip`() {
        val link = GroupInviteQrContent.build(token)
        assertEquals("tuxunchat://group/$token", link)
        assertEquals(token, GroupInviteQrContent.parseToken(link))
        assertTrue(GroupInviteQrContent.isOurs(link))
    }

    @Test
    fun `parse tolerates surrounding whitespace`() {
        assertEquals(
            token,
            GroupInviteQrContent.parseToken("  tuxunchat://group/$token \n")
        )
    }

    @Test
    fun `token shape gate is exactly 32 lowercase hex`() {
        assertFalse(GroupInviteQrContent.isValidToken("0123456789abcdef0123456789abcde"))
        assertFalse(GroupInviteQrContent.isValidToken("0123456789abcdef0123456789abcdef0"))
        assertFalse(GroupInviteQrContent.isValidToken("0123456789ABCDEF0123456789ABCDEF"))
        assertFalse(GroupInviteQrContent.isValidToken("0123456789abcdeg0123456789abcdef"))
        assertFalse(GroupInviteQrContent.isValidToken(""))
        assertTrue(GroupInviteQrContent.isValidToken(token))
        assertNull(GroupInviteQrContent.parseToken("tuxunchat://group/0123456789abcdef"))
        assertNull(GroupInviteQrContent.parseToken("tuxunchat://group/$token/extra"))
        assertNull(GroupInviteQrContent.parseToken("tuxunchat://group/$token has space"))
    }

    @Test
    fun `foreign codes and other tuxunchat paths are rejected`() {
        assertNull(GroupInviteQrContent.parseToken("https://example.com/group/$token"))
        assertNull(GroupInviteQrContent.parseToken("WIFI:T:WPA;S:home;P:secret;;"))
        assertNull(GroupInviteQrContent.parseToken("tuxunchat://user/Tuxun"))
        assertNull(GroupInviteQrContent.parseToken("tuxunchat://tcpay/Tuxun"))
        assertNull(GroupInviteQrContent.parseToken("tuxunchat://key/12345678901234567890123456789012"))
        assertNull(GroupInviteQrContent.parseToken("tuxunchat://login/sealedblob"))
        assertNull(GroupInviteQrContent.parseToken("tuxunchat://group/"))
        assertFalse(GroupInviteQrContent.isOurs("hello"))
    }

    @Test
    fun `mutual exclusion with the other four parsers`() {
        // §92.1: a group invite must never be mistaken for a
        // person, a key, a login code or a receive code — and
        // none of those may be mistaken for a group invite.
        val groupCode = "tuxunchat://group/$token"
        assertNull(QrContent.parseIdentifier(groupCode))
        assertNull(TcpayQrContent.parseIdentifier(groupCode))
        assertNull(KeyQrContent.parseCode(groupCode))
        assertNull(LoginQrContent.parseSealed(groupCode))

        val friendCode = "tuxunchat://user/Tuxun"
        val tcpayCode = "tuxunchat://tcpay/Tuxun"
        val keyCode = "tuxunchat://key/12345678901234567890123456789012"
        val loginCode = "tuxunchat://login/sealedblob"
        assertNull(GroupInviteQrContent.parseToken(friendCode))
        assertNull(GroupInviteQrContent.parseToken(tcpayCode))
        assertNull(GroupInviteQrContent.parseToken(keyCode))
        assertNull(GroupInviteQrContent.parseToken(loginCode))
    }
}
