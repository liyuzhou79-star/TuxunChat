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
