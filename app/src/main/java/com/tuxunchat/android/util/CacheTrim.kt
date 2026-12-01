package com.tuxunchat.android.util

import java.io.File

/**
 * Media-cache ceiling (design card §31.3.4): when the user picks a
 * limit, the sealed image/media caches are trimmed oldest-first
 * down to it at cold start. The chat store itself is history, not
 * cache, and is never passed in here.
 */
object CacheTrimLogic {

    /**
     * Audit P6: hard safety ceiling for the sealed image cache,
     * applied at cold start even when the user picked no limit.
     */
    const val HARD_CEILING_MB = 1024

    data class Entry(val name: String, val sizeBytes: Long, val modifiedMs: Long)

    /** Names to delete so the total fits [limitBytes]; empty when no limit or already inside. */
    fun planDeletions(entries: List<Entry>, limitBytes: Long): List<String> {
        if (limitBytes <= 0) return emptyList()
        var total = entries.sumOf { it.sizeBytes }
        if (total <= limitBytes) return emptyList()
        val doomed = mutableListOf<String>()
        for (entry in entries.sortedBy { it.modifiedMs }) {
            if (total <= limitBytes) break
            doomed += entry.name
            total -= entry.sizeBytes
        }
        return doomed
    }

    /** Trims [dirs] (flat cache folders) to [limitMb] combined; returns files deleted. */
    fun trimDirs(dirs: List<File>, limitMb: Int): Int {
        if (limitMb <= 0) return 0
        val limitBytes = limitMb.toLong() * 1024 * 1024
        val entries = mutableListOf<Entry>()
        val owners = mutableMapOf<String, File>()
        for (dir in dirs) {
            dir.listFiles()?.filter { it.isFile }?.forEach { file ->
                // Names are unique across both caches (uuid-based);
                // the owner map keeps the deletion aimed regardless.
                entries += Entry(file.name, file.length(), file.lastModified())
                owners[file.name] = file
            }
        }
        var deleted = 0
        for (name in planDeletions(entries, limitBytes)) {
            val file = owners[name] ?: continue
            if (runCatching { file.delete() }.getOrDefault(false)) deleted++
        }
        return deleted
    }
}
