package com.tuxunchat.android.util

import java.io.File

/**
 * Crash-safe file writes for the on-device stores (audit D11/D15):
 * content goes to a sibling temp file first and is then renamed
 * over the target, so a process kill mid-write can never leave a
 * truncated half-file behind for the next launch to "decode" into
 * an empty store. [preserveCorrupt] keeps an undecodable file on
 * disk under a `.corrupt` name instead of silently dropping it —
 * the data may be recoverable by hand, and its presence is the
 * only evidence anything was ever lost.
 */
object AtomicFiles {

    /** Writes [text] to [target] atomically (temp file + rename). */
    fun writeTextAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        try {
            tmp.writeText(text)
            if (!tmp.renameTo(target)) {
                // Rename can refuse when the target exists on some
                // filesystems; fall back to a direct write rather
                // than losing the update entirely.
                target.writeText(text)
                tmp.delete()
            }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            throw e
        }
    }

    /** Writes [bytes] to [target] atomically (temp file + rename). */
    fun writeBytesAtomic(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) {
                target.writeBytes(bytes)
                tmp.delete()
            }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            throw e
        }
    }

    /**
     * Renames an undecodable [file] to `<name>.corrupt` so the next
     * read starts clean without pretending nothing happened.
     * Returns true when a file was actually preserved.
     */
    fun preserveCorrupt(file: File): Boolean {
        if (!file.exists()) return false
        val preserved = File(file.parentFile, file.name + ".corrupt")
        return runCatching {
            if (preserved.exists()) preserved.delete()
            file.renameTo(preserved)
        }.getOrDefault(false)
    }
}
