package com.tuxunchat.android.crypto

import com.goterl.lazysodium.Sodium
import com.sun.jna.NativeLong
import java.util.Base64

/**
 * Password sealing for the local chat-history export (design card
 * §14.2). Standard libsodium primitives only: the key is derived
 * from the user's password with crypto_pwhash (argon2id, interactive
 * limits) and the payload is sealed with crypto_secretbox.
 *
 * File format (versioned; the whole thing is Base64 text):
 *   "TCEX1" | salt(16) | nonce(24) | secretbox ciphertext
 *
 * A wrong password or a damaged file fails the secretbox MAC check
 * and [open] returns null — nothing is ever partially decrypted.
 */
class ChatExportCrypto(private val sodium: Sodium) {

    fun seal(plain: ByteArray, password: String): String {
        require(plain.isNotEmpty()) { "nothing to export" }
        require(password.isNotEmpty()) { "password must not be empty" }
        val salt = randomBytes(SALT_BYTES)
        val nonce = randomBytes(NONCE_BYTES)
        val key = deriveKey(password, salt)
        val cipher = ByteArray(plain.size + MAC_BYTES)
        val rc = sodium.crypto_secretbox_easy(
            cipher, plain, plain.size.toLong(), nonce, key
        )
        check(rc == 0) { "crypto_secretbox_easy failed" }
        return Base64.getEncoder().encodeToString(MAGIC + salt + nonce + cipher)
    }

    /** The plaintext, or null when the password/file does not check out. */
    fun open(sealedText: String, password: String): ByteArray? {
        if (password.isEmpty()) return null
        val raw = decode(sealedText) ?: return null
        val salt = raw.copyOfRange(MAGIC.size, MAGIC.size + SALT_BYTES)
        val nonce = raw.copyOfRange(
            MAGIC.size + SALT_BYTES, MAGIC.size + SALT_BYTES + NONCE_BYTES
        )
        val cipher = raw.copyOfRange(MAGIC.size + SALT_BYTES + NONCE_BYTES, raw.size)
        // §125.2: a truncated file (decoded just past the header) has
        // a cipher shorter than the secretbox MAC — it can never open,
        // and building the plaintext array would throw
        // NegativeArraySizeException instead of returning null.
        if (cipher.size < MAC_BYTES) return null
        val key = deriveKey(password, salt)
        val plain = ByteArray(cipher.size - MAC_BYTES)
        val rc = sodium.crypto_secretbox_open_easy(
            plain, cipher, cipher.size.toLong(), nonce, key
        )
        return if (rc == 0) plain else null
    }

    private fun deriveKey(password: String, salt: ByteArray): ByteArray {
        val key = ByteArray(KEY_BYTES)
        val passwordBytes = password.toByteArray(Charsets.UTF_8)
        val rc = sodium.crypto_pwhash(
            key, KEY_BYTES.toLong(),
            passwordBytes, passwordBytes.size.toLong(),
            salt, OPS_LIMIT, NativeLong(MEM_LIMIT), ALG_ARGON2ID13
        )
        check(rc == 0) { "crypto_pwhash failed" }
        return key
    }

    private fun randomBytes(count: Int): ByteArray {
        val out = ByteArray(count)
        sodium.randombytes_buf(out, count)
        return out
    }

    companion object {
        private val MAGIC = "TCEX1".toByteArray(Charsets.US_ASCII)
        private const val SALT_BYTES = 16 // crypto_pwhash_SALTBYTES
        private const val NONCE_BYTES = 24 // crypto_secretbox_NONCEBYTES
        private const val KEY_BYTES = 32 // crypto_secretbox_KEYBYTES
        private const val MAC_BYTES = 16 // crypto_secretbox_MACBYTES
        private const val OPS_LIMIT = 2L // crypto_pwhash_OPSLIMIT_INTERACTIVE
        private const val MEM_LIMIT = 67_108_864L // crypto_pwhash_MEMLIMIT_INTERACTIVE
        private const val ALG_ARGON2ID13 = 2 // crypto_pwhash_ALG_ARGON2ID13

        /** True when [text] at least looks like one of our export files. */
        fun isExportText(text: String): Boolean = decode(text) != null

        private fun decode(text: String): ByteArray? {
            val raw = try {
                Base64.getDecoder().decode(text.trim())
            } catch (e: IllegalArgumentException) {
                return null
            }
            val header = MAGIC.size + SALT_BYTES + NONCE_BYTES + MAC_BYTES
            if (raw.size <= header) return null
            if (!raw.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null
            return raw
        }
    }
}
