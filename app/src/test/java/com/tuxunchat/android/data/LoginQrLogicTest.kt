package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** §75.5: the two-in-one login code payload seal/open contract. */
class LoginQrLogicTest {

    private val payload = LoginQrLogic.Payload(
        email = "someone@tuxunboke.cc.cd",
        password = "account-password-1",
        code = "12345678901234567890123456789012"
    )

    @Test
    fun sealOpenRoundTrips() {
        val sealed = LoginQrLogic.seal(payload, "code-password")
        assertEquals(payload, LoginQrLogic.open(sealed, "code-password"))
    }

    @Test
    fun wrongPasswordOpensNothing() {
        val sealed = LoginQrLogic.seal(payload, "code-password")
        assertNull(LoginQrLogic.open(sealed, "other-password"))
        assertNull(LoginQrLogic.open(sealed, ""))
    }

    @Test
    fun sealedPayloadSurvivesTheQrContentShape() {
        // The QR text is prefix + the raw KeyBackup blob, whose
        // standard Base64 may contain '+' and '/'; the content
        // parser must hand it back byte-for-byte (§75.5 fix).
        val sealed = LoginQrLogic.seal(payload, "code-password")
        val content = com.tuxunchat.android.util.LoginQrContent.build(sealed)
        val parsed = com.tuxunchat.android.util.LoginQrContent.parseSealed(content)
        assertEquals(sealed, parsed)
        assertEquals(payload, LoginQrLogic.open(parsed!!, "code-password"))
    }

    @Test
    fun tamperedOrForeignContentOpensNothing() {
        assertNull(LoginQrLogic.open("TCKB1:garbage", "code-password"))
        assertNull(LoginQrLogic.open("not a blob at all", "code-password"))
        assertNull(LoginQrLogic.open("", "code-password"))
    }
}
