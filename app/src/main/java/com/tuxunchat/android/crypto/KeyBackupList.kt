package com.tuxunchat.android.crypto

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The server-side key-backup value as a LIST of sealed blobs
 * (design card §75.1), stored in the same owner-only
 * profile_secrets.key_backup column the single password backup
 * used to occupy.
 *
 * Wire shape: `TCKL1:` + JSON {"v":1,"entries":[{pub,tag,blob}]}.
 * One entry per key era: [Entry.pub] is that era's public key,
 * [Entry.tag] the [AccountCodeLogic.tag] of the code that opens
 * [Entry.blob] (a [KeyBackup] TCKB1 blob sealed with the code).
 *
 * Backward compatibility: a bare TCKB1 blob (every backup written
 * before v2.3.18, sealed with a user-chosen recovery password)
 * parses as a single legacy entry with null pub/tag — callers
 * match it by trial decryption against the profile's public key
 * and open it from the recovery screen's legacy password entry.
 * No new password-sealed backups are ever written.
 */
object KeyBackupList {

    const val PREFIX = "TCKL1:"
    const val MAX_ENTRIES = 10

    @Serializable
    data class Entry(
        val pub: String? = null,
        val tag: String? = null,
        val blob: String
    )

    @Serializable
    private data class Wire(val v: Int = 1, val entries: List<Entry> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }

    /** Parses any historical shape of the column; empty on garbage. */
    fun parse(raw: String?): List<Entry> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        if (text.startsWith(PREFIX)) {
            return try {
                json.decodeFromString<Wire>(text.removePrefix(PREFIX)).entries
                    .filter { it.blob.isNotBlank() }
            } catch (e: Exception) {
                emptyList()
            }
        }
        // Legacy: one bare sealed blob, no metadata at all.
        return listOf(Entry(pub = null, tag = null, blob = text))
    }

    fun serialize(entries: List<Entry>): String =
        PREFIX + json.encodeToString(Wire(entries = entries.takeLast(MAX_ENTRIES)))

    fun isListForm(raw: String?): Boolean =
        raw?.trim()?.startsWith(PREFIX) == true

    /**
     * Adds or replaces the entry for [entry]'s era (same pub, or
     * same tag), keeping at most [MAX_ENTRIES]; when trimming, the
     * entry for [keepPub] (the current key) is never dropped.
     */
    fun upsert(entries: List<Entry>, entry: Entry, keepPub: String?): List<Entry> {
        val rest = entries.filterNot {
            (entry.pub != null && it.pub == entry.pub) ||
                (entry.tag != null && it.tag == entry.tag)
        }
        var next = rest + entry
        if (next.size > MAX_ENTRIES) {
            val droppable = next.filter { it.pub != keepPub }
            val excess = next.size - MAX_ENTRIES
            next = next - droppable.take(excess).toSet()
        }
        return next
    }

    /** The entry a code opens, by its selection tag. */
    fun findByTag(entries: List<Entry>, tag: String): Entry? =
        entries.firstOrNull { it.tag == tag }

    /** The entry belonging to one key era, by public key. */
    fun findByPub(entries: List<Entry>, pub: String): Entry? =
        entries.firstOrNull { it.pub == pub }
}
