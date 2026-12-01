package com.tuxunchat.android.crypto

import com.goterl.lazysodium.LazySodiumJava
import com.goterl.lazysodium.SodiumJava
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupCryptoTest {

    private val sodium = LazySodiumJava(SodiumJava()).sodium
    private val crypto = MessageCrypto(sodium)

    private fun keyPair(): Pair<ByteArray, ByteArray> {
        val pk = ByteArray(32)
        val sk = ByteArray(32)
        assertEquals(0, sodium.crypto_box_keypair(pk, sk))
        return pk to sk
    }

    private val owner = keyPair()
    private val member = keyPair()
    private val outsider = keyPair()

    // ---- key wrap / unwrap ----

    @Test
    fun wrap_roundtrip_memberOpensOwnersWrap() {
        val groupKey = crypto.generateGroupKey()
        val wrapped = crypto.wrapGroupKey(groupKey, owner.second, member.first)
        assertTrue(wrapped.startsWith("gw1:"))
        val opened = crypto.unwrapGroupKey(wrapped, member.second, owner.first)
        assertArrayEquals(groupKey, opened)
    }

    @Test
    fun wrap_outsiderCannotOpen() {
        val groupKey = crypto.generateGroupKey()
        val wrapped = crypto.wrapGroupKey(groupKey, owner.second, member.first)
        assertNull(crypto.unwrapGroupKey(wrapped, outsider.second, owner.first))
    }

    @Test
    fun wrap_wrongWrapperKeyCannotOpen() {
        val groupKey = crypto.generateGroupKey()
        val wrapped = crypto.wrapGroupKey(groupKey, owner.second, member.first)
        // The member tries to open it with the wrong sender public key.
        assertNull(crypto.unwrapGroupKey(wrapped, member.second, outsider.first))
    }

    @Test
    fun wrap_malformedPayloadsReturnNull() {
        assertNull(crypto.unwrapGroupKey("garbage", member.second, owner.first))
        assertNull(crypto.unwrapGroupKey("gw1:only-one-part", member.second, owner.first))
        assertNull(crypto.unwrapGroupKey("gw1:%%%:%%%", member.second, owner.first))
        assertNull(crypto.unwrapGroupKey("", member.second, owner.first))
    }

    @Test
    fun wrap_sameKeyWrapsDifferently() {
        val groupKey = crypto.generateGroupKey()
        val a = crypto.wrapGroupKey(groupKey, owner.second, member.first)
        val b = crypto.wrapGroupKey(groupKey, owner.second, member.first)
        assertNotEquals(a, b)
    }

    // ---- group text ----

    @Test
    fun groupText_roundtrip() {
        val groupKey = crypto.generateGroupKey()
        val payload = crypto.encryptGroupText("大家好，这是群消息", groupKey, 1)
        assertTrue(payload.startsWith("gv1:1:"))
        assertEquals("大家好，这是群消息", crypto.decryptGroupText(payload, groupKey))
    }

    @Test
    fun groupText_versionIsParsed() {
        val groupKey = crypto.generateGroupKey()
        val payload = crypto.encryptGroupText("hi", groupKey, 7)
        val parsed = crypto.parseGroupTextPayload(payload)
        assertEquals(7, parsed!!.keyVersion)
        assertEquals(24, parsed.nonce.size)
    }

    @Test
    fun groupText_wrongKeyVersionKeyCannotOpen() {
        val keyV1 = crypto.generateGroupKey()
        val keyV2 = crypto.generateGroupKey()
        val payload = crypto.encryptGroupText("rotated", keyV1, 1)
        assertNull(crypto.decryptGroupText(payload, keyV2))
        assertEquals("rotated", crypto.decryptGroupText(payload, keyV1))
    }

    @Test
    fun groupText_malformedPayloads() {
        val groupKey = crypto.generateGroupKey()
        assertNull(crypto.parseGroupTextPayload("gv1:x:aa:bb"))
        assertNull(crypto.parseGroupTextPayload("gv1:0:aa:bb"))
        assertNull(crypto.parseGroupTextPayload("v1:aa:bb"))
        assertNull(crypto.decryptGroupText("gv1:1:%%%:%%%", groupKey))
    }

    // ---- group images ----

    @Test
    fun groupImage_roundtrip() {
        val groupKey = crypto.generateGroupKey()
        val image = ByteArray(5000) { (it % 251).toByte() }
        val sealed = crypto.encryptGroupImage(image, "me/group-g1/f.bin", groupKey, 3)
        assertEquals("gimg1:3:me/group-g1/f.bin", sealed.payload)
        val pointer = crypto.parseGroupImagePayload(sealed.payload)
        assertEquals(3, pointer!!.keyVersion)
        assertEquals("me/group-g1/f.bin", pointer.path)
        assertArrayEquals(image, crypto.decryptGroupImage(sealed.fileBytes, groupKey))
    }

    @Test
    fun groupImage_wrongKeyCannotOpen() {
        val keyA = crypto.generateGroupKey()
        val keyB = crypto.generateGroupKey()
        val sealed = crypto.encryptGroupImage(byteArrayOf(1, 2, 3), "a/group-g/f.bin", keyA, 1)
        assertNull(crypto.decryptGroupImage(sealed.fileBytes, keyB))
    }

    @Test
    fun groupImage_malformedPointer() {
        assertNull(crypto.parseGroupImagePayload("gimg1:x:a/b"))
        assertNull(crypto.parseGroupImagePayload("gimg1:1:nopath"))
        assertNull(crypto.parseGroupImagePayload("img1:1:a/b"))
    }

    // ---- group voice (design card §11.3) ----

    @Test
    fun groupVoice_roundtrip_andDurationParsed() {
        val groupKey = crypto.generateGroupKey()
        val audio = ByteArray(3_000) { (it % 251).toByte() }
        val sealed = crypto.encryptGroupVoice(audio, "me/group-g1/v.bin", 12, groupKey, 2)
        assertEquals("gaud1:2:me/group-g1/v.bin:12", sealed.payload)
        assertTrue(MessageCrypto.isGroupVoicePayload(sealed.payload))
        val pointer = crypto.parseGroupVoicePayload(sealed.payload)
        assertEquals(2, pointer!!.keyVersion)
        assertEquals("me/group-g1/v.bin", pointer.path)
        assertEquals(12, pointer.durationSec)
        assertArrayEquals(audio, crypto.decryptGroupVoice(sealed.fileBytes, groupKey))
    }

    @Test
    fun groupVoice_wrongKeyCannotOpen() {
        val keyA = crypto.generateGroupKey()
        val keyB = crypto.generateGroupKey()
        val sealed = crypto.encryptGroupVoice(byteArrayOf(1, 2, 3), "a/group-g/v.bin", 2, keyA, 1)
        assertNull(crypto.decryptGroupVoice(sealed.fileBytes, keyB))
    }

    @Test
    fun groupVoice_malformedPointer() {
        assertNull(crypto.parseGroupVoicePayload("gaud1:x:a/b:3"))
        assertNull(crypto.parseGroupVoicePayload("gaud1:1:nopath:3"))
        assertNull(crypto.parseGroupVoicePayload("gaud1:1:a/b:0"))
        assertNull(crypto.parseGroupVoicePayload("gaud1:1:a/b:notanumber"))
        assertNull(crypto.parseGroupVoicePayload("gimg1:1:a/b"))
        // A group image pointer must not parse as voice, and vice versa.
        assertNull(crypto.parseGroupImagePayload("gaud1:1:a/b:3"))
    }

    // ---- forwarded group attachments (v1.7.0, design card §12.3) ----

    @Test
    fun forwardedGroupImage_usesGimg2AndRoundtrips() {
        val groupKey = crypto.generateGroupKey()
        val image = ByteArray(400) { (it % 241).toByte() }
        val sealed = crypto.encryptGroupImage(
            image, "me/group-g1/f.bin", groupKey, 3, forwarded = true
        )
        assertTrue(sealed.payload.startsWith("gimg2:"))
        assertTrue(MessageCrypto.isGroupImagePayload(sealed.payload))
        val pointer = crypto.parseGroupImagePayload(sealed.payload)
        assertTrue(pointer != null && pointer.forwarded)
        assertEquals(3, pointer!!.keyVersion)
        assertArrayEquals(image, crypto.decryptGroupImage(sealed.fileBytes, groupKey))
    }

    @Test
    fun forwardedGroupVoice_usesGaud2AndRoundtrips() {
        val groupKey = crypto.generateGroupKey()
        val audio = ByteArray(200) { (it % 239).toByte() }
        val sealed = crypto.encryptGroupVoice(
            audio, "me/group-g1/fv.bin", 9, groupKey, 2, forwarded = true
        )
        assertTrue(sealed.payload.startsWith("gaud2:"))
        assertTrue(MessageCrypto.isGroupVoicePayload(sealed.payload))
        val pointer = crypto.parseGroupVoicePayload(sealed.payload)
        assertTrue(pointer != null && pointer.forwarded)
        assertEquals(9, pointer!!.durationSec)
        assertArrayEquals(audio, crypto.decryptGroupVoice(sealed.fileBytes, groupKey))
    }

    @Test
    fun plainGroupPayloads_areNotMarkedForwarded() {
        val groupKey = crypto.generateGroupKey()
        val image = crypto.encryptGroupImage(
            byteArrayOf(1, 2, 3), "a/group-g/f.bin", groupKey, 1
        )
        assertTrue(image.payload.startsWith("gimg1:"))
        assertTrue(crypto.parseGroupImagePayload(image.payload)?.forwarded == false)
        val voice = crypto.encryptGroupVoice(
            byteArrayOf(1, 2, 3), "a/group-g/v.bin", 2, groupKey, 1
        )
        assertTrue(voice.payload.startsWith("gaud1:"))
        assertTrue(crypto.parseGroupVoicePayload(voice.payload)?.forwarded == false)
    }

    // ---- group video (§13.1) ----

    @Test
    fun groupVideo_roundtrip_videoAndThumbUnderGroupKey() {
        val groupKey = crypto.generateGroupKey()
        val video = ByteArray(4000) { (it % 251).toByte() }
        val thumb = ByteArray(200) { (it % 241).toByte() }
        val sealed = crypto.encryptGroupVideo(
            video, thumb, "me/group-g1/v.mp4.bin", "me/group-g1/v.thumb.bin",
            15, groupKey, 2
        )
        assertTrue(sealed.payload.startsWith("gvid1:"))
        assertTrue(MessageCrypto.isGroupVideoPayload(sealed.payload))
        assertTrue(!MessageCrypto.isGroupImagePayload(sealed.payload))
        assertTrue(!MessageCrypto.isGroupVoicePayload(sealed.payload))
        val pointer = crypto.parseGroupVideoPayload(sealed.payload)
        assertTrue(pointer != null)
        assertEquals(2, pointer!!.keyVersion)
        assertEquals(15, pointer.durationSec)
        assertEquals("me/group-g1/v.mp4.bin", pointer.videoPath)
        assertEquals("me/group-g1/v.thumb.bin", pointer.thumbPath)
        assertTrue(!pointer.forwarded)
        assertArrayEquals(video, crypto.decryptGroupVideo(sealed.fileBytes, groupKey))
        assertArrayEquals(
            thumb, crypto.decryptGroupVideo(sealed.thumbFileBytes, groupKey)
        )
    }

    @Test
    fun groupVideo_wrongKeyVersionKeyCannotOpen() {
        val groupKey = crypto.generateGroupKey()
        val otherKey = crypto.generateGroupKey()
        val sealed = crypto.encryptGroupVideo(
            ByteArray(100) { 1 }, ByteArray(40) { 2 },
            "me/group-g1/v.mp4.bin", "me/group-g1/v.thumb.bin", 4, groupKey, 1
        )
        assertNull(crypto.decryptGroupVideo(sealed.fileBytes, otherKey))
        assertNull(crypto.decryptGroupVideo(sealed.thumbFileBytes, otherKey))
    }

    @Test
    fun forwardedGroupVideo_usesGvid2AndRoundtrips() {
        val groupKey = crypto.generateGroupKey()
        val sealed = crypto.encryptGroupVideo(
            ByteArray(150) { 5 }, ByteArray(50) { 6 },
            "me/group-g1/v.mp4.bin", "me/group-g1/v.thumb.bin", 8,
            groupKey, 3, forwarded = true
        )
        assertTrue(sealed.payload.startsWith("gvid2:"))
        val pointer = crypto.parseGroupVideoPayload(sealed.payload)
        assertTrue(pointer != null && pointer.forwarded)
        assertEquals(3, pointer!!.keyVersion)
        assertArrayEquals(
            ByteArray(150) { 5 }, crypto.decryptGroupVideo(sealed.fileBytes, groupKey)
        )
    }

    @Test
    fun groupVideo_malformedAndCrossParseReturnNull() {
        assertNull(crypto.parseGroupVideoPayload("gvid1:1:nopath:5:a/b/t.bin"))
        assertNull(crypto.parseGroupVideoPayload("gvid1:x:a/b/v.bin:5:a/b/t.bin"))
        assertNull(crypto.parseGroupVideoPayload("gvid1:1:a/b/v.bin:0:a/b/t.bin"))
        val groupKey = crypto.generateGroupKey()
        val image = crypto.encryptGroupImage(
            byteArrayOf(1, 2, 3), "a/group-g/f.bin", groupKey, 1
        )
        assertNull(crypto.parseGroupVideoPayload(image.payload))
        val video = crypto.encryptGroupVideo(
            byteArrayOf(1, 2, 3), byteArrayOf(4, 5),
            "a/group-g/v.bin", "a/group-g/t.bin", 2, groupKey, 1
        )
        assertNull(crypto.parseGroupImagePayload(video.payload))
        assertNull(crypto.parseGroupVoicePayload(video.payload))
    }
}
