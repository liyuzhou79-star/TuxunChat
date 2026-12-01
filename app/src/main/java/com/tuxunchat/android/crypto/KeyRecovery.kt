package com.tuxunchat.android.crypto

import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.Sodium
import com.goterl.lazysodium.SodiumAndroid

/** Pure decisions of the key-recovery flow, kept testable. */
object RecoveryLogic {

    /**
     * Recovery is needed when this device holds no identity but the
     * server profile carries a backup blob: the user can then restore
     * the original keypair with the recovery password instead of
     * silently minting a new one (which would orphan old messages).
     */
    fun needsRecovery(hasLocalIdentity: Boolean, serverBackup: String?): Boolean =
        !hasLocalIdentity && !serverBackup.isNullOrBlank()

    /** What login should do about the local identity vs the profile (audit C3). */
    enum class IdentityDecision {
        /** No local key: mint one and publish its public key. */
        GENERATE_AND_PUBLISH,

        /** Local key exists, profile has none: publish the local public key. */
        PUBLISH_LOCAL,

        /** Local public key matches the profile: nothing to do. */
        CONSISTENT,

        /**
         * Local key exists but the profile advertises a different
         * public key: neither side can decrypt the other — route to
         * the recovery flow instead of sailing on silently.
         */
        MISMATCH
    }

    fun identityDecision(
        hasLocalIdentity: Boolean,
        localPublicKey: String?,
        profilePublicKey: String
    ): IdentityDecision = when {
        !hasLocalIdentity -> IdentityDecision.GENERATE_AND_PUBLISH
        profilePublicKey.isBlank() -> IdentityDecision.PUBLISH_LOCAL
        localPublicKey != null && localPublicKey == profilePublicKey -> IdentityDecision.CONSISTENT
        else -> IdentityDecision.MISMATCH
    }

    /** Plain-language hint shown after a failed restore attempt. */
    fun failureHint(failedAttempts: Int): String =
        // Audit W2: the texts live in resources (recovery_hint_1 /
        // recovery_hint_n, zh + en); the old hardcoded Chinese
        // fallbacks behind ifEmpty are gone — Str is initialized in
        // Application.onCreate, long before this can be called.
        if (failedAttempts <= 1) {
            com.tuxunchat.android.util.Str.get(
                com.tuxunchat.android.R.string.recovery_hint_1
            )
        } else {
            com.tuxunchat.android.util.Str.get(
                com.tuxunchat.android.R.string.recovery_hint_n, failedAttempts
            )
        }
}

/**
 * Derives the X25519 public key from a secret key with libsodium's
 * scalarmult base op, so a restored secret can be checked against
 * the public key the server profile advertises before it is trusted.
 */
class KeyRecovery(private val sodium: Sodium) {

    fun derivePublicKey(secretKey: ByteArray): ByteArray? {
        if (secretKey.size != SECRET_BYTES) return null
        val public = ByteArray(SECRET_BYTES)
        val rc = sodium.crypto_scalarmult_base(public, secretKey)
        return if (rc == 0) public else null
    }

    /**
     * Full restore check: unseal [blob] with [recoveryPassword] and
     * confirm the secret inside belongs to [expectedPublicKeyBase64]'s
     * keypair. Returns the keypair, or null on any mismatch.
     */
    fun restore(
        blob: String,
        recoveryPassword: String,
        expectedPublicKeyBase64: String
    ): IdentityKeyPair? {
        val secret = KeyBackup.decrypt(blob, recoveryPassword) ?: return null
        val derived = derivePublicKey(secret) ?: return null
        val expected = try {
            java.util.Base64.getDecoder().decode(expectedPublicKeyBase64.trim())
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (!derived.contentEquals(expected)) return null
        return IdentityKeyPair(publicKey = derived, secretKey = secret)
    }

    companion object {
        const val SECRET_BYTES = 32
    }
}

/** Builds the production [KeyRecovery] on the Android libsodium binding. */
object KeyRecoveryFactory {
    fun create(): KeyRecovery {
        val lazy = LazySodiumAndroid(SodiumAndroid())
        return KeyRecovery(lazy.sodium)
    }
}
