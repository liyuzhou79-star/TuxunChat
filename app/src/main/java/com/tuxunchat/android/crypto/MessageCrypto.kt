package com.tuxunchat.android.crypto

import com.goterl.lazysodium.Sodium
import java.util.Base64

/**
 * One-to-one message encryption on top of the identity keypair
 * (libsodium crypto_box, via the mature Lazysodium binding — no
 * hand-rolled primitives anywhere).
 *
 * Wire formats (versioned, all Base64 is the standard alphabet):
 *
 * Text message, stored in messages.ciphertext:
 *   v1:<base64 nonce>:<base64 crypto_box ciphertext>
 *
 * Image message: the image bytes are sealed with a one-time
 * crypto_secretbox key; that key is wrapped for the peer with
 * crypto_box. The uploaded file is nonce(24) || secretbox ciphertext,
 * and messages.ciphertext carries the pointer:
 *   img1:<base64 box nonce>:<base64 wrapped key>:<storage path>
 *
 * Decryption failures return null — callers show an "undecryptable"
 * placeholder, never the raw ciphertext.
 */
class MessageCrypto(private val sodium: Sodium) {

    fun randomBytes(count: Int): ByteArray {
        val out = ByteArray(count)
        sodium.randombytes_buf(out, count)
        return out
    }

    // ---- text ----

    fun encryptText(plain: String, mySecret: ByteArray, theirPublic: ByteArray): String {
        val bytes = plain.toByteArray(Charsets.UTF_8)
        val nonce = randomBytes(NONCE_BYTES)
        val cipher = ByteArray(bytes.size + MAC_BYTES)
        val rc = sodium.crypto_box_easy(
            cipher, bytes, bytes.size.toLong(), nonce, theirPublic, mySecret
        )
        check(rc == 0) { "crypto_box_easy failed" }
        return PREFIX_TEXT + encode(nonce) + ":" + encode(cipher)
    }

