package com.tuxunchat.android.crypto

import com.goterl.lazysodium.LazySodiumJava
import com.goterl.lazysodium.SodiumJava
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyRecoveryTest {

    private val sodium = LazySodiumJava(SodiumJava()).sodium
    private val recovery = KeyRecovery(sodium)

    private fun keyPair(): IdentityKeyPair {
        val pk = ByteArray(32)
        val sk = ByteArray(32)
        assertEquals(0, sodium.crypto_box_keypair(pk, sk))
        return IdentityKeyPair(pk, sk)
    }

    // ---- needs-recovery decision ----

    @Test
    fun needsRecovery_onlyWhenNoLocalKeyAndServerBackupExists() {
        assertTrue(RecoveryLogic.needsRecovery(hasLocalIdentity = false, serverBackup = "blob"))
        assertFalse(RecoveryLogic.needsRecovery(hasLocalIdentity = true, serverBackup = "blob"))
        assertFalse(RecoveryLogic.needsRecovery(hasLocalIdentity = false, serverBackup = null))
        assertFalse(RecoveryLogic.needsRecovery(hasLocalIdentity = false, serverBackup = ""))
        assertFalse(RecoveryLogic.needsRecovery(hasLocalIdentity = false, serverBackup = "  "))
        assertFalse(RecoveryLogic.needsRecovery(hasLocalIdentity = true, serverBackup = null))
    }

    @Test
    fun failureHint_countsAttempts() {
        // The logic only decides which hint (W2: texts are resources,
        // rendered by the screen); the attempt count rides along.
        assertEquals(RecoveryLogic.FailureHint.First, RecoveryLogic.failureHint(1))
        assertEquals(RecoveryLogic.FailureHint.Again(3), RecoveryLogic.failureHint(3))
    }

    // ---- public key derivation ----

    @Test
    fun derivePublicKey_matchesGeneratedKeypair() {
        val pair = keyPair()
        val derived = recovery.derivePublicKey(pair.secretKey)
        assertArrayEquals(pair.publicKey, derived)
    }

    @Test
    fun derivePublicKey_rejectsWrongSize() {
        assertNull(recovery.derivePublicKey(ByteArray(16)))
        assertNull(recovery.derivePublicKey(ByteArray(0)))
    }

    // ---- full restore roundtrip ----

    @Test
    fun restore_roundtripBringsBackOriginalKeypair() {
        val pair = keyPair()
        val blob = KeyBackup.encrypt(pair.secretKey, "recovery-password-1")
        val restored = recovery.restore(
            blob,
            "recovery-password-1",
            Base64.getEncoder().encodeToString(pair.publicKey)
        )
        assertEquals(pair, restored)
    }

    @Test
    fun restore_wrongPasswordFails() {
        val pair = keyPair()
        val blob = KeyBackup.encrypt(pair.secretKey, "right-password")
        assertNull(
            recovery.restore(
                blob,
                "wrong-password",
                Base64.getEncoder().encodeToString(pair.publicKey)
            )
        )
    }

    @Test
    fun restore_backupOfAnotherAccountFails() {
        val mine = keyPair()
        val other = keyPair()
        // The blob seals MY secret, but the profile advertises OTHER's
        // public key: the derived key must not match, restore refuses.
        val blob = KeyBackup.encrypt(mine.secretKey, "recovery-password-1")
        assertNull(
            recovery.restore(
                blob,
                "recovery-password-1",
                Base64.getEncoder().encodeToString(other.publicKey)
            )
        )
    }

    @Test
    fun restore_restoredKeyStillDecryptsOldMessages() {
        val mine = keyPair()
        val friend = keyPair()
        val crypto = MessageCrypto(sodium)
        val payload = crypto.encryptText("老消息", friend.secretKey, mine.publicKey)

        val blob = KeyBackup.encrypt(mine.secretKey, "recovery-password-1")
        val restored = recovery.restore(
            blob,
            "recovery-password-1",
            Base64.getEncoder().encodeToString(mine.publicKey)
        )!!
        assertEquals(
            "老消息",
            crypto.decryptText(payload, restored.secretKey, friend.publicKey)
        )
    }

    // ---- identity decision (audit C3) ----

    @Test
    fun identityDecision_noLocalKey_generatesAndPublishes() {
        // §74.9: generation is allowed ONLY when the profile
        // advertises no key at all — nothing exists to orphan.
        assertEquals(
            RecoveryLogic.IdentityDecision.GENERATE_AND_PUBLISH,
            RecoveryLogic.identityDecision(false, null, "")
        )
    }

    @Test
    fun identityDecision_noLocalKeyButServerHasKey_neverGenerates() {
        // §74.9 (the twin-package report): a fresh install of an
        // account that already has a key must route to recovery,
        // never silently mint + overwrite.
        assertEquals(
            RecoveryLogic.IdentityDecision.NO_LOCAL_BUT_SERVER_HAS_KEY,
            RecoveryLogic.identityDecision(false, null, "cHVi")
        )
    }

    @Test
    fun identityDecision_localKeyProfileBlank_publishesLocal() {
        assertEquals(
            RecoveryLogic.IdentityDecision.PUBLISH_LOCAL,
            RecoveryLogic.identityDecision(true, "cHVi", "")
        )
    }

    @Test
    fun identityDecision_matchingKeys_consistent() {
        assertEquals(
            RecoveryLogic.IdentityDecision.CONSISTENT,
            RecoveryLogic.identityDecision(true, "cHVi", "cHVi")
        )
    }

    @Test
    fun identityDecision_differentKeys_mismatch() {
        assertEquals(
            RecoveryLogic.IdentityDecision.MISMATCH,
            RecoveryLogic.identityDecision(true, "b2xk", "bmV3")
        )
    }

    @Test
    fun identityDecision_localKeyUnreadable_mismatchNotConsistent() {
        // A local key exists but its public half cannot be read: that
        // must never be treated as "consistent" with a non-blank
        // profile key.
        assertEquals(
            RecoveryLogic.IdentityDecision.MISMATCH,
            RecoveryLogic.identityDecision(true, null, "cHVi")
        )
    }
}
