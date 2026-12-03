package com.tuxunchat.android.crypto

import com.goterl.lazysodium.LazySodiumJava
import com.goterl.lazysodium.SodiumJava
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatExportCryptoTest {

    private val sodium = LazySodiumJava(SodiumJava()).sodium
    private val crypto = ChatExportCrypto(sodium)
    private val plain = "聊天记录导出测试 payload 123".toByteArray(Charsets.UTF_8)

    @Test
    fun roundtrip_recoversPlaintext() {
        val sealed = crypto.seal(plain, "correct horse 6")
        val back = crypto.open(sealed, "correct horse 6")
        assertArrayEquals(plain, back)
    }

    @Test
    fun wrongPassword_returnsNull() {
        val sealed = crypto.seal(plain, "right-password")
        assertNull(crypto.open(sealed, "wrong-password"))
    }

    @Test
    fun emptyPassword_returnsNullOnOpen() {
        val sealed = crypto.seal(plain, "right-password")
        assertNull(crypto.open(sealed, ""))
    }

    @Test
    fun tamperedFile_returnsNull() {
        val sealed = crypto.seal(plain, "pw123456")
        val chars = sealed.toCharArray()
        val mid = chars.size / 2
        chars[mid] = if (chars[mid] == 'A') 'B' else 'A'
        assertNull(crypto.open(String(chars), "pw123456"))
    }

    @Test
    fun garbageText_isNotAnExport_andOpensNull() {
        assertFalse(ChatExportCrypto.isExportText("hello world, not base64 at all!!!"))
        assertFalse(ChatExportCrypto.isExportText(""))
        assertNull(crypto.open("hello world, not base64 at all!!!", "pw123456"))
        // Valid Base64 but not our magic.
        val foreign = java.util.Base64.getEncoder()
            .encodeToString(ByteArray(80) { 7 })
        assertFalse(ChatExportCrypto.isExportText(foreign))
        assertNull(crypto.open(foreign, "pw123456"))
    }

    @Test
    fun sealedText_isRecognisedAsExport() {
        val sealed = crypto.seal(plain, "pw123456")
        assertTrue(ChatExportCrypto.isExportText(sealed))
        // Surrounding whitespace from file round-trips is tolerated.
        assertTrue(ChatExportCrypto.isExportText("  $sealed\n"))
        assertArrayEquals(plain, crypto.open("  $sealed\n", "pw123456"))
    }

    @Test
    fun samePassword_twiceProducesDifferentFiles() {
        val a = crypto.seal(plain, "pw123456")
        val b = crypto.seal(plain, "pw123456")
        assertNotEquals(a, b) // random salt + nonce each time
        assertArrayEquals(plain, crypto.open(a, "pw123456"))
        assertArrayEquals(plain, crypto.open(b, "pw123456"))
    }

    @Test
    fun unicodePassword_roundtrips() {
        val sealed = crypto.seal(plain, "口令带中文 123")
        assertArrayEquals(plain, crypto.open(sealed, "口令带中文 123"))
        assertNull(crypto.open(sealed, "口令带中文 124"))
    }

    /**
     * §125.2: a file truncated to just past the header (decoded
     * 62–76 bytes) passes the isExportText gate but has a cipher
     * shorter than the secretbox MAC — open must return null, never
     * throw NegativeArraySizeException.
     */
    @Test
    fun truncatedTo62Bytes_returnsNullInsteadOfThrowing() {
        val sealed = crypto.seal(plain, "pw123456")
        val raw = java.util.Base64.getDecoder().decode(sealed)
        // 62 bytes: header (61) + 1 byte of cipher.
        val cut62 = java.util.Base64.getEncoder().encodeToString(raw.copyOf(62))
        assertTrue(ChatExportCrypto.isExportText(cut62))
        assertNull(crypto.open(cut62, "pw123456"))
    }

    @Test
    fun truncatedTo76Bytes_returnsNullInsteadOfThrowing() {
        val sealed = crypto.seal(plain, "pw123456")
        val raw = java.util.Base64.getDecoder().decode(sealed)
        // 76 bytes: header + 15 bytes of cipher, still under the 16-byte MAC.
        val cut76 = java.util.Base64.getEncoder().encodeToString(raw.copyOf(76))
        assertTrue(ChatExportCrypto.isExportText(cut76))
        assertNull(crypto.open(cut76, "pw123456"))
    }

    @Test
    fun truncatedToMacOnly_returnsNullInsteadOfThrowing() {
        val sealed = crypto.seal(plain, "pw123456")
        val raw = java.util.Base64.getDecoder().decode(sealed)
        // 77 bytes: header + exactly the 16-byte MAC, no message —
        // the MAC check fails, open returns null, nothing throws.
        val cut77 = java.util.Base64.getEncoder().encodeToString(raw.copyOf(77))
        assertNull(crypto.open(cut77, "pw123456"))
    }
}