    /** Plain text, or null when the payload is malformed or the key does not fit. */
    fun decryptText(payload: String, mySecret: ByteArray, theirPublic: ByteArray): String? {
        val parsed = parseTextPayload(payload) ?: return null
        val plain = openBox(parsed.cipher, parsed.nonce, theirPublic, mySecret) ?: return null
        return try {
            String(plain, Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    data class TextPayload(val nonce: ByteArray, val cipher: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is TextPayload && nonce.contentEquals(other.nonce) && cipher.contentEquals(other.cipher)

        override fun hashCode(): Int = 31 * nonce.contentHashCode() + cipher.contentHashCode()
    }

    fun parseTextPayload(payload: String): TextPayload? {
        val parts = payload.trim().split(":")
        if (parts.size != 3 || parts[0] != "v1") return null
        val nonce = decode(parts[1]) ?: return null
        val cipher = decode(parts[2]) ?: return null
        if (nonce.size != NONCE_BYTES || cipher.size < MAC_BYTES) return null
        return TextPayload(nonce, cipher)
    }

    // ---- images ----

    data class SealedImage(val fileBytes: ByteArray, val payload: String) {
        override fun equals(other: Any?): Boolean =
            other is SealedImage && fileBytes.contentEquals(other.fileBytes) && payload == other.payload

        override fun hashCode(): Int = 31 * fileBytes.contentHashCode() + payload.hashCode()
    }

    /**
     * Encrypts [imageBytes] for the peer; [path] is the storage object
     * path. A forwarded image uses the `img2:` pointer prefix — same
     * layout as `img1:`, the prefix itself is the honest "this was
     * forwarded" flag (design card §12.3).
     */
    fun encryptImage(
        imageBytes: ByteArray,
        path: String,
        mySecret: ByteArray,
        theirPublic: ByteArray,
        forwarded: Boolean = false
    ): SealedImage {
        val key = randomBytes(SECRETBOX_KEY_BYTES)
        val fileNonce = randomBytes(NONCE_BYTES)
        val sealed = ByteArray(imageBytes.size + MAC_BYTES)
        val rc = sodium.crypto_secretbox_easy(
            sealed, imageBytes, imageBytes.size.toLong(), fileNonce, key
        )
        check(rc == 0) { "crypto_secretbox_easy failed" }
        val boxNonce = randomBytes(NONCE_BYTES)
        val wrapped = ByteArray(key.size + MAC_BYTES)
        val rc2 = sodium.crypto_box_easy(
            wrapped, key, key.size.toLong(), boxNonce, theirPublic, mySecret
        )
        check(rc2 == 0) { "crypto_box_easy(key wrap) failed" }
        val prefix = if (forwarded) PREFIX_IMAGE_FORWARDED else PREFIX_IMAGE
        val payload = prefix + encode(boxNonce) + ":" + encode(wrapped) + ":" + path
        return SealedImage(fileBytes = fileNonce + sealed, payload = payload)
    }

    data class ImagePointer(
        val boxNonce: ByteArray,
        val wrappedKey: ByteArray,
        val path: String,
        val forwarded: Boolean = false
    ) {
        override fun equals(other: Any?): Boolean =
            other is ImagePointer && boxNonce.contentEquals(other.boxNonce) &&
                wrappedKey.contentEquals(other.wrappedKey) && path == other.path &&
                forwarded == other.forwarded

        override fun hashCode(): Int =
            31 * (31 * (31 * boxNonce.contentHashCode() + wrappedKey.contentHashCode()) +
                path.hashCode()) + forwarded.hashCode()
    }

    fun parseImagePayload(payload: String): ImagePointer? {
        val parts = payload.trim().split(":", limit = 4)
        if (parts.size != 4 || (parts[0] != "img1" && parts[0] != "img2")) return null
        val nonce = decode(parts[1]) ?: return null
        val wrapped = decode(parts[2]) ?: return null
        val path = parts[3]
        if (nonce.size != NONCE_BYTES || wrapped.size != SECRETBOX_KEY_BYTES + MAC_BYTES) return null
        if (path.isBlank() || !path.contains("/")) return null
        return ImagePointer(nonce, wrapped, path, forwarded = parts[0] == "img2")
    }

    // ---- custom stickers (design card §17.6) ----
    //
    // A sticker is sealed exactly like an image (one-time secretbox
    // key, box-wrapped for the peer); only the pointer prefix
    // differs — stk1: — so bubbles can render it borderless and the
    // conversation summary can say [表情].

    fun encryptSticker(
        imageBytes: ByteArray,
        path: String,
        mySecret: ByteArray,
        theirPublic: ByteArray
    ): SealedImage {
        val key = randomBytes(SECRETBOX_KEY_BYTES)
        val fileNonce = randomBytes(NONCE_BYTES)
        val sealed = ByteArray(imageBytes.size + MAC_BYTES)
        val rc = sodium.crypto_secretbox_easy(
            sealed, imageBytes, imageBytes.size.toLong(), fileNonce, key
        )
        check(rc == 0) { "crypto_secretbox_easy failed" }
        val boxNonce = randomBytes(NONCE_BYTES)
        val wrapped = ByteArray(key.size + MAC_BYTES)
        val rc2 = sodium.crypto_box_easy(
            wrapped, key, key.size.toLong(), boxNonce, theirPublic, mySecret
        )
        check(rc2 == 0) { "crypto_box_easy(key wrap) failed" }
        val payload = PREFIX_STICKER + encode(boxNonce) + ":" + encode(wrapped) + ":" + path
        return SealedImage(fileBytes = fileNonce + sealed, payload = payload)
    }

    fun parseStickerPayload(payload: String): ImagePointer? {
        val parts = payload.trim().split(":", limit = 4)
        if (parts.size != 4 || parts[0] != "stk1") return null
        val nonce = decode(parts[1]) ?: return null
        val wrapped = decode(parts[2]) ?: return null
        val path = parts[3]
        if (nonce.size != NONCE_BYTES || wrapped.size != SECRETBOX_KEY_BYTES + MAC_BYTES) return null
        if (path.isBlank() || !path.contains("/")) return null
        return ImagePointer(nonce, wrapped, path, forwarded = false)
    }

    /** The plaintext sticker bytes, or null when anything does not check out. */
    fun decryptSticker(
        fileBytes: ByteArray,
        payload: String,
        mySecret: ByteArray,
        theirPublic: ByteArray
    ): ByteArray? {
        val pointer = parseStickerPayload(payload) ?: return null
        if (fileBytes.size < NONCE_BYTES + MAC_BYTES) return null
        val key = openBox(pointer.wrappedKey, pointer.boxNonce, theirPublic, mySecret) ?: return null
        if (key.size != SECRETBOX_KEY_BYTES) return null
        val fileNonce = fileBytes.copyOfRange(0, NONCE_BYTES)
        val sealed = fileBytes.copyOfRange(NONCE_BYTES, fileBytes.size)
        val plain = ByteArray(sealed.size - MAC_BYTES)
        val rc = sodium.crypto_secretbox_open_easy(
            plain, sealed, sealed.size.toLong(), fileNonce, key
        )
        return if (rc == 0) plain else null
    }

    /** The plaintext image bytes, or null when anything does not check out. */
    fun decryptImage(
        fileBytes: ByteArray,
        payload: String,
        mySecret: ByteArray,
        theirPublic: ByteArray
    ): ByteArray? {
        val pointer = parseImagePayload(payload) ?: return null
        if (fileBytes.size < NONCE_BYTES + MAC_BYTES) return null
        val key = openBox(pointer.wrappedKey, pointer.boxNonce, theirPublic, mySecret) ?: return null
        if (key.size != SECRETBOX_KEY_BYTES) return null
        val fileNonce = fileBytes.copyOfRange(0, NONCE_BYTES)
        val sealed = fileBytes.copyOfRange(NONCE_BYTES, fileBytes.size)
        val plain = ByteArray(sealed.size - MAC_BYTES)
        val rc = sodium.crypto_secretbox_open_easy(
            plain, sealed, sealed.size.toLong(), fileNonce, key
        )
        return if (rc == 0) plain else null
    }

    // ---- voice (design card §11.3) ----
    //
    // Voice rides in the messages table as msg_type 'image' (the
    // check constraint only allows text/image); the aud1: prefix is
    // what marks a row as voice. The file itself is sealed exactly
    // like an image — one-time secretbox key, box-wrapped for the
    // peer — and the pointer carries the duration in whole seconds
    // so both devices render the same bubble:
    //   aud1:<base64 box nonce>:<base64 wrapped key>:<storage path>:<duration sec>

    data class SealedVoice(val fileBytes: ByteArray, val payload: String) {
        override fun equals(other: Any?): Boolean =
            other is SealedVoice && fileBytes.contentEquals(other.fileBytes) && payload == other.payload

        override fun hashCode(): Int = 31 * fileBytes.contentHashCode() + payload.hashCode()
    }

    /**
     * Encrypts [audioBytes] for the peer; [path] is the storage object
     * path. Forwarded clips use the `aud2:` prefix (see §12.3).
     */
    fun encryptVoice(
        audioBytes: ByteArray,
        path: String,
        durationSec: Int,
        mySecret: ByteArray,
        theirPublic: ByteArray,
        forwarded: Boolean = false
    ): SealedVoice {
        val key = randomBytes(SECRETBOX_KEY_BYTES)
        val fileNonce = randomBytes(NONCE_BYTES)
        val sealed = ByteArray(audioBytes.size + MAC_BYTES)
        val rc = sodium.crypto_secretbox_easy(
            sealed, audioBytes, audioBytes.size.toLong(), fileNonce, key
        )
        check(rc == 0) { "crypto_secretbox_easy(voice) failed" }
        val boxNonce = randomBytes(NONCE_BYTES)
        val wrapped = ByteArray(key.size + MAC_BYTES)
        val rc2 = sodium.crypto_box_easy(
            wrapped, key, key.size.toLong(), boxNonce, theirPublic, mySecret
        )
        check(rc2 == 0) { "crypto_box_easy(voice key wrap) failed" }
        val prefix = if (forwarded) PREFIX_VOICE_FORWARDED else PREFIX_VOICE
        val payload = prefix + encode(boxNonce) + ":" + encode(wrapped) +
            ":" + path + ":" + durationSec.coerceAtLeast(1)
        return SealedVoice(fileBytes = fileNonce + sealed, payload = payload)
    }

    data class VoicePointer(
        val boxNonce: ByteArray,
        val wrappedKey: ByteArray,
        val path: String,
        val durationSec: Int,
        val forwarded: Boolean = false
    ) {
        override fun equals(other: Any?): Boolean =
            other is VoicePointer && boxNonce.contentEquals(other.boxNonce) &&
                wrappedKey.contentEquals(other.wrappedKey) && path == other.path &&
                durationSec == other.durationSec && forwarded == other.forwarded

        override fun hashCode(): Int =
            31 * (31 * (31 * (31 * boxNonce.contentHashCode() + wrappedKey.contentHashCode()) +
                path.hashCode()) + durationSec) + forwarded.hashCode()
    }

    fun parseVoicePayload(payload: String): VoicePointer? {
        val parts = payload.trim().split(":", limit = 5)
        if (parts.size != 5 || (parts[0] != "aud1" && parts[0] != "aud2")) return null
        val nonce = decode(parts[1]) ?: return null
        val wrapped = decode(parts[2]) ?: return null
        val path = parts[3]
        val duration = parts[4].toIntOrNull() ?: return null
        if (nonce.size != NONCE_BYTES || wrapped.size != SECRETBOX_KEY_BYTES + MAC_BYTES) return null
        if (path.isBlank() || !path.contains("/")) return null
        if (duration < 1) return null
        return VoicePointer(nonce, wrapped, path, duration, forwarded = parts[0] == "aud2")
    }

    /** The plaintext audio bytes, or null when anything does not check out. */
    fun decryptVoice(
        fileBytes: ByteArray,
        payload: String,
        mySecret: ByteArray,
        theirPublic: ByteArray
    ): ByteArray? {
        val pointer = parseVoicePayload(payload) ?: return null
        if (fileBytes.size < NONCE_BYTES + MAC_BYTES) return null
        val key = openBox(pointer.wrappedKey, pointer.boxNonce, theirPublic, mySecret) ?: return null
        if (key.size != SECRETBOX_KEY_BYTES) return null
        val fileNonce = fileBytes.copyOfRange(0, NONCE_BYTES)
        val sealed = fileBytes.copyOfRange(NONCE_BYTES, fileBytes.size)
        val plain = ByteArray(sealed.size - MAC_BYTES)
        val rc = sodium.crypto_secretbox_open_easy(
            plain, sealed, sealed.size.toLong(), fileNonce, key
        )
        return if (rc == 0) plain else null
    }

    // ---- video (design card §13.1) ----
    //
    // Video rides in the messages table as msg_type 'image' too (same
    // §11.3 trade-off as voice); the vid1: prefix marks a row as
    // video. The video file and its first-frame thumbnail share ONE
    // one-time secretbox key, box-wrapped for the peer; each file is
    // nonce(24) || secretbox bytes. The pointer carries the duration
    // in whole seconds and both storage paths so the receiver can
    // show the thumbnail without downloading the whole video:
    //   vid1:<base64 box nonce>:<base64 wrapped key>:<video path>:<duration sec>:<thumb path>

    data class SealedVideo(
        val fileBytes: ByteArray,
        val thumbFileBytes: ByteArray,
        val payload: String
    ) {
        override fun equals(other: Any?): Boolean =
            other is SealedVideo && fileBytes.contentEquals(other.fileBytes) &&
                thumbFileBytes.contentEquals(other.thumbFileBytes) && payload == other.payload

        override fun hashCode(): Int =
            31 * (31 * fileBytes.contentHashCode() + thumbFileBytes.contentHashCode()) +
                payload.hashCode()
    }

    /**
     * Encrypts [videoBytes] and its [thumbBytes] for the peer under
     * one shared one-time key. Forwarded videos use the `vid2:`
     * prefix (see §12.3).
     */
    fun encryptVideo(
        videoBytes: ByteArray,
        thumbBytes: ByteArray,
        videoPath: String,
        thumbPath: String,
        durationSec: Int,
        mySecret: ByteArray,
        theirPublic: ByteArray,
        forwarded: Boolean = false
    ): SealedVideo {
        val key = randomBytes(SECRETBOX_KEY_BYTES)
        fun seal(plain: ByteArray): ByteArray {
            val fileNonce = randomBytes(NONCE_BYTES)
            val sealed = ByteArray(plain.size + MAC_BYTES)
            val rc = sodium.crypto_secretbox_easy(
                sealed, plain, plain.size.toLong(), fileNonce, key
            )
            check(rc == 0) { "crypto_secretbox_easy(video) failed" }
            return fileNonce + sealed
        }
        val boxNonce = randomBytes(NONCE_BYTES)
        val wrapped = ByteArray(key.size + MAC_BYTES)
        val rc2 = sodium.crypto_box_easy(
            wrapped, key, key.size.toLong(), boxNonce, theirPublic, mySecret
        )
        check(rc2 == 0) { "crypto_box_easy(video key wrap) failed" }
        val prefix = if (forwarded) PREFIX_VIDEO_FORWARDED else PREFIX_VIDEO
        val payload = prefix + encode(boxNonce) + ":" + encode(wrapped) +
            ":" + videoPath + ":" + durationSec.coerceAtLeast(1) + ":" + thumbPath
        return SealedVideo(
            fileBytes = seal(videoBytes),
            thumbFileBytes = seal(thumbBytes),
            payload = payload
        )
    }

    data class VideoPointer(
        val boxNonce: ByteArray,
        val wrappedKey: ByteArray,
        val videoPath: String,
        val durationSec: Int,
        val thumbPath: String,
        val forwarded: Boolean = false
    ) {
        override fun equals(other: Any?): Boolean =
            other is VideoPointer && boxNonce.contentEquals(other.boxNonce) &&
                wrappedKey.contentEquals(other.wrappedKey) && videoPath == other.videoPath &&
                durationSec == other.durationSec && thumbPath == other.thumbPath &&
                forwarded == other.forwarded

        override fun hashCode(): Int =
            31 * (31 * (31 * (31 * (31 * boxNonce.contentHashCode() +
                wrappedKey.contentHashCode()) + videoPath.hashCode()) +
                durationSec) + thumbPath.hashCode()) + forwarded.hashCode()
    }

    fun parseVideoPayload(payload: String): VideoPointer? {
        val parts = payload.trim().split(":", limit = 6)
        if (parts.size != 6 || (parts[0] != "vid1" && parts[0] != "vid2")) return null
        val nonce = decode(parts[1]) ?: return null
        val wrapped = decode(parts[2]) ?: return null
        val videoPath = parts[3]
        val duration = parts[4].toIntOrNull() ?: return null
        val thumbPath = parts[5]
        if (nonce.size != NONCE_BYTES || wrapped.size != SECRETBOX_KEY_BYTES + MAC_BYTES) return null
        if (videoPath.isBlank() || !videoPath.contains("/")) return null
        if (thumbPath.isBlank() || !thumbPath.contains("/")) return null
        if (duration < 1) return null
        return VideoPointer(
            nonce, wrapped, videoPath, duration, thumbPath,
            forwarded = parts[0] == "vid2"
        )
    }

    /**
     * Opens one file sealed under the video's shared one-time key —
     * the video file itself or its thumbnail; both use this.
     */
    fun decryptVideoFile(
        fileBytes: ByteArray,
        payload: String,
        mySecret: ByteArray,
        theirPublic: ByteArray
    ): ByteArray? {
        val pointer = parseVideoPayload(payload) ?: return null
        if (fileBytes.size < NONCE_BYTES + MAC_BYTES) return null
        val key = openBox(pointer.wrappedKey, pointer.boxNonce, theirPublic, mySecret) ?: return null
        if (key.size != SECRETBOX_KEY_BYTES) return null
        val fileNonce = fileBytes.copyOfRange(0, NONCE_BYTES)
        val sealed = fileBytes.copyOfRange(NONCE_BYTES, fileBytes.size)
        val plain = ByteArray(sealed.size - MAC_BYTES)
        val rc = sodium.crypto_secretbox_open_easy(
            plain, sealed, sealed.size.toLong(), fileNonce, key
        )
        return if (rc == 0) plain else null
    }

    // ---- key-era classification & re-sealing (design card §75) ----
    //
    // The authorization gate (§75.6) must tell "opens under an
    // authorized key" from "opens only under the peer's new,
    // not-yet-authorized key" without surfacing plaintext, and the
    // authorization action re-seals history rows to the new key.
    // Both work at the box layer: for text the open attempt is the
    // decryption itself; for media the one-time file key's wrap is
    // the only part tied to the identity keys — the file bytes
    // never change when a row is re-sealed, only the pointer's
    // wrapped key is re-boxed for the new pair.

    /** True when [payload] (text or any media pointer) opens under this pair. */
    fun canOpenPayload(payload: String, mySecret: ByteArray, theirPublic: ByteArray): Boolean {
        if (isTextPayload(payload)) {
            return decryptText(payload, mySecret, theirPublic) != null
        }
        val pointer = parseImagePayload(payload) ?: parseVoicePayload(payload)?.let {
            ImagePointer(it.boxNonce, it.wrappedKey, it.path, it.forwarded)
        } ?: parseVideoPayload(payload)?.let {
            ImagePointer(it.boxNonce, it.wrappedKey, it.videoPath, it.forwarded)
        } ?: parseStickerPayload(payload) ?: return false
        val key = openBox(pointer.wrappedKey, pointer.boxNonce, theirPublic, mySecret)
            ?: return false
        return key.size == SECRETBOX_KEY_BYTES
    }

    /**
     * Re-boxes a media pointer's one-time key from the old pair to
     * the new pair, preserving prefix, paths and duration. Null
     * when the payload is not a media pointer or does not open
     * under the old pair. Text rows are re-sealed by decrypting
     * and re-encrypting instead (the envelope rides along).
     */
    fun rewrapMediaPayload(
        payload: String,
        oldSecret: ByteArray,
        oldPublic: ByteArray,
        newSecret: ByteArray,
        newPublic: ByteArray
    ): String? {
        val image = parseImagePayload(payload)
        val voice = if (image == null) parseVoicePayload(payload) else null
        val video = if (image == null && voice == null) parseVideoPayload(payload) else null
        val sticker = if (image == null && voice == null && video == null) {
            parseStickerPayload(payload)
        } else {
            null
        }
        val nonce: ByteArray
        val wrapped: ByteArray
        val tail: String
        val prefix: String
        when {
            image != null -> {
                nonce = image.boxNonce; wrapped = image.wrappedKey
                prefix = if (image.forwarded) PREFIX_IMAGE_FORWARDED else PREFIX_IMAGE
                tail = image.path
            }
            voice != null -> {
                nonce = voice.boxNonce; wrapped = voice.wrappedKey
                prefix = if (voice.forwarded) PREFIX_VOICE_FORWARDED else PREFIX_VOICE
                tail = voice.path + ":" + voice.durationSec
            }
            video != null -> {
                nonce = video.boxNonce; wrapped = video.wrappedKey
                prefix = if (video.forwarded) PREFIX_VIDEO_FORWARDED else PREFIX_VIDEO
                tail = video.videoPath + ":" + video.durationSec + ":" + video.thumbPath
            }
            sticker != null -> {
                nonce = sticker.boxNonce; wrapped = sticker.wrappedKey
                prefix = PREFIX_STICKER
                tail = sticker.path
            }
            else -> return null
        }
        val key = openBox(wrapped, nonce, oldPublic, oldSecret) ?: return null
        if (key.size != SECRETBOX_KEY_BYTES) return null
        val boxNonce = randomBytes(NONCE_BYTES)
        val reboxed = ByteArray(key.size + MAC_BYTES)
        val rc = sodium.crypto_box_easy(
            reboxed, key, key.size.toLong(), boxNonce, newPublic, newSecret
        )
        if (rc != 0) return null
        return prefix + encode(boxNonce) + ":" + encode(reboxed) + ":" + tail
    }

    // ---- groups (design card §10) ----
    //
    // A group has one random secretbox key per key_version. The key
    // itself never leaves a member's device in the clear: every member
    // holds a copy wrapped for them with crypto_box (see group_keys).
    //
    // Wrapped key copy, stored in group_keys.wrapped_key:
    //   gw1:<base64 box nonce>:<base64 crypto_box wrapped key>
    //
    // Group text, stored in group_messages.ciphertext:
    //   gv1:<key_version>:<base64 nonce>:<base64 secretbox ciphertext>
    //
    // Group image: the file is nonce(24) || secretbox(image, group key)
    // and group_messages.ciphertext carries the pointer:
    //   gimg1:<key_version>:<storage path>

    fun generateGroupKey(): ByteArray = randomBytes(SECRETBOX_KEY_BYTES)

    /** Wraps [groupKey] for a member; the result goes into their group_keys row. */
    fun wrapGroupKey(groupKey: ByteArray, mySecret: ByteArray, theirPublic: ByteArray): String {
        require(groupKey.size == SECRETBOX_KEY_BYTES) { "group key must be 32 bytes" }
        val nonce = randomBytes(NONCE_BYTES)
        val wrapped = ByteArray(groupKey.size + MAC_BYTES)
        val rc = sodium.crypto_box_easy(
            wrapped, groupKey, groupKey.size.toLong(), nonce, theirPublic, mySecret
        )
        check(rc == 0) { "crypto_box_easy(group key wrap) failed" }
        return PREFIX_GROUP_WRAP + encode(nonce) + ":" + encode(wrapped)
    }

    /** Opens a wrapped group-key copy, or null when it does not fit my keypair. */
    fun unwrapGroupKey(payload: String, mySecret: ByteArray, wrapperPublic: ByteArray): ByteArray? {
        val parts = payload.trim().split(":")
        if (parts.size != 3 || parts[0] != "gw1") return null
        val nonce = decode(parts[1]) ?: return null
        val wrapped = decode(parts[2]) ?: return null
        if (nonce.size != NONCE_BYTES || wrapped.size != SECRETBOX_KEY_BYTES + MAC_BYTES) {
            return null
        }
        val key = openBox(wrapped, nonce, wrapperPublic, mySecret) ?: return null
        return key.takeIf { it.size == SECRETBOX_KEY_BYTES }
    }

    fun encryptGroupText(plain: String, groupKey: ByteArray, keyVersion: Int): String {
        val bytes = plain.toByteArray(Charsets.UTF_8)
        val nonce = randomBytes(NONCE_BYTES)
        val cipher = ByteArray(bytes.size + MAC_BYTES)
        val rc = sodium.crypto_secretbox_easy(
            cipher, bytes, bytes.size.toLong(), nonce, groupKey
        )
        check(rc == 0) { "crypto_secretbox_easy(group text) failed" }
        return PREFIX_GROUP_TEXT + keyVersion + ":" + encode(nonce) + ":" + encode(cipher)
    }

    /** Plain text, or null when the payload is malformed or [groupKey] is the wrong version's key. */
    fun decryptGroupText(payload: String, groupKey: ByteArray): String? {
        val parsed = parseGroupTextPayload(payload) ?: return null
        val plain = openSecretbox(parsed.cipher, parsed.nonce, groupKey) ?: return null
        return try {
            String(plain, Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    data class GroupTextPayload(val keyVersion: Int, val nonce: ByteArray, val cipher: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is GroupTextPayload && keyVersion == other.keyVersion &&
                nonce.contentEquals(other.nonce) && cipher.contentEquals(other.cipher)

        override fun hashCode(): Int =
            31 * (31 * keyVersion + nonce.contentHashCode()) + cipher.contentHashCode()
    }

    fun parseGroupTextPayload(payload: String): GroupTextPayload? {
        val parts = payload.trim().split(":")
        if (parts.size != 4 || parts[0] != "gv1") return null
        val version = parts[1].toIntOrNull() ?: return null
        if (version < 1) return null
        val nonce = decode(parts[2]) ?: return null
        val cipher = decode(parts[3]) ?: return null
        if (nonce.size != NONCE_BYTES || cipher.size < MAC_BYTES) return null
        return GroupTextPayload(version, nonce, cipher)
    }

    data class SealedGroupImage(val fileBytes: ByteArray, val payload: String) {
        override fun equals(other: Any?): Boolean =
            other is SealedGroupImage && fileBytes.contentEquals(other.fileBytes) &&
                payload == other.payload

        override fun hashCode(): Int = 31 * fileBytes.contentHashCode() + payload.hashCode()
    }

    /**
     * Seals an image directly under the group key (no per-image key
     * wrap needed). Forwarded images use the `gimg2:` prefix (§12.3).
     */
    fun encryptGroupImage(
        imageBytes: ByteArray,
        path: String,
        groupKey: ByteArray,
        keyVersion: Int,
        forwarded: Boolean = false
    ): SealedGroupImage {
        val nonce = randomBytes(NONCE_BYTES)
        val sealed = ByteArray(imageBytes.size + MAC_BYTES)
        val rc = sodium.crypto_secretbox_easy(
            sealed, imageBytes, imageBytes.size.toLong(), nonce, groupKey
        )
        check(rc == 0) { "crypto_secretbox_easy(group image) failed" }
        val prefix = if (forwarded) PREFIX_GROUP_IMAGE_FORWARDED else PREFIX_GROUP_IMAGE
        return SealedGroupImage(
            fileBytes = nonce + sealed,
            payload = prefix + keyVersion + ":" + path
        )
    }

    data class GroupImagePointer(
        val keyVersion: Int,
        val path: String,
        val forwarded: Boolean = false
    )

    fun parseGroupImagePayload(payload: String): GroupImagePointer? {
        val parts = payload.trim().split(":", limit = 3)
        if (parts.size != 3 || (parts[0] != "gimg1" && parts[0] != "gimg2")) return null
        val version = parts[1].toIntOrNull() ?: return null
        if (version < 1) return null
        val path = parts[2]
        if (path.isBlank() || !path.contains("/")) return null
        return GroupImagePointer(version, path, forwarded = parts[0] == "gimg2")
    }

    // ---- group voice (design card §11.3) ----
    //
    // Same story as one-to-one voice: group_messages.msg_type stays
    // 'image', the gaud1: prefix marks voice. The file is sealed
    // directly under the group key, exactly like a group image:
    //   gaud1:<key_version>:<storage path>:<duration sec>

    data class SealedGroupVoice(val fileBytes: ByteArray, val payload: String) {
        override fun equals(other: Any?): Boolean =
            other is SealedGroupVoice && fileBytes.contentEquals(other.fileBytes) &&
                payload == other.payload

        override fun hashCode(): Int = 31 * fileBytes.contentHashCode() + payload.hashCode()
    }

    /**
     * Seals a voice clip directly under the group key. Forwarded
     * clips use the `gaud2:` prefix (§12.3).
     */
    fun encryptGroupVoice(
        audioBytes: ByteArray,
        path: String,
        durationSec: Int,
        groupKey: ByteArray,
        keyVersion: Int,
        forwarded: Boolean = false
    ): SealedGroupVoice {
        val nonce = randomBytes(NONCE_BYTES)
        val sealed = ByteArray(audioBytes.size + MAC_BYTES)
        val rc = sodium.crypto_secretbox_easy(
            sealed, audioBytes, audioBytes.size.toLong(), nonce, groupKey
        )
        check(rc == 0) { "crypto_secretbox_easy(group voice) failed" }
        val prefix = if (forwarded) PREFIX_GROUP_VOICE_FORWARDED else PREFIX_GROUP_VOICE
        return SealedGroupVoice(
            fileBytes = nonce + sealed,
            payload = prefix + keyVersion + ":" + path +
                ":" + durationSec.coerceAtLeast(1)
        )
    }

    data class GroupVoicePointer(
        val keyVersion: Int,
        val path: String,
        val durationSec: Int,
        val forwarded: Boolean = false
    )

    fun parseGroupVoicePayload(payload: String): GroupVoicePointer? {
        val parts = payload.trim().split(":", limit = 4)
        if (parts.size != 4 || (parts[0] != "gaud1" && parts[0] != "gaud2")) return null
        val version = parts[1].toIntOrNull() ?: return null
        if (version < 1) return null
        val path = parts[2]
        if (path.isBlank() || !path.contains("/")) return null
        val duration = parts[3].toIntOrNull() ?: return null
        if (duration < 1) return null
        return GroupVoicePointer(version, path, duration, forwarded = parts[0] == "gaud2")
    }

    /** The plaintext audio bytes, or null when the file does not open under [groupKey]. */
    fun decryptGroupVoice(fileBytes: ByteArray, groupKey: ByteArray): ByteArray? =
        decryptGroupImage(fileBytes, groupKey)

    // ---- group video (design card §13.1) ----
    //
    // Same story as one-to-one video: group_messages.msg_type stays
    // 'image', the gvid1: prefix marks video. The video file and its
    // thumbnail are both sealed directly under the group key:
    //   gvid1:<key_version>:<video path>:<duration sec>:<thumb path>

    data class SealedGroupVideo(
        val fileBytes: ByteArray,
        val thumbFileBytes: ByteArray,
        val payload: String
    ) {
        override fun equals(other: Any?): Boolean =
            other is SealedGroupVideo && fileBytes.contentEquals(other.fileBytes) &&
                thumbFileBytes.contentEquals(other.thumbFileBytes) && payload == other.payload

        override fun hashCode(): Int =
            31 * (31 * fileBytes.contentHashCode() + thumbFileBytes.contentHashCode()) +
                payload.hashCode()
    }

    /**
     * Seals a video and its thumbnail directly under the group key.
     * Forwarded videos use the `gvid2:` prefix (§12.3).
     */
    fun encryptGroupVideo(
        videoBytes: ByteArray,
        thumbBytes: ByteArray,
        videoPath: String,
        thumbPath: String,
        durationSec: Int,
        groupKey: ByteArray,
        keyVersion: Int,
        forwarded: Boolean = false
    ): SealedGroupVideo {
        fun seal(plain: ByteArray): ByteArray {
            val nonce = randomBytes(NONCE_BYTES)
            val sealed = ByteArray(plain.size + MAC_BYTES)
            val rc = sodium.crypto_secretbox_easy(
                sealed, plain, plain.size.toLong(), nonce, groupKey
            )
            check(rc == 0) { "crypto_secretbox_easy(group video) failed" }
            return nonce + sealed
        }
        val prefix = if (forwarded) PREFIX_GROUP_VIDEO_FORWARDED else PREFIX_GROUP_VIDEO
        return SealedGroupVideo(
            fileBytes = seal(videoBytes),
            thumbFileBytes = seal(thumbBytes),
            payload = prefix + keyVersion + ":" + videoPath +
                ":" + durationSec.coerceAtLeast(1) + ":" + thumbPath
        )
    }

    data class GroupVideoPointer(
        val keyVersion: Int,
        val videoPath: String,
        val durationSec: Int,
        val thumbPath: String,
        val forwarded: Boolean = false
    )

    fun parseGroupVideoPayload(payload: String): GroupVideoPointer? {
        val parts = payload.trim().split(":", limit = 5)
        if (parts.size != 5 || (parts[0] != "gvid1" && parts[0] != "gvid2")) return null
        val version = parts[1].toIntOrNull() ?: return null
        if (version < 1) return null
        val videoPath = parts[2]
        if (videoPath.isBlank() || !videoPath.contains("/")) return null
        val duration = parts[3].toIntOrNull() ?: return null
        if (duration < 1) return null
        val thumbPath = parts[4]
        if (thumbPath.isBlank() || !thumbPath.contains("/")) return null
        return GroupVideoPointer(
            version, videoPath, duration, thumbPath,
            forwarded = parts[0] == "gvid2"
        )
    }

    /** The plaintext video/thumb bytes, or null when the file does not open under [groupKey]. */
    fun decryptGroupVideo(fileBytes: ByteArray, groupKey: ByteArray): ByteArray? =
        decryptGroupImage(fileBytes, groupKey)

    /** The plaintext image bytes, or null when the file does not open under [groupKey]. */
    fun decryptGroupImage(fileBytes: ByteArray, groupKey: ByteArray): ByteArray? {
        if (fileBytes.size < NONCE_BYTES + MAC_BYTES) return null
        val nonce = fileBytes.copyOfRange(0, NONCE_BYTES)
        val sealed = fileBytes.copyOfRange(NONCE_BYTES, fileBytes.size)
        return openSecretbox(sealed, nonce, groupKey)
    }

    // ---- group custom stickers (design card §17.6) ----
    //
    // Sealed directly under the group key like a group image; the
    // gstk1: prefix is what marks the row as a sticker:
    //   gstk1:<key_version>:<storage path>

    fun encryptGroupSticker(
        imageBytes: ByteArray,
        path: String,
        groupKey: ByteArray,
        keyVersion: Int
    ): SealedGroupImage {
        val nonce = randomBytes(NONCE_BYTES)
        val sealed = ByteArray(imageBytes.size + MAC_BYTES)
        val rc = sodium.crypto_secretbox_easy(
            sealed, imageBytes, imageBytes.size.toLong(), nonce, groupKey
        )
        check(rc == 0) { "crypto_secretbox_easy(group sticker) failed" }
        return SealedGroupImage(
            fileBytes = nonce + sealed,
            payload = PREFIX_GROUP_STICKER + keyVersion + ":" + path
        )
    }

    fun parseGroupStickerPayload(payload: String): GroupImagePointer? {
        val parts = payload.trim().split(":", limit = 3)
        if (parts.size != 3 || parts[0] != "gstk1") return null
        val version = parts[1].toIntOrNull() ?: return null
        if (version < 1) return null
        val path = parts[2]
        if (path.isBlank() || !path.contains("/")) return null
        return GroupImagePointer(version, path, forwarded = false)
    }

    private fun openSecretbox(cipher: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray? {
        if (cipher.size < MAC_BYTES || key.size != SECRETBOX_KEY_BYTES) return null
        val plain = ByteArray(cipher.size - MAC_BYTES)
        val rc = sodium.crypto_secretbox_open_easy(
            plain, cipher, cipher.size.toLong(), nonce, key
        )
        return if (rc == 0) plain else null
    }

    // ---- shared ----

    private fun openBox(
        cipher: ByteArray,
        nonce: ByteArray,
        theirPublic: ByteArray,
        mySecret: ByteArray
    ): ByteArray? {
        if (cipher.size < MAC_BYTES) return null
        val plain = ByteArray(cipher.size - MAC_BYTES)
        val rc = sodium.crypto_box_open_easy(
            plain, cipher, cipher.size.toLong(), nonce, theirPublic, mySecret
        )
        return if (rc == 0) plain else null
    }

    private fun encode(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(bytes)

    private fun decode(text: String): ByteArray? = try {
        Base64.getDecoder().decode(text)
    } catch (e: IllegalArgumentException) {
        null
    }

    companion object {
        const val NONCE_BYTES = 24
        const val MAC_BYTES = 16
        const val SECRETBOX_KEY_BYTES = 32
        const val PREFIX_TEXT = "v1:"
        const val PREFIX_IMAGE = "img1:"
        const val PREFIX_IMAGE_FORWARDED = "img2:"
        const val PREFIX_VOICE = "aud1:"
        const val PREFIX_VOICE_FORWARDED = "aud2:"
        const val PREFIX_VIDEO = "vid1:"
        const val PREFIX_VIDEO_FORWARDED = "vid2:"
        const val PREFIX_GROUP_WRAP = "gw1:"
        const val PREFIX_GROUP_TEXT = "gv1:"
        const val PREFIX_GROUP_IMAGE = "gimg1:"
        const val PREFIX_GROUP_IMAGE_FORWARDED = "gimg2:"
        const val PREFIX_GROUP_VOICE = "gaud1:"
        const val PREFIX_GROUP_VOICE_FORWARDED = "gaud2:"
        const val PREFIX_GROUP_VIDEO = "gvid1:"
        const val PREFIX_GROUP_VIDEO_FORWARDED = "gvid2:"
        const val PREFIX_STICKER = "stk1:"
        const val PREFIX_GROUP_STICKER = "gstk1:"

        fun isTextPayload(payload: String): Boolean = payload.startsWith(PREFIX_TEXT)
        fun isStickerPayload(payload: String): Boolean =
            payload.startsWith(PREFIX_STICKER)
        fun isGroupStickerPayload(payload: String): Boolean =
            payload.startsWith(PREFIX_GROUP_STICKER)
        fun isImagePayload(payload: String): Boolean =
            payload.startsWith(PREFIX_IMAGE) || payload.startsWith(PREFIX_IMAGE_FORWARDED)
        fun isVoicePayload(payload: String): Boolean =
            payload.startsWith(PREFIX_VOICE) || payload.startsWith(PREFIX_VOICE_FORWARDED)
        fun isVideoPayload(payload: String): Boolean =
            payload.startsWith(PREFIX_VIDEO) || payload.startsWith(PREFIX_VIDEO_FORWARDED)
        fun isGroupTextPayload(payload: String): Boolean = payload.startsWith(PREFIX_GROUP_TEXT)
        fun isGroupImagePayload(payload: String): Boolean =
            payload.startsWith(PREFIX_GROUP_IMAGE) ||
                payload.startsWith(PREFIX_GROUP_IMAGE_FORWARDED)
        fun isGroupVoicePayload(payload: String): Boolean =
            payload.startsWith(PREFIX_GROUP_VOICE) ||
                payload.startsWith(PREFIX_GROUP_VOICE_FORWARDED)
        fun isGroupVideoPayload(payload: String): Boolean =
            payload.startsWith(PREFIX_GROUP_VIDEO) ||
                payload.startsWith(PREFIX_GROUP_VIDEO_FORWARDED)
    }
}
