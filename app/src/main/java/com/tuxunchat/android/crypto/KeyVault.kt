package com.tuxunchat.android.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the identity secret key on-device, wrapped by an AES key that
 * lives in the Android Keystore and never leaves secure storage.
 * On-disk format: one text file with the public key (not secret) plus
 * Base64(iv) : Base64(wrapped secret).
 *
 * The file is per-account since 1.9.2 (audit A1): [bindAccount]
 * points the vault at `identity_key_<uid>.txt` (and the backup blob
 * at `identity_backup_<uid>.txt`); while unbound the vault reports
 * no identity, so one account's key can never be picked up as
 * another account's.
 */
class KeyVault(context: Context) {

    private val appContext = context.applicationContext

    @Volatile
    private var boundUid: String? = null

    /**
     * In-memory cache of the unwrapped pair (§46 F1): loading used
     * to re-read the identity file and run a Keystore AES-GCM
     * unwrap on EVERY call, and decryption calls it once per
     * message — the cost grew with the message count for no reason.
     * Same pattern GroupKeyVault already uses. Memory only, never
     * persisted; dropped whenever the binding changes, and
     * [store] re-seeds it with the pair it just wrote (every
     * identity write in the app goes through [store]).
     */
    @Volatile
    private var cachedPair: IdentityKeyPair? = null

    @Volatile
    private var cachedForUid: String? = null

    /** Switches the vault to [uid]'s files (null = no account). */
    fun bindAccount(uid: String?) {
        if (uid != boundUid) {
            cachedPair = null
            cachedForUid = null
        }
        boundUid = uid
    }

    private val file: File
        get() = boundUid?.let {
            com.tuxunchat.android.data.AccountScope.scopedFile(
                appContext.filesDir, "identity_key.txt", "identity_key_$it.txt"
            )
        } ?: unboundPath("identity_key.txt")

    private val backupFile: File
        get() = boundUid?.let {
            com.tuxunchat.android.data.AccountScope.scopedFile(
                appContext.filesDir, "identity_backup.txt", "identity_backup_$it.txt"
            )
        } ?: unboundPath("identity_backup.txt")

    private val bornFile: File
        get() = boundUid?.let {
            com.tuxunchat.android.data.AccountScope.scopedFile(
                appContext.filesDir, "identity_born.txt", "identity_born_$it.txt"
            )
        } ?: unboundPath("identity_born.txt")

    private val ringFile: File
        get() = boundUid?.let {
            com.tuxunchat.android.data.AccountScope.scopedFile(
                appContext.filesDir, "identity_ring.txt", "identity_ring_$it.txt"
            )
        } ?: unboundPath("identity_ring.txt")

    private val codeFile: File
        get() = boundUid?.let {
            com.tuxunchat.android.data.AccountScope.scopedFile(
                appContext.filesDir, "identity_code.txt", "identity_code_$it.txt"
            )
        } ?: unboundPath("identity_code.txt")

    private val loginQrFile: File
        get() = boundUid?.let {
            com.tuxunchat.android.data.AccountScope.scopedFile(
                appContext.filesDir, "identity_loginqr.txt", "identity_loginqr_$it.txt"
            )
        } ?: unboundPath("identity_loginqr.txt")

    /**
     * The key-birth stamp (§74.9): when the CURRENT keypair was
     * freshly generated on this device, epoch ms. 0 (or no file)
     * means "the original key" — a restored backup, a legacy
     * install that predates the stamp, anything we must not blame
     * for old messages failing to open. The undecryptable-copy
     * classifier reads it: a message older than the birth of the
     * key now held was necessarily sealed to a previous key.
     */
    fun keyBornMs(): Long {
        if (boundUid == null) return 0L
        return runCatching {
            bornFile.takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull() ?: 0L
        }.getOrDefault(0L)
    }

