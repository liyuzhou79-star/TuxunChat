package com.tuxunchat.android.crypto

import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid
import java.util.Base64

/** An X25519 identity keypair (libsodium crypto_box), the E2EE foundation. */
data class IdentityKeyPair(
    val publicKey: ByteArray,
    val secretKey: ByteArray
) {
    val publicKeyBase64: String
        get() = Base64.getEncoder().encodeToString(publicKey)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IdentityKeyPair) return false
        return publicKey.contentEquals(other.publicKey) && secretKey.contentEquals(other.secretKey)
    }

    override fun hashCode(): Int =
        31 * publicKey.contentHashCode() + secretKey.contentHashCode()
}

interface IdentityKeyGenerator {
    fun generate(): IdentityKeyPair
}

/** Real generator backed by libsodium. No hand-rolled primitives anywhere. */
class LazysodiumIdentityKeyGenerator : IdentityKeyGenerator {
    override fun generate(): IdentityKeyPair {
        val sodium = LazySodiumAndroid(SodiumAndroid())
        val keyPair = sodium.cryptoBoxKeypair()
        return IdentityKeyPair(
            publicKey = keyPair.publicKey.asBytes,
            secretKey = keyPair.secretKey.asBytes
        )
    }
}
