package com.tuxunchat.android.util

import android.content.Context

/**
 * Bookkeeping for the one-time, plain-language notice shown after
 * a local store recovered from a damaged file (design card §51 F2).
 *
 * Every store that finds its file undecodable preserves the bad
 * file as evidence (audit D15) and starts empty — correct, but
 * until now silent: a recovered chat store also resets the
 * locally-deleted id set and the per-conversation prefs, so
 * messages the user deleted on this device come back on the next
 * sync and pins/mutes reset, with no explanation anywhere. The
 * stores now [record] a label here; MainActivity shows the pending
 * labels once, in one dialog, when the main screen is reached,
 * and [clear]s them at display time so the same recovery is never
 * announced twice.
 *
 * The pending set is persisted in its own tiny SharedPreferences
 * file (framework-managed, separate from every store it reports
 * on), so a recovery that happens during a cold start is still
 * announced even if the process dies before the main screen. The
 * in-memory set exists for the one caller that has no Context at
 * hand — the DataStore corruption handler (§51 F4) — and is merged
 * into every [pending] read and flushed to disk on account bind.
 */
object StoreRecovery {

    const val CHAT = "chat"
    const val GROUP = "group"
    const val FAVORITES = "favorites"
    const val DRAFTS = "drafts"
    const val REMARKS = "remarks"
    const val STICKERS = "stickers"
    const val TAGS = "tags"
    const val DESTROY = "destroy"
    const val ACCOUNTS = "accounts"
    const val SETTINGS = "settings"
    const val VIDEO_SUBS = "video_subs"
    const val REMINDERS = "reminders"
    /** §96.2: an unfinished moments post. */
    const val MOMENTS_DRAFT = "moments_draft"
    /** §110.1: pinned messages. */
    const val PINS = "pins"
    /** §116.1: recalled-text snapshots for re-editing. */
    const val RECALLED = "recalled"
    /** §118.1: unclaimed-transfer notes for the conversation list. */
    const val PENDING_TRANSFERS = "pending_transfers"
    /** §118.1: temporary-room pins and destructions. */
    const val TEMP_ROOM_PREFS = "temp_room_prefs"
    /** §120: cached friend profiles (names, avatar paths). */
    const val PROFILES = "profiles"

    /** Display order for the notice (roughly: most important first). */
    val ALL_LABELS = listOf(
        CHAT, GROUP, FAVORITES, DRAFTS, REMARKS, STICKERS, TAGS,
        DESTROY, ACCOUNTS, SETTINGS, VIDEO_SUBS, REMINDERS, MOMENTS_DRAFT, PINS,
        RECALLED, PENDING_TRANSFERS, TEMP_ROOM_PREFS, PROFILES
    )

    private const val FILE = "store_recovery"
    private const val KEY_PENDING = "pending_labels"

    private val inMemory = mutableSetOf<String>()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Records one recovered area, persisted so the notice survives process death. */
    fun record(context: Context, label: String) {
        synchronized(inMemory) { inMemory += label }
        val store = prefs(context)
        val current = store.getStringSet(KEY_PENDING, emptySet()) ?: emptySet()
        if (label !in current) {
            store.edit().putStringSet(KEY_PENDING, current + label).apply()
        }
    }

    /** Records one recovered area in memory only (no Context available). */
    fun recordInMemory(label: String) {
        synchronized(inMemory) { inMemory += label }
    }

    /** Moves any in-memory records into the persisted set. */
    fun flush(context: Context) {
        val snapshot = synchronized(inMemory) { inMemory.toList() }
        for (label in snapshot) record(context, label)
    }

    /** Every recovered area not yet announced, persisted and in-memory merged. */
    fun pending(context: Context): Set<String> {
        val persisted = prefs(context).getStringSet(KEY_PENDING, emptySet()) ?: emptySet()
        val memory = synchronized(inMemory) { inMemory.toSet() }
        return persisted + memory
    }

    /** Drops every pending record (called when the notice is displayed). */
    fun clear(context: Context) {
        synchronized(inMemory) { inMemory.clear() }
        prefs(context).edit().remove(KEY_PENDING).apply()
    }
}
