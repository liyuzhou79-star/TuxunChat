package com.tuxunchat.android.crypto

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FingerprintTest {

    @Test
    fun knownVector_sha256OfAbc() {
        // SHA-256("abc") is a published test vector.
        val hex = PublicKeyFingerprint.fingerprintHex("abc".toByteArray(Charsets.US_ASCII))
        assertEquals(
            "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD",
            hex
        )
    }

    @Test
    fun grouped_format() {
        val key = ByteArray(32) { it.toByte() }
        val grouped = PublicKeyFingerprint.grouped(key)
        assertEquals(16, grouped.split(" ").size)
        assertTrue(grouped.split(" ").all { it.length == 4 })
        // Grouping must be the plain fingerprint hex with spaces inserted.
        assertEquals(
            PublicKeyFingerprint.fingerprintHex(key),
            grouped.replace(" ", "")
        )
    }

    @Test
    fun ofBase64_validAndInvalid() {
        val b64 = Base64.getEncoder().encodeToString("abc".toByteArray(Charsets.US_ASCII))
        assertEquals(
            "BA78 16BF 8F01 CFEA 4141 40DE 5DAE 2223 " +
                "B003 61A3 9617 7A9C B410 FF61 F200 15AD",
            PublicKeyFingerprint.ofBase64(b64)
        )
        assertNull(PublicKeyFingerprint.ofBase64("!!!not-base64!!!"))
        assertNull(PublicKeyFingerprint.ofBase64(""))
    }
}
