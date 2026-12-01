package com.tuxunchat.android.data

import kotlinx.serialization.Serializable

/**
 * The plaintext payload inside a chat-history export file (design
 * card §14.2), before it is sealed with the user's password by
 * [com.tuxunchat.android.crypto.ChatExportCrypto].
 *
 * Everything here is what already lives on this device: one-to-one
 * and group message rows are still CIPHERTEXT (the identity key is
 * not part of the export), favorites carry their plaintext copies
 * plus attachment bytes (Base64), drafts and remarks ride along.
 */
@Serializable
data class ChatExportPayload(
    val version: Int = CURRENT_VERSION,
    val exportedAtMs: Long = 0L,
    /**
     * The account id that made this export (audit C8). Rows are
     * ciphertext under that account's identity — importing them
     * under a different account only plants undecryptable rows.
     * Blank on exports written before 1.9.2; those are still
     * accepted (there was nothing to check against).
     */
    val owner: String = "",
    val chatMessages: List<LocalMessage> = emptyList(),
    val chatConvStates: Map<String, ConvState> = emptyMap(),
    val chatDeletedIds: Set<String> = emptySet(),
    val chatPlayedVoiceIds: Set<String> = emptySet(),
    val groupMessages: List<LocalGroupMessage> = emptyList(),
    val groupLastReadMs: Map<String, Long> = emptyMap(),
    val groupConvStates: Map<String, ConvState> = emptyMap(),
    val groupDeletedIds: Set<String> = emptySet(),
    val groupPlayedVoiceIds: Set<String> = emptySet(),
    val favorites: List<FavoriteEntry> = emptyList(),
    /** Favorite attachment file name → Base64 of its plaintext bytes. */
    val favoriteFiles: Map<String, String> = emptyMap(),
    val drafts: Map<String, String> = emptyMap(),
    val remarks: Map<String, String> = emptyMap()
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

/** How much an import actually brought in (shown to the user afterwards). */
data class ImportStats(
    val chatAdded: Int = 0,
    val groupAdded: Int = 0,
    val favoritesAdded: Int = 0,
    val draftsAdded: Int = 0,
    val remarksAdded: Int = 0
)

/**
 * Pure merge rules for importing an export payload (design card
 * §14.2): the device always wins — imported rows only fill gaps.
 * Everything here is unit-tested; the stores do the file work.
 */
object ChatExportLogic {

    const val MIN_PASSWORD_LENGTH = 6

    /**
     * Whether an export may be imported under the current account
     * (audit C8): a blank owner (pre-1.9.2 file, or no account
     * bound) is accepted; a named owner must match exactly.
     */
    fun ownerAccepted(exportOwner: String, currentUid: String?): Boolean {
        if (exportOwner.isBlank()) return true
        if (currentUid.isNullOrBlank()) return true
        return exportOwner == currentUid
    }

    /** Error message for the export password form, or null when it passes. */
    fun validateExportPassword(password: String, confirm: String): String? = when {
        password.length < MIN_PASSWORD_LENGTH ->
            com.tuxunchat.android.util.Str.get(
                com.tuxunchat.android.R.string.export_password_short, MIN_PASSWORD_LENGTH
            ).ifEmpty { "口令至少要 $MIN_PASSWORD_LENGTH 个字符" }
        password != confirm -> com.tuxunchat.android.util.Str.get(
            com.tuxunchat.android.R.string.export_password_mismatch
        ).ifEmpty { "两次输入的口令不一样" }
        else -> null
    }

    data class MergeResult<T>(val merged: List<T>, val added: Int)

    /**
     * Union by message id. Imported rows whose id already exists
     * locally — or that this device deleted locally — are skipped.
     */
    fun mergeChatMessages(
        existing: List<LocalMessage>,
        imported: List<LocalMessage>,
        localDeletedIds: Set<String>
    ): MergeResult<LocalMessage> {
        val seen = existing.mapTo(HashSet()) { it.id }
        val fresh = imported.filter { it.id !in seen && it.id !in localDeletedIds }
        return MergeResult(existing + fresh, fresh.size)
    }

    /** Same union-by-id rule as the one-to-one store. */
    fun mergeGroupMessages(
        existing: List<LocalGroupMessage>,
        imported: List<LocalGroupMessage>,
        localDeletedIds: Set<String>
    ): MergeResult<LocalGroupMessage> {
        val seen = existing.mapTo(HashSet()) { it.id }
        val fresh = imported.filter { it.id !in seen && it.id !in localDeletedIds }
        return MergeResult(existing + fresh, fresh.size)
    }

    /**
     * Favorites dedupe on the same key as [FavoritesLogic]: the same
     * original message from the same conversation is never doubled,
     * and an entry id already present is kept as-is.
     */
    fun mergeFavorites(
        existing: List<FavoriteEntry>,
        imported: List<FavoriteEntry>
    ): MergeResult<FavoriteEntry> {
        val existingIds = existing.mapTo(HashSet()) { it.id }
        val fresh = imported.filter { candidate ->
            candidate.id !in existingIds &&
                !FavoritesLogic.isFavorited(
                    existing, candidate.sourceKind, candidate.sourceId,
                    candidate.originalMessageId
                )
        }
        return MergeResult(FavoritesLogic.sorted(existing + fresh), fresh.size)
    }

    /** Map merge where the local value wins on key conflicts. */
    fun <V> mergeExistingWins(
        existing: Map<String, V>,
        imported: Map<String, V>
    ): Pair<Map<String, V>, Int> {
        val fresh = imported.filterKeys { it !in existing }
        return (existing + fresh) to fresh.size
    }

    /** Read watermarks only ever move forward: per key, keep the max. */
    fun mergeWatermarks(
        existing: Map<String, Long>,
        imported: Map<String, Long>
    ): Pair<Map<String, Long>, Int> {
        var advanced = 0
        val merged = existing.toMutableMap()
        for ((key, value) in imported) {
            val current = merged[key]
            if (current == null || value > current) {
                merged[key] = value
                advanced++
            }
        }
        return merged to advanced
    }

    /** Id sets merge as a plain union; returns how many were new. */
    fun mergeIdSet(existing: Set<String>, imported: Set<String>): Pair<Set<String>, Int> {
        val fresh = imported - existing
        return (existing + imported) to fresh.size
    }
}
