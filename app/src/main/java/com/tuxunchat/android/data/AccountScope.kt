package com.tuxunchat.android.data

import java.io.File

/**
 * Account binding for every on-device store (audit A1, design card
 * §16): all local chat data and key material lives in per-account
 * files, so two accounts sharing one phone never see each other's
 * rows, drafts or keys. [currentUid] is set by
 * [com.tuxunchat.android.TuxunChatApp.bindAccount] at the three
 * moments an account becomes active or stops being active.
 *
 * Legacy adoption: pre-1.9.2 builds kept one global file per store.
 * The first account bound after the upgrade adopts those files —
 * on a real device they can only belong to that one account (the
 * app never supported switching accounts before), and if a shared
 * phone ever proves otherwise, the identity-mismatch recovery flow
 * (§16 C3) is the safety net.
 */
object AccountScope {

    @Volatile
    var currentUid: String? = null
        private set

    fun set(uid: String?) {
        currentUid = uid
    }

    /** The [scopedName] file for an account, adopting [legacyName] once. */
    fun scopedFile(filesDir: File, legacyName: String, scopedName: String): File {
        val scoped = File(filesDir, scopedName)
        if (!scoped.exists()) {
            val legacy = File(filesDir, legacyName)
            if (legacy.exists()) {
                runCatching { legacy.renameTo(scoped) }
            }
        }
        return scoped
    }

    /**
     * Deletes every per-account file and directory of [uid]
     * (design card §17.2, removing an account from this device).
     * Only the scoped names are touched — the legacy global names
     * belong to whichever account adopted them, never to [uid]
     * directly.
     */
    fun deleteAccountFiles(filesDir: File, uid: String) {
        val fileNames = listOf(
            "chat_store_$uid.json",
            "group_store_$uid.json",
            "drafts_$uid.json",
            "remarks_$uid.json",
            "identity_key_$uid.txt",
            "identity_backup_$uid.txt",
            // §131.2: four more KeyVault files the list used to
            // miss (same class as §124.2) — the retired-key ring,
            // the key-birth stamp, the 32-digit account code and
            // the sealed login-code payload. All per-account, all
            // secret or identity material, all survived removal
            // and came back on re-login with the same uid.
            "identity_ring_$uid.txt",
            "identity_born_$uid.txt",
            "identity_code_$uid.txt",
            "identity_loginqr_$uid.txt",
            "group_keys_vault_$uid.txt",
            "local_avatar_$uid.jpg",
            // Audit D8 (§32.8): the friend-tags store and the
            // export-destroy schedule are per-account too — they
            // used to survive account removal.
            "tags_$uid.json",
            "destroy_schedule_$uid.json",
            // Audit D7 (§33.2): the chat background is per-account too.
            "chat_bg_$uid.jpg",
            // §59.21: the cold-start profile cache is per-account too.
            "profile_cache_$uid.json",
            // §120: the cached friend profiles are per-account too.
            com.tuxunchat.android.util.ProfileCacheLogic.fileNameFor(uid),
            // §59.10: message reminders are per-account too.
            "reminders_$uid.json",
            // §59.25: channel subscriptions are per-account too.
            "video_subs_$uid.json",
            // §96.2: an unfinished moments post is per-account too.
            "moments_draft_$uid.json",
            // §110.1: pinned messages are per-account too.
            "pins_$uid.json",
            // §124.2: six more per-account files used to survive
            // removal and resurrect on re-login with the same uid:
            // the authorized peer-key baseline, recalled-message
            // texts, pending-transfer notes, the pinned-fold state,
            // temp-room prefs, and the stored FCM token (the token
            // itself is device-level and re-uploads on refresh, but
            // the promise above is ALL files).
            "peer_key_archive_$uid.json",
            "recalled_$uid.json",
            "pending_transfers_$uid.json",
            "pinned_fold_$uid.json",
            "temp_room_prefs_$uid.json",
            "push_token_$uid.json"
        )
        for (name in fileNames) {
            runCatching { File(filesDir, name).delete() }
            // §63 F4: the corrupt-evidence sibling a store may have
            // preserved (audit D15) and the atomic-write temp file
            // belong to the account too — they used to survive
            // removal as orphaned ciphertext.
            runCatching { File(filesDir, "$name.corrupt").delete() }
            runCatching { File(filesDir, "$name.tmp").delete() }
        }
        for (name in listOf(
            "favorites_$uid",
            "stickers_$uid",
            // §63 F3: my status background local copies.
            "status_local_$uid",
            // §96.2: the moments-draft media directory.
            "moments_draft_$uid"
        )) {
            runCatching { File(filesDir, name).deleteRecursively() }
        }
    }

    /** The [scopedName] directory for an account, adopting [legacyName] once. */
    fun scopedDir(filesDir: File, legacyName: String, scopedName: String): File {
        val scoped = File(filesDir, scopedName)
        if (!scoped.exists()) {
            val legacy = File(filesDir, legacyName)
            if (legacy.exists() && legacy.isDirectory) {
                runCatching { legacy.renameTo(scoped) }
            }
        }
        scoped.mkdirs()
        return scoped
    }
}