    /** Records that the keypair now stored was generated on this device just now. */
    fun markKeyBornNow() {
        if (boundUid == null) return
        runCatching {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                bornFile, System.currentTimeMillis().toString()
            )
        }
    }

    /** Records that the keypair now stored is the account's original (restored) key. */
    fun markKeyBornOriginal() {
        if (boundUid == null) return
        runCatching {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(bornFile, "0")
        }
    }

    /**
     * Audit D13: while no account is bound the vault must never
     * resolve to the legacy global files — a stray write there
     * would be "adopted" by whichever account binds next, handing
     * one account's identity key to another. Unbound reads look in
     * a scratch directory that nothing ever writes to, and unbound
     * writes are refused outright ([store]/[saveBackupBlob]).
     */
    private fun unboundPath(name: String): File =
        File(File(appContext.filesDir, ".unbound"), name)

    /**
     * Audit D11: an identity exists only when the full key pair
     * loads — a file whose public line survived but whose wrapped
     * secret is truncated must read as "no identity", so the
     * recovery entry can trigger instead of a dead state that
     * passes the gate yet decrypts nothing.
     */
    fun hasIdentity(): Boolean = boundUid != null && loadKeyPair() != null

    fun publicKeyBase64(): String? = readLines()?.getOrNull(0)?.takeIf { it.isNotBlank() }

    fun store(keyPair: IdentityKeyPair) {
        // Audit D13: never write an identity while unbound (see
        // [unboundPath]); every legitimate flow binds first.
        check(boundUid != null) { "KeyVault.store called with no account bound" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val wrapped = cipher.doFinal(keyPair.secretKey)
        val encoder = Base64.getEncoder()
        val text = listOf(
            keyPair.publicKeyBase64,
            encoder.encodeToString(cipher.iv),
            encoder.encodeToString(wrapped)
        ).joinToString("\n")
        // Audit D11: temp file + rename, never a half-written vault.
        com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(file, text)
        // §46 F1: the pair just written is the identity now — seed
        // the cache with it so the next load does not unwrap again.
        cachedPair = keyPair
        cachedForUid = boundUid
    }

    fun loadSecretKey(): ByteArray? {
        val lines = readLines() ?: return null
        if (lines.size < 3) return null
        return try {
            val decoder = Base64.getDecoder()
            val iv = decoder.decode(lines[1])
            val wrapped = decoder.decode(lines[2])
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv))
            cipher.doFinal(wrapped)
        } catch (e: Exception) {
            null
        }
    }

    fun loadKeyPair(): IdentityKeyPair? {
        // §46 F1: serve the unwrapped pair from memory while the
        // binding is unchanged; only a miss pays the file read and
        // the Keystore unwrap.
        val uid = boundUid
        val cached = cachedPair
        if (cached != null && uid != null && cachedForUid == uid) {
            return cached
        }
        val publicB64 = publicKeyBase64() ?: return null
        val secret = loadSecretKey() ?: return null
        val public = try {
            Base64.getDecoder().decode(publicB64)
        } catch (e: IllegalArgumentException) {
            return null
        }
        val pair = IdentityKeyPair(public, secret)
        if (uid != null) {
            cachedPair = pair
            cachedForUid = uid
        }
        return pair
    }

    // ---- keyring: archived pairs of previous key eras (§75.3) ----
    //
    // Refreshing the identity key must not orphan the history the
    // old key still opens: the retired pair moves here, and every
    // decrypt path tries current + ring. On-disk lines mirror the
    // main file's treatment — public key in the clear (it is not
    // secret), secret wrapped by the same Keystore key:
    //   pubB64 : ivB64 : wrappedB64

    private fun wrapBytes(plain: ByteArray): Pair<String, String> {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val wrapped = cipher.doFinal(plain)
        val encoder = Base64.getEncoder()
        return encoder.encodeToString(cipher.iv) to encoder.encodeToString(wrapped)
    }

    private fun unwrapBytes(ivB64: String, wrappedB64: String): ByteArray? = try {
        val decoder = Base64.getDecoder()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE, wrapKey(),
            GCMParameterSpec(128, decoder.decode(ivB64))
        )
        cipher.doFinal(decoder.decode(wrappedB64))
    } catch (e: Exception) {
        null
    }

    /** All archived pairs (never includes the current pair). */
    fun archivedPairs(): List<IdentityKeyPair> {
        if (boundUid == null || !ringFile.exists()) return emptyList()
        val currentPub = publicKeyBase64()
        // §125.5: a damaged ring file must not take down decryption —
        // the current pair still opens its own history; the retired
        // eras are simply invisible until the file is repaired, and
        // the damaged file itself is preserved by the .corrupt rule.
        val lines = runCatching { ringFile.readText() }.getOrNull()
            ?: return emptyList()
        return lines.split("\n").mapNotNull { line ->
            val parts = line.trim().split(":")
            if (parts.size != 3) return@mapNotNull null
            if (parts[0] == currentPub) return@mapNotNull null
            val secret = unwrapBytes(parts[1], parts[2]) ?: return@mapNotNull null
            val public = try {
                Base64.getDecoder().decode(parts[0])
            } catch (e: IllegalArgumentException) {
                return@mapNotNull null
            }
            IdentityKeyPair(public, secret)
        }
    }

    /** Current pair first, then the ring, deduplicated by public key. */
    fun allPairs(): List<IdentityKeyPair> {
        val out = mutableListOf<IdentityKeyPair>()
        loadKeyPair()?.let { out += it }
        for (pair in archivedPairs()) {
            if (out.none { it.publicKeyBase64 == pair.publicKeyBase64 }) out += pair
        }
        return out
    }

    /** Moves [pair] into the ring (idempotent per public key). */
    fun archivePair(pair: IdentityKeyPair) {
        check(boundUid != null) { "KeyVault.archivePair called with no account bound" }
        val existing = archivedPairs().filterNot {
            it.publicKeyBase64 == pair.publicKeyBase64
        }
        val all = existing + pair
        val text = all.joinToString("\n") { p ->
            val (iv, wrapped) = wrapBytes(p.secretKey)
            listOf(p.publicKeyBase64, iv, wrapped).joinToString(":")
        }
        com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(ringFile, text)
    }

    /** How many retired eras this device still holds keys for. */
    fun archivedCount(): Int = archivedPairs().size

    // ---- the 32-digit account code of the CURRENT pair (§75.1) ----
    //
    // The code is a bearer credential for the identity key, so it
    // is stored with the same Keystore wrapping as the secret key
    // itself — never in the clear, never in preferences.

    fun saveAccountCode(code: String) {
        check(boundUid != null) { "KeyVault.saveAccountCode called with no account bound" }
        val (iv, wrapped) = wrapBytes(code.toByteArray(Charsets.UTF_8))
        com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
            codeFile, "$iv:$wrapped"
        )
    }

    fun accountCode(): String? {
        if (boundUid == null || !codeFile.exists()) return null
        val parts = codeFile.readText().trim().split(":")
        if (parts.size != 2) return null
        val plain = unwrapBytes(parts[0], parts[1]) ?: return null
        return String(plain, Charsets.UTF_8).takeIf { AccountCodeLogic.isCode(it) }
    }

    fun clearAccountCode() {
        if (boundUid == null) return
        runCatching { codeFile.delete() }
    }

    // ---- the two-in-one login code (§75.5) ----
    //
    // Only the SEALED payload is stored (it is ciphertext under
    // the user's code password; the plaintext credential exists
    // only in memory while a login runs). Line 2 flags staleness:
    // after a key refresh the payload still carries the OLD code
    // until the user re-saves the login code.

    fun saveLoginQr(sealedPayload: String) {
        check(boundUid != null) { "KeyVault.saveLoginQr called with no account bound" }
        com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
            loginQrFile, sealedPayload + "\nOK"
        )
    }

    fun loginQrPayload(): String? {
        if (boundUid == null || !loginQrFile.exists()) return null
        return loginQrFile.readText().split("\n").firstOrNull()?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    fun loginQrStale(): Boolean {
        if (boundUid == null || !loginQrFile.exists()) return false
        return loginQrFile.readText().split("\n").getOrNull(1)?.trim() == "STALE"
    }

    fun markLoginQrStale() {
        val payload = loginQrPayload() ?: return
        com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
            loginQrFile, payload + "\nSTALE"
        )
    }

    fun clearLoginQr() {
        if (boundUid == null) return
        runCatching { loginQrFile.delete() }
    }

    // ---- recovery-password backup blob (stored locally in v1) ----

    fun saveBackupBlob(blob: String) {
        // Audit D13: same unbound refusal as [store].
        check(boundUid != null) { "KeyVault.saveBackupBlob called with no account bound" }
        com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(backupFile, blob)
    }

    /**
     * Deletes the local backup blob (audit D3): after a new
     * identity is adopted, the blob still wraps the abandoned key
     * and must not survive to be "restored" later. Bound accounts
     * only — while unbound the vault must not touch the legacy
     * global file (audit D13).
     */
    fun clearBackupBlob() {
        if (boundUid == null) return
        runCatching { backupFile.delete() }
    }

    fun backupBlob(): String? =
        if (backupFile.exists()) backupFile.readText().trim().ifEmpty { null } else null

    fun hasBackup(): Boolean = backupBlob() != null

    private fun readLines(): List<String>? {
        if (!file.exists()) return null
        val lines = file.readText().split("\n").map { it.trim() }
        return lines.takeIf { it.size >= 1 && it[0].isNotBlank() }
    }

    private fun wrapKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(WRAP_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                WRAP_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val WRAP_ALIAS = "tuxunchat_identity_wrap"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
