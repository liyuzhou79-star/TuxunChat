package com.tuxunchat.android.data

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §63 F3/F4: removing an account from this device must take ALL
 * of its per-account residue with it — the corrupt-evidence and
 * temp siblings of every store file, and the per-account
 * directories (favorites, stickers, status local copies) — while
 * leaving every other account's files untouched.
 */
class AccountScopeCleanupTest {

    @Test
    fun deleteAccountFilesRemovesSiblingsAndScopedDirs() {
        val dir = Files.createTempDirectory("account-scope-test").toFile()
        try {
            val uid = "user-a"
            val other = "user-b"
            // The removed account's files, incl. §63 F4 siblings.
            val mine = listOf(
                "chat_store_$uid.json",
                "chat_store_$uid.json.corrupt",
                "chat_store_$uid.json.tmp",
                "reminders_$uid.json",
                "reminders_$uid.json.corrupt",
                "video_subs_$uid.json",
                "identity_key_$uid.txt"
            )
            for (name in mine) File(dir, name).writeText("x")
            for (name in listOf("favorites_$uid", "stickers_$uid", "status_local_$uid")) {
                val sub = File(dir, name)
                sub.mkdirs()
                File(sub, "blob.bin").writeText("x")
            }
            // Another account's files must survive untouched.
            val theirs = listOf(
                "chat_store_$other.json",
                "chat_store_$other.json.corrupt",
                "reminders_$other.json"
            )
            for (name in theirs) File(dir, name).writeText("x")
            val theirDir = File(dir, "status_local_$other")
            theirDir.mkdirs()
            File(theirDir, "blob.bin").writeText("x")
            // Legacy global names belong to whoever adopted them.
            File(dir, "chat_store.json").writeText("x")

            AccountScope.deleteAccountFiles(dir, uid)

            for (name in mine) {
                assertFalse("$name must be deleted", File(dir, name).exists())
            }
            for (name in listOf("favorites_$uid", "stickers_$uid", "status_local_$uid")) {
                assertFalse("$name must be deleted", File(dir, name).exists())
            }
            for (name in theirs) {
                assertTrue("$name must survive", File(dir, name).exists())
            }
            assertTrue("the other account's status dir must survive", theirDir.exists())
            assertTrue("legacy global file must survive", File(dir, "chat_store.json").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * §124.2: the six per-account files the list used to miss —
     * removing the account must take them too, or they resurrect
     * on re-login with the same uid (authorized peer keys,
     * recalled texts, pending-transfer notes, fold state,
     * temp-room prefs, stored push token).
     */
    @Test
    fun deleteAccountFilesRemovesTheSix124Files() {
        val dir = Files.createTempDirectory("account-scope-124-test").toFile()
        try {
            val uid = "user-a"
            val other = "user-b"
            val mine = listOf(
                "peer_key_archive_$uid.json",
                "peer_key_archive_$uid.json.corrupt",
                "recalled_$uid.json",
                "recalled_$uid.json.tmp",
                "pending_transfers_$uid.json",
                "pinned_fold_$uid.json",
                "temp_room_prefs_$uid.json",
                "push_token_$uid.json"
            )
            for (name in mine) File(dir, name).writeText("x")
            // Another account's copies of the same six must survive.
            val theirs = listOf(
                "peer_key_archive_$other.json",
                "recalled_$other.json",
                "pending_transfers_$other.json",
                "pinned_fold_$other.json",
                "temp_room_prefs_$other.json",
                "push_token_$other.json"
            )
            for (name in theirs) File(dir, name).writeText("x")

            AccountScope.deleteAccountFiles(dir, uid)

            for (name in mine) {
                assertFalse("$name must be deleted", File(dir, name).exists())
            }
            for (name in theirs) {
                assertTrue("$name must survive", File(dir, name).exists())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * §131.2: the four KeyVault files the list used to miss —
     * removing the account must take them too, or the retired
     * key ring, the key-birth stamp, the 32-digit account code
     * and the sealed login-code payload resurrect on re-login
     * with the same uid (same class as §124.2).
     */
    @Test
    fun deleteAccountFilesRemovesTheFour131VaultFiles() {
        val dir = Files.createTempDirectory("account-scope-131-test").toFile()
        try {
            val uid = "user-a"
            val other = "user-b"
            val mine = listOf(
                "identity_ring_$uid.txt",
                "identity_ring_$uid.txt.corrupt",
                "identity_born_$uid.txt",
                "identity_born_$uid.txt.tmp",
                "identity_code_$uid.txt",
                "identity_loginqr_$uid.txt"
            )
            for (name in mine) File(dir, name).writeText("x")
            // Another account's copies of the same four must survive.
            val theirs = listOf(
                "identity_ring_$other.txt",
                "identity_born_$other.txt",
                "identity_code_$other.txt",
                "identity_loginqr_$other.txt"
            )
            for (name in theirs) File(dir, name).writeText("x")

            AccountScope.deleteAccountFiles(dir, uid)

            for (name in mine) {
                assertFalse("$name must be deleted", File(dir, name).exists())
            }
            for (name in theirs) {
                assertTrue("$name must survive", File(dir, name).exists())
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
