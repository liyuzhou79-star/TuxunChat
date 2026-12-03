package com.tuxunchat.android.crypto

/**
 * Key-backup upload reconciliation (design card §125.1).
 *
 * The server-side backup list is the only copy of a key era that
 * another device can reach. When an upload of the newest era
 * fails (a transient network drop between the publish and the
 * upsert), the new code works only on this device — and the old
 * [AuthRepository.ensureAccountCode] early-returned on the local
 * code forever after, so the stranded era never healed. The
 * decision here is pure so the rule can be pinned by tests:
 * re-upload exactly when this device holds a code whose tag the
 * server list does not contain.
 */
object KeyBackupSyncLogic {

    /**
     * True when the local backup blob must be re-uploaded: this
     * device holds a code ([localTag]) whose entry is missing from
     * the server list ([serverTags]). A null local tag means "no
     * code held" (nothing to sync); a null entry in the server
     * list is a legacy password-sealed blob and never counts as a
     * match for a code tag.
     */
    fun shouldReupload(localTag: String?, serverTags: List<String?>): Boolean {
        if (localTag == null) return false
        return serverTags.none { it == localTag }
    }
}
