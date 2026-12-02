package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §75.2/§75.5: the three QR shapes are mutually exclusive — a
 * friend code is never a key, a key is never a login code, and
 * none of them parses as another, in either direction.
 */
class AccountQrContentTest {

    private val code = "12345678901234567890123456789012"

    @Test
    fun keyCodeRoundTrips() {
        val content = KeyQrContent.build(code)
        assertEquals(code, KeyQrContent.parseCode(content))
        assertTrue(KeyQrContent.isOurs(content))
    }

    @Test
    fun keyCodeAcceptsGroupedDigits() {
        val grouped = "1234 5678 9012 3456 7890 1234 5678 9012"
        assertEquals(code, KeyQrContent.parseCode("tuxunchat://key/$grouped"))
    }

    @Test
    fun parsersAreMutuallyExclusive() {
        val friend = QrContent.build("SomeUser1")
        val key = KeyQrContent.build(code)
        val login = LoginQrContent.build("TCKB1abcDEF123+/==")

        // Friend parser sees only the friend code.
        assertEquals("SomeUser1", QrContent.parseIdentifier(friend))
        assertNull(QrContent.parseIdentifier(key))
        assertNull(QrContent.parseIdentifier(login))

        // Key parser sees only the key code.
        assertEquals(code, KeyQrContent.parseCode(key))
        assertNull(KeyQrContent.parseCode(friend))
        assertNull(KeyQrContent.parseCode(login))

        // Login parser sees only the login code.
        assertEquals("TCKB1abcDEF123+/==", LoginQrContent.parseSealed(login))
        assertNull(LoginQrContent.parseSealed(friend))
        assertNull(LoginQrContent.parseSealed(key))
    }

    @Test
    fun loginParserRejectsNonBase64() {
        assertNull(LoginQrContent.parseSealed("tuxunchat://login/"))
        assertNull(LoginQrContent.parseSealed("tuxunchat://login/a b"))
        assertNull(LoginQrContent.parseSealed("tuxunchat://login/a:b"))
        assertFalse(LoginQrContent.isOurs("https://example.com/login/abc"))
        // Standard Base64 DOES include '+' and '/': a real sealed
        // blob containing them must still parse.
        assertEquals(
            "ab/cd+ef==",
            LoginQrContent.parseSealed("tuxunchat://login/ab/cd+ef==")
        )
    }

    @Test
    fun keyParserRejectsNonCodes() {
        assertNull(KeyQrContent.parseCode("tuxunchat://key/1234"))
        assertNull(KeyQrContent.parseCode("tuxunchat://key/"))
        assertNull(KeyQrContent.parseCode("12345678901234567890123456789012"))
    }
}
