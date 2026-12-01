package com.tuxunchat.android.crypto

import java.security.MessageDigest
import java.util.Base64

/** Human-checkable fingerprint of an identity public key: SHA-256, grouped hex. */
object PublicKeyFingerprint {

    fun fingerprintHex(publicKey: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKey)
        return digest.joinToString("") { "%02X".format(it) }
    }

    /** "A1B2 C3D4 ..." style grouping for easy eyeball comparison. */
    fun grouped(publicKey: ByteArray): String =
        fingerprintHex(publicKey).chunked(4).joinToString(" ")

    fun ofBase64(publicKeyBase64: String): String? {
        val bytes = try {
            Base64.getDecoder().decode(publicKeyBase64.trim())
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (bytes.isEmpty()) return null
        return grouped(bytes)
    }
}
