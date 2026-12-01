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

    /** Encrypts [imageBytes] for the peer; [path] is the storage object path. */
    fun encryptImage(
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
        val payload = PREFIX_IMAGE + encode(boxNonce) + ":" + encode(wrapped) + ":" + path
        return SealedImage(fileBytes = fileNonce + sealed, payload = payload)
    }

    data class ImagePointer(val boxNonce: ByteArray, val wrappedKey: ByteArray, val path: String) {
        override fun equals(other: Any?): Boolean =
            other is ImagePointer && boxNonce.contentEquals(other.boxNonce) &&
                wrappedKey.contentEquals(other.wrappedKey) && path == other.path

        override fun hashCode(): Int =
            31 * (31 * boxNonce.contentHashCode() + wrappedKey.contentHashCode()) + path.hashCode()
    }

    fun parseImagePayload(payload: String): ImagePointer? {
        val parts = payload.trim().split(":", limit = 4)
        if (parts.size != 4 || parts[0] != "img1") return null
        val nonce = decode(parts[1]) ?: return null
        val wrapped = decode(parts[2]) ?: return null
        val path = parts[3]
        if (nonce.size != NONCE_BYTES || wrapped.size != SECRETBOX_KEY_BYTES + MAC_BYTES) return null
        if (path.isBlank() || !path.contains("/")) return null
        return ImagePointer(nonce, wrapped, path)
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

        fun isTextPayload(payload: String): Boolean = payload.startsWith(PREFIX_TEXT)
        fun isImagePayload(payload: String): Boolean = payload.startsWith(PREFIX_IMAGE)
    }
}
