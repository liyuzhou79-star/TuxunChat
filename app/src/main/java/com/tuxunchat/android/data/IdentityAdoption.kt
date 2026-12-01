package com.tuxunchat.android.data

import com.tuxunchat.android.crypto.IdentityKeyPair

/**
 * The safe order for knowingly abandoning the backed-up identity
 * and minting a new one (audit D3, design card §32.3).
 *
 * The old flow stored the new keypair into the local vault FIRST
 * and published the new public key second: when the publish failed
 * (offline, server refusal), the device already held the new key,
 * the server still advertised the old one, and the old key was
 * gone from the device — a "just retry" failure that was anything
 * but lossless. This flow fixes the order and makes it testable:
 *
 * 1. generate — the new keypair exists only in memory;
 * 2. publish — the server profile must accept the new public key
 *    FIRST. Failure aborts here: the vault is untouched, the old
 *    identity is fully intact, a retry really is lossless;
 * 3. store — only a published keypair is written to the vault;
 * 4. clear backups — the recovery-password backup wraps the OLD
 *    secret key. Left in place it would restore a key whose
 *    public half no longer matches the profile (a trap on the
 *    next device), so the local blob and the server copy are
 *    deleted. Best-effort: a failure here never un-adopts the new
 *    key, it is reported in the outcome instead of hidden.
 */
class IdentityAdoptionFlow(
    private val generate: () -> IdentityKeyPair?,
    private val publish: suspend (IdentityKeyPair) -> Boolean,
    private val storeLocal: (IdentityKeyPair) -> Unit,
    private val clearBackups: suspend () -> Boolean
) {

    sealed interface Outcome {
        /** New key published, stored locally; [backupCleared] says whether step 4 fully landed. */
        data class Adopted(
            val keyPair: IdentityKeyPair,
            val backupCleared: Boolean
        ) : Outcome

        /** Step 1 failed; nothing was touched anywhere. */
        data object GenerationFailed : Outcome

        /** Step 2 failed; the local vault still holds the old key, untouched. */
        data object PublishFailed : Outcome

        /** Step 3 failed after a successful publish (server/local disagree; the recovery gate will sort it out). */
        data object StoreFailed : Outcome
    }

    suspend fun run(): Outcome {
        val keyPair = generate() ?: return Outcome.GenerationFailed
        val published = try {
            publish(keyPair)
        } catch (e: Exception) {
            false
        }
        if (!published) return Outcome.PublishFailed
        try {
            storeLocal(keyPair)
        } catch (e: Exception) {
            return Outcome.StoreFailed
        }
        val cleared = try {
            clearBackups()
        } catch (e: Exception) {
            false
        }
        return Outcome.Adopted(keyPair, cleared)
    }
}
