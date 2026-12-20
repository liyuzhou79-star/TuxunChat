package com.tuxunchat.android.crypto

import com.goterl.lazysodium.LazySodiumJava
import com.goterl.lazysodium.SodiumJava
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageCryptoTest {

    private val sodium = LazySodiumJava(SodiumJava()).sodium
    private val crypto = MessageCrypto(sodium)

    private fun keyPair(): Pair<ByteArray, ByteArray> {
        val pk = ByteArray(32)
        val sk = ByteArray(32)
        assertEquals(0, sodium.crypto_box_keypair(pk, sk))
        return pk to sk
    }

    private val alice = keyPair()
    private val bob = keyPair()
    private val eve = keyPair()

    // ---- text ----

    @Test
    fun text_roundtrip_bothDirections() {
        val payload = crypto.encryptText("你好，世界", alice.second, bob.first)
        assertEquals("你好，世界", crypto.decryptText(payload, bob.second, alice.first))
        val back = crypto.encryptText("hello back", bob.second, alice.first)
        assertEquals("hello back", crypto.decryptText(back, alice.second, bob.first))
    }

    @Test
    fun text_payloadIsVersioned() {
        val payload = crypto.encryptText("hi", alice.second, bob.first)
        assertTrue(payload.startsWith("v1:"))
        val parsed = crypto.parseTextPayload(payload)
        assertTrue(parsed != null)
        assertEquals(24, parsed!!.nonce.size)
    }

    @Test
    fun text_samePlaintext_encryptsDifferently() {
        val a = crypto.encryptText("same", alice.second, bob.first)
        val b = crypto.encryptText("same", alice.second, bob.first)
        assertNotEquals(a, b) // random nonce each time
    }

    @Test
    fun text_thirdPartyCannotOpen() {
        val payload = crypto.encryptText("secret", alice.second, bob.first)
        assertNull(crypto.decryptText(payload, eve.second, alice.first))
        assertNull(crypto.decryptText(payload, bob.second, eve.first))
    }

    @Test
    fun text_tamperedCiphertext_fails() {
        val payload = crypto.encryptText("secret", alice.second, bob.first)
        val parts = payload.split(":").toMutableList()
        val cipher = parts[2]
        parts[2] = (if (cipher.first() == 'A') 'B' else 'A') + cipher.substring(1)
        assertNull(crypto.decryptText(parts.joinToString(":"), bob.second, alice.first))
    }

    @Test
    fun text_garbagePayloads_rejected() {
        assertNull(crypto.parseTextPayload(""))
        assertNull(crypto.parseTextPayload("hello"))
        assertNull(crypto.parseTextPayload("v2:AAAA:BBBB"))
        assertNull(crypto.parseTextPayload("v1:not-base64!!:BBBB"))
        assertNull(crypto.decryptText("v1:AAAA:BBBB", bob.second, alice.first))
    }

    // ---- images ----

    @Test
    fun image_roundtrip() {
        val image = ByteArray(5000) { (it * 31 + 7).toByte() }
        val path = "alice-id/bob-id/pic.bin"
        val sealed = crypto.encryptImage(image, path, alice.second, bob.first)
        assertTrue(sealed.payload.startsWith("img1:"))
        val pointer = crypto.parseImagePayload(sealed.payload)
        assertEquals(path, pointer?.path)
        val back = crypto.decryptImage(sealed.fileBytes, sealed.payload, bob.second, alice.first)
        assertArrayEquals(image, back)
    }

    @Test
    fun image_wrongKey_fails() {
        val image = ByteArray(100) { it.toByte() }
        val sealed = crypto.encryptImage(image, "a/b/x.bin", alice.second, bob.first)
        assertNull(crypto.decryptImage(sealed.fileBytes, sealed.payload, eve.second, alice.first))
    }

    @Test
    fun image_tamperedFile_fails() {
        val image = ByteArray(100) { (255 - it).toByte() }
        val sealed = crypto.encryptImage(image, "a/b/x.bin", alice.second, bob.first)
        val tampered = sealed.fileBytes.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex] + 1).toByte()
        assertNull(crypto.decryptImage(tampered, sealed.payload, bob.second, alice.first))
    }

    @Test
    fun image_garbagePayloads_rejected() {
        assertNull(crypto.parseImagePayload(""))
        assertNull(crypto.parseImagePayload("img1:only:two"))
        assertNull(crypto.parseImagePayload("v1:AAAA:BBBB:a/b"))
        assertNull(crypto.decryptImage(ByteArray(10), "img1:x:y:z", bob.second, alice.first))
    }

    // ---- voice (design card §11.3) ----

    @Test
    fun voice_roundtrip_andDurationParsed() {
        val audio = ByteArray(2_000) { (it % 251).toByte() }
        val path = "alice/bob/voice.bin"
        val sealed = crypto.encryptVoice(audio, path, 7, alice.second, bob.first)
        assertTrue(sealed.payload.startsWith("aud1:"))
        assertTrue(MessageCrypto.isVoicePayload(sealed.payload))
        val pointer = crypto.parseVoicePayload(sealed.payload)
        assertEquals(path, pointer?.path)
        assertEquals(7, pointer?.durationSec)
        val back = crypto.decryptVoice(sealed.fileBytes, sealed.payload, bob.second, alice.first)
        assertArrayEquals(audio, back)
    }

    @Test
    fun voice_wrongKey_fails() {
        val audio = ByteArray(500) { it.toByte() }
        val sealed = crypto.encryptVoice(audio, "a/b/v.bin", 3, alice.second, bob.first)
        assertNull(crypto.decryptVoice(sealed.fileBytes, sealed.payload, eve.second, alice.first))
    }

    @Test
    fun voice_payloadIsNotAnImagePayload() {
        val audio = ByteArray(100) { it.toByte() }
        val sealed = crypto.encryptVoice(audio, "a/b/v.bin", 3, alice.second, bob.first)
        // The two attachment formats must never parse as each other.
        assertNull(crypto.parseImagePayload(sealed.payload))
        val image = crypto.encryptImage(audio, "a/b/i.bin", alice.second, bob.first)
        assertNull(crypto.parseVoicePayload(image.payload))
    }

    @Test
    fun voice_garbagePayloads_rejected() {
        assertNull(crypto.parseVoicePayload(""))
        assertNull(crypto.parseVoicePayload("aud1:only:two"))
        assertNull(crypto.parseVoicePayload("aud1:AAAA:BBBB:a/b:notanumber"))
        assertNull(crypto.parseVoicePayload("aud1:AAAA:BBBB:a/b:0"))
        assertNull(crypto.parseVoicePayload("img1:AAAA:BBBB:a/b"))
    }

    @Test
    fun voice_durationClampedToAtLeastOne() {
        val audio = ByteArray(64) { it.toByte() }
        val sealed = crypto.encryptVoice(audio, "a/b/v.bin", 0, alice.second, bob.first)
        assertEquals(1, crypto.parseVoicePayload(sealed.payload)?.durationSec)
    }

    // ---- forwarded attachments (v1.7.0, design card §12.3) ----

    @Test
    fun forwardedImage_usesImg2PrefixAndRoundtrips() {
        val image = ByteArray(500) { (it % 251).toByte() }
        val sealed = crypto.encryptImage(
            image, "a/b/f.bin", alice.second, bob.first, forwarded = true
        )
        assertTrue(sealed.payload.startsWith("img2:"))
        assertTrue(MessageCrypto.isImagePayload(sealed.payload))
        val pointer = crypto.parseImagePayload(sealed.payload)
        assertTrue(pointer != null && pointer.forwarded)
        assertArrayEquals(
            image,
            crypto.decryptImage(sealed.fileBytes, sealed.payload, bob.second, alice.first)
        )
    }

    @Test
    fun plainImage_isNotMarkedForwarded() {
        val image = ByteArray(64) { it.toByte() }
        val sealed = crypto.encryptImage(image, "a/b/i.bin", alice.second, bob.first)
        assertTrue(sealed.payload.startsWith("img1:"))
        val pointer = crypto.parseImagePayload(sealed.payload)
        assertTrue(pointer != null && !pointer.forwarded)
    }

    @Test
    fun forwardedVoice_usesAud2PrefixAndRoundtrips() {
        val audio = ByteArray(300) { (it % 253).toByte() }
        val sealed = crypto.encryptVoice(
            audio, "a/b/fv.bin", 7, alice.second, bob.first, forwarded = true
        )
        assertTrue(sealed.payload.startsWith("aud2:"))
        assertTrue(MessageCrypto.isVoicePayload(sealed.payload))
        val pointer = crypto.parseVoicePayload(sealed.payload)
        assertTrue(pointer != null && pointer.forwarded)
        assertEquals(7, pointer!!.durationSec)
        assertArrayEquals(
            audio,
            crypto.decryptVoice(sealed.fileBytes, sealed.payload, bob.second, alice.first)
        )
    }

    @Test
    fun forwardedPayloads_doNotCrossParse() {
        val bytes = ByteArray(64) { it.toByte() }
        val fwdImage = crypto.encryptImage(
            bytes, "a/b/f.bin", alice.second, bob.first, forwarded = true
        )
        assertNull(crypto.parseVoicePayload(fwdImage.payload))
        val fwdVoice = crypto.encryptVoice(
            bytes, "a/b/fv.bin", 3, alice.second, bob.first, forwarded = true
        )
        assertNull(crypto.parseImagePayload(fwdVoice.payload))
    }

    // ---- video (§13.1) ----

    @Test
    fun video_roundtrip_videoAndThumbShareOneKey() {
        val video = ByteArray(5000) { (it % 251).toByte() }
        val thumb = ByteArray(300) { (it % 241).toByte() }
        val sealed = crypto.encryptVideo(
            video, thumb, "a/b/v.mp4.bin", "a/b/v.thumb.bin", 12,
            alice.second, bob.first
        )
        assertTrue(sealed.payload.startsWith("vid1:"))
        assertTrue(MessageCrypto.isVideoPayload(sealed.payload))
        assertTrue(!MessageCrypto.isImagePayload(sealed.payload))
        assertTrue(!MessageCrypto.isVoicePayload(sealed.payload))
        val pointer = crypto.parseVideoPayload(sealed.payload)
        assertTrue(pointer != null)
        assertEquals(12, pointer!!.durationSec)
        assertEquals("a/b/v.mp4.bin", pointer.videoPath)
        assertEquals("a/b/v.thumb.bin", pointer.thumbPath)
        assertTrue(!pointer.forwarded)
        // Both files open with the same wrapped key, both directions.
        assertArrayEquals(
            video,
            crypto.decryptVideoFile(sealed.fileBytes, sealed.payload, bob.second, alice.first)
        )
        assertArrayEquals(
            thumb,
            crypto.decryptVideoFile(
                sealed.thumbFileBytes, sealed.payload, bob.second, alice.first
            )
        )
    }

    @Test
    fun video_wrongKeyCannotOpen() {
        val sealed = crypto.encryptVideo(
            ByteArray(100) { 1 }, ByteArray(50) { 2 },
            "a/b/v.mp4.bin", "a/b/v.thumb.bin", 3, alice.second, bob.first
        )
        assertNull(
            crypto.decryptVideoFile(sealed.fileBytes, sealed.payload, eve.second, alice.first)
        )
        assertNull(
            crypto.decryptVideoFile(
                sealed.thumbFileBytes, sealed.payload, eve.second, alice.first
            )
        )
    }

    @Test
    fun forwardedVideo_usesVid2PrefixAndRoundtrips() {
        val sealed = crypto.encryptVideo(
            ByteArray(200) { 3 }, ByteArray(60) { 4 },
            "a/b/v.mp4.bin", "a/b/v.thumb.bin", 9,
            alice.second, bob.first, forwarded = true
        )
        assertTrue(sealed.payload.startsWith("vid2:"))
        val pointer = crypto.parseVideoPayload(sealed.payload)
        assertTrue(pointer != null && pointer.forwarded)
        assertArrayEquals(
            ByteArray(200) { 3 },
            crypto.decryptVideoFile(sealed.fileBytes, sealed.payload, bob.second, alice.first)
        )
    }

    @Test
    fun videoPayloads_doNotCrossParseWithImageOrVoice() {
        val bytes = ByteArray(64) { it.toByte() }
        val video = crypto.encryptVideo(
            bytes, bytes, "a/b/v.mp4.bin", "a/b/v.thumb.bin", 5,
            alice.second, bob.first
        )
        assertNull(crypto.parseImagePayload(video.payload))
        assertNull(crypto.parseVoicePayload(video.payload))
        val image = crypto.encryptImage(bytes, "a/b/i.bin", alice.second, bob.first)
        assertNull(crypto.parseVideoPayload(image.payload))
        val voice = crypto.encryptVoice(bytes, "a/b/a.bin", 5, alice.second, bob.first)
        assertNull(crypto.parseVideoPayload(voice.payload))
    }

    @Test
    fun video_malformedPayloadsReturnNull() {
        assertNull(crypto.parseVideoPayload("vid1:onlyone"))
        assertNull(crypto.parseVideoPayload("vid3:a:b:c:1:d"))
        assertNull(crypto.parseVideoPayload("vid1:!!:!!:a/b/v.bin:5:a/b/t.bin"))
        assertNull(crypto.parseVideoPayload("vid1:a:b:nopath:5:a/b/t.bin"))
        assertNull(crypto.parseVideoPayload(""))
    }

    /**
     * §171 TXBot bridge interop vectors: payloads produced by the
     * Python bridge (PyNaCl) in txbot-bridge/tests, decrypted here
     * with Lazysodium. Keys are test-only, published on purpose.
     */
    @Test
    fun txbotBridgeVectors() {
        fun unb64(text: String): ByteArray =
            java.util.Base64.getDecoder().decode(text)
        val alicePk = unb64("B6N8vBQgk8i3VdwbEOhstCY3StFqqFPtC9/AsrhtHHw=")
        val bobSk = unb64("ISIjJCUmJygpKissLS4vMDEyMzQ1Njc4OTo7PD0+P0A=")
        val v1 = "v1:AAECAwQFBgcICQoLDA0ODxAREhMUFRYX:" +
            "qgkAZ80qm7Epf0f0jDm4uEatmTYuHZloaxT0iN8qdNEZZQ=="
        assertEquals("TXBot 互测 hello", crypto.decryptText(v1, bobSk, alicePk))
        val groupKey = unb64("QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVpbXF1eX2A=")
        val gv1 = "gv1:1:GBkaGxwdHh8gISIjJCUmJygpKissLS4v:" +
            "v65UnJlxlL4nx9uTlB7ib4xu/E441uO2/QMLcHV6IqIuNg=="
        assertEquals(
            "TXBot 互测 hello", crypto.decryptGroupText(gv1, groupKey)
        )
        val gw1 = "gw1:MDEyMzQ1Njc4OTo7PD0+P0BBQkNERUZH:" +
            "IIJLF5gwKtYjnqdo9EFJYgdU8uAStF3nZ3ItcV2w7YMpgHeMX6u8FL1Qc0m2nAfB"
        assertArrayEquals(
            groupKey, crypto.unwrapGroupKey(gw1, bobSk, alicePk)
        )
    }
}
