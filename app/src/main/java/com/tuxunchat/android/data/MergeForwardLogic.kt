package com.tuxunchat.android.data

/**
 * Merged forwarding, pure side (design card §112.1): which messages
 * may enter a merged record, and the record's own data shapes. The
 * send side lives in [Forwarder.forwardMerged]; the render side in
 * `MergedRecordScreen`. Nothing here touches the network or disk.
 */
object MergeForwardLogic {

    /** Item type values for [MergeItem.type]. */
    const val ITEM_TEXT = "text"
    const val ITEM_IMAGE = "image"
    const val ITEM_VOICE = "voice"
    const val ITEM_VIDEO = "video"

    /** Why a message may not enter a merged record. */
    enum class BlockReason {
        /** A transfer card is the claim credential (§85.3). */
        TRANSFER,
        /** A packet / gift card is the claim credential (§86.1). */
        PACKET,
        /** A burn-after-reading row must not outlive its conversation (§59.16). */
        BURN,
        /** A temp-room row never leaves its room (§59.17). */
        TEMP_ROOM,
        /** A spoiler's covered text must not be spread uncovered (§67 F3). */
        SPOILER,
        /** Any other special kind (card, location, pat, poll, chain, share, call log, system line, a merged record itself) — and custom stickers. */
        OTHER_KIND,
        /** A text row this device cannot decrypt. */
        UNDECRYPTABLE
    }

    /**
     * Classifies one message for merged forwarding; null means it
     * may enter the record. The order is part of the contract (see
     * §112.1): temp-room first, then burn, then undecryptable text,
     * then the credential cards, then spoiler, then every other
     * special kind. Media rows carry no envelope, so they never hit
     * the text-only branches — whether their bytes open is decided
     * at send time, not here.
     */
    fun classify(
        isText: Boolean,
        isImage: Boolean,
        isVoice: Boolean,
        isVideo: Boolean,
        isSticker: Boolean,
        decoded: TextEnvelope.Decoded?,
        burnSeconds: Int?,
        tempId: String?
    ): BlockReason? = when {
        tempId != null -> BlockReason.TEMP_ROOM
        burnSeconds != null && burnSeconds > 0 -> BlockReason.BURN
        isText && decoded == null -> BlockReason.UNDECRYPTABLE
        decoded?.isTransfer == true -> BlockReason.TRANSFER
        decoded?.isPacket == true -> BlockReason.PACKET
        decoded?.hasSpoiler == true -> BlockReason.SPOILER
        decoded != null && decoded.kind != null -> BlockReason.OTHER_KIND
        isSticker -> BlockReason.OTHER_KIND
        // Plain text and image / voice / video rows are mergeable.
        // isImage / isVoice / isVideo / isText are only used to pick
        // the item kind (see itemKind); a row that is none of them
        // cannot occur in a timeline.
        isText || isImage || isVoice || isVideo -> null
        else -> BlockReason.OTHER_KIND
    }

    /** The [MergeItem.type] value for a mergeable media row (text is the fallback). */
    fun itemKind(isImage: Boolean, isVoice: Boolean, isVideo: Boolean): String =
        when {
            isVideo -> ITEM_VIDEO
            isVoice -> ITEM_VOICE
            isImage -> ITEM_IMAGE
            else -> ITEM_TEXT
        }
}

/** A merged-forward record, as the detail screen renders it (§112.1). */
data class MergedRecord(
    val messageId: String,
    val sourceName: String?,
    val items: List<MergeItem>
)

/**
 * How the record detail screen loads one media item's bytes. The
 * pointer is already sealed for the conversation the record lives
 * in; the implementation is built by the screen that opens the
 * record (it holds the peer key / group id).
 */
interface MergedMediaLoader {
    suspend fun imageBytes(pointer: String): ByteArray?
    suspend fun voiceBytes(pointer: String): ByteArray?
    suspend fun videoBytes(pointer: String): ByteArray?
    suspend fun videoThumbBytes(pointer: String): ByteArray?
}
