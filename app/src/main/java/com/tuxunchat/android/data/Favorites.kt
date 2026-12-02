package com.tuxunchat.android.data

import kotlinx.serialization.Serializable

/**
 * One favorite (收藏) as kept on this device (design card §12.4).
 *
 * Unlike the chat stores, favorites hold PLAINTEXT by design: the
 * point of a favorite is that it survives the original message being
 * deleted locally and works fully offline. Text favorites keep the
 * decoded body; image/voice favorites keep the decrypted bytes in a
 * file under filesDir/favorites/ ([fileName]). This trade-off is
 * stated in plain words on the favorites page and in the settings
 * encryption explainer. Favorites never leave the device.
 */
@Serializable
data class FavoriteEntry(
    val id: String,
    /** KIND_TEXT / KIND_IMAGE / KIND_VOICE. */
    val kind: String,
    /** Decoded body for text favorites; empty otherwise. */
    val body: String = "",
    /**
     * §67 F3: the body's spoiler ranges, flattened with
     * [TextEnvelope.encodeRangeList]; empty for non-spoiler
     * favorites and for every entry saved before this field
     * existed. The favorites page renders ranged bodies through
     * the spoiler cover, never as plain text.
     */
    val spoiler: String = "",
    /** Attachment file name inside the favorites dir (image/voice). */
    val fileName: String? = null,
    /** Voice duration in seconds; 0 for non-voice. */
    val durationSec: Int = 0,
    /** SOURCE_PEER / SOURCE_GROUP. */
    val sourceKind: String,
    /** Peer id or group id of the conversation it came from. */
    val sourceId: String,
    /** Conversation display name at favorite time (peer name / group name). */
    val sourceName: String,
    /** Shown name of whoever sent the original message. */
    val senderName: String,
    val originalMessageId: String,
    val originalCreatedMs: Long,
    val savedMs: Long
) {
    companion object {
        const val KIND_TEXT = "text"
        const val KIND_IMAGE = "image"
        const val KIND_VOICE = "voice"
        const val SOURCE_PEER = "peer"
        const val SOURCE_GROUP = "group"
    }

    val isVoice: Boolean get() = kind == KIND_VOICE
    val isImage: Boolean get() = kind == KIND_IMAGE
}

/**
 * Pure favorites bookkeeping: dedupe by original message, ordering,
 * removal. The store does the file/JSON work; everything here is
 * unit-tested.
 */
object FavoritesLogic {

    /** True when this exact message (in this conversation) is already favorited. */
    fun isFavorited(
        list: List<FavoriteEntry>,
        sourceKind: String,
        sourceId: String,
        originalMessageId: String
    ): Boolean = list.any {
        it.sourceKind == sourceKind && it.sourceId == sourceId &&
            it.originalMessageId == originalMessageId
    }

    /**
     * Adds [entry] unless the same message is already in the list.
     * Returns the (possibly unchanged) list plus whether it was added.
     */
    fun add(list: List<FavoriteEntry>, entry: FavoriteEntry): Pair<List<FavoriteEntry>, Boolean> {
        if (isFavorited(list, entry.sourceKind, entry.sourceId, entry.originalMessageId)) {
            return list to false
        }
        return sorted(list + entry) to true
    }

    fun remove(list: List<FavoriteEntry>, id: String): List<FavoriteEntry> =
        sorted(list.filterNot { it.id == id })

    /** Newest favorite first; ties break by id so the order is stable. */
    fun sorted(list: List<FavoriteEntry>): List<FavoriteEntry> =
        list.sortedWith(
            compareByDescending<FavoriteEntry> { it.savedMs }.thenBy { it.id }
        )

    /** Source line for the favorites page: where this entry came from. */
    fun sourceLabel(entry: FavoriteEntry): String = when (entry.sourceKind) {
        FavoriteEntry.SOURCE_GROUP -> com.tuxunchat.android.util.Str.get(
            com.tuxunchat.android.R.string.favorites_source_group,
            entry.sourceName, entry.senderName
        ).ifEmpty { "来自群「${entry.sourceName}」 · ${entry.senderName}" }
        else -> com.tuxunchat.android.util.Str.get(
            com.tuxunchat.android.R.string.favorites_source_peer, entry.sourceName
        ).ifEmpty { "来自与 ${entry.sourceName} 的聊天" }
    }
}
