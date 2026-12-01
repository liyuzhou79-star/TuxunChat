package com.tuxunchat.android.crypto

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based backup of the identity secret key.
 *
 * Construction (standard primitives only, nothing home-grown):
 * PBKDF2-HMAC-SHA256 derives an AES-256 key from the recovery password,
 * then the secret key is sealed with AES-256-GCM. The blob is
 * Base64( magic | salt | iv | ciphertext ) so a wrong password or a
 * damaged blob simply fails the GCM tag check and returns null.
 */
object KeyBackup {

    private val MAGIC = "TCKB1".toByteArray(Charsets.US_ASCII)
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val ITERATIONS = 210_000
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128

    fun encrypt(
        secretKey: ByteArray,
        recoveryPassword: String,
        random: SecureRandom = SecureRandom()
    ): String {
        require(secretKey.isNotEmpty()) { "secret key must not be empty" }
        require(recoveryPassword.isNotEmpty()) { "recovery password must not be empty" }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            deriveKey(recoveryPassword, salt, ITERATIONS),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        val sealed = cipher.doFinal(secretKey)
        val blob = MAGIC + salt + iv + sealed
        return Base64.getEncoder().encodeToString(blob)
    }

    /** Returns the secret key, or null when the password/blob is wrong. */
    fun decrypt(blob: String, recoveryPassword: String): ByteArray? {
        if (recoveryPassword.isEmpty()) return null
        val raw = try {
            Base64.getDecoder().decode(blob.trim())
        } catch (e: IllegalArgumentException) {
            return null
        }
        val header = MAGIC.size + SALT_BYTES + IV_BYTES
        if (raw.size <= header) return null
        if (!raw.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null
        val salt = raw.copyOfRange(MAGIC.size, MAGIC.size + SALT_BYTES)
        val iv = raw.copyOfRange(MAGIC.size + SALT_BYTES, header)
        val sealed = raw.copyOfRange(header, raw.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(recoveryPassword, salt, ITERATIONS),
                GCMParameterSpec(GCM_TAG_BITS, iv)
            )
            cipher.doFinal(sealed)
        } catch (e: Exception) {
            null
        }
    }

    internal fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }
}
