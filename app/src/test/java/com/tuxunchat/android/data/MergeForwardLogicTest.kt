package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Merged-forward classifier (§112.1): which rows may enter a
 * merged record, and which are blocked — and why. The order is
 * part of the contract: temp-room first, then burn, then
 * undecryptable text, then the credential cards, then spoiler,
 * then every other special kind.
 */
class MergeForwardLogicTest {

    private fun plainText() = TextEnvelope.Decoded(body = "你好")

    private fun classify(
        isText: Boolean = false,
        isImage: Boolean = false,
        isVoice: Boolean = false,
        isVideo: Boolean = false,
        isSticker: Boolean = false,
        decoded: TextEnvelope.Decoded? = null,
        burnSeconds: Int? = null,
        tempId: String? = null
    ) = MergeForwardLogic.classify(
        isText = isText,
        isImage = isImage,
        isVoice = isVoice,
        isVideo = isVideo,
        isSticker = isSticker,
        decoded = decoded,
        burnSeconds = burnSeconds,
        tempId = tempId
    )

    @Test
    fun plainText_isMergeable() {
        assertNull(classify(isText = true, decoded = plainText()))
    }

    @Test
    fun imageVoiceVideo_areMergeable() {
        assertNull(classify(isImage = true))
        assertNull(classify(isVoice = true))
        assertNull(classify(isVideo = true))
    }

    @Test
    fun transfer_isBlocked() {
        val decoded = TextEnvelope.Decoded(
            body = "",
            kind = TextEnvelope.KIND_TRANSFER,
            transferId = "t-1"
        )
        assertEquals(
            MergeForwardLogic.BlockReason.TRANSFER,
            classify(isText = true, decoded = decoded)
        )
    }

    @Test
    fun packet_isBlocked() {
        val decoded = TextEnvelope.Decoded(
            body = "",
            kind = TextEnvelope.KIND_PACKET,
            packetId = "p-1"
        )
        assertEquals(
            MergeForwardLogic.BlockReason.PACKET,
            classify(isText = true, decoded = decoded)
        )
    }

    @Test
    fun burn_isBlocked() {
        assertEquals(
            MergeForwardLogic.BlockReason.BURN,
            classify(isText = true, decoded = plainText(), burnSeconds = 60)
        )
        // A row whose burn timer is off (0) is an ordinary row.
        assertNull(classify(isText = true, decoded = plainText(), burnSeconds = 0))
    }

    @Test
    fun tempRoom_isBlocked() {
        assertEquals(
            MergeForwardLogic.BlockReason.TEMP_ROOM,
            classify(isText = true, decoded = plainText(), tempId = "room-1")
        )
    }

    @Test
    fun spoiler_isBlocked() {
        val decoded = plainText().copy(spoilerRanges = listOf(0..3))
        assertEquals(
            MergeForwardLogic.BlockReason.SPOILER,
            classify(isText = true, decoded = decoded)
        )
    }

    @Test
    fun pollChainCard_areOtherKind() {
        val poll = TextEnvelope.Decoded(
            body = "吃啥？",
            kind = TextEnvelope.KIND_POLL,
            pollId = "p-1"
        )
        assertEquals(
            MergeForwardLogic.BlockReason.OTHER_KIND,
            classify(isText = true, decoded = poll)
        )
        val chain = TextEnvelope.Decoded(
            body = "聚餐报名",
            kind = TextEnvelope.KIND_CHAIN,
            chainId = "c-1"
        )
        assertEquals(
            MergeForwardLogic.BlockReason.OTHER_KIND,
            classify(isText = true, decoded = chain)
        )
    }

    @Test
    fun mergedRecordItself_isOtherKind() {
        val record = TextEnvelope.Decoded(
            body = TextEnvelope.MERGE_SUMMARY,
            kind = TextEnvelope.KIND_MERGE_FORWARD,
            mergeItems = listOf(
                MergeItem(
                    type = MergeForwardLogic.ITEM_TEXT,
                    senderName = "小明",
                    sentMs = 1000L,
                    body = "你好"
                )
            )
        )
        assertEquals(
            MergeForwardLogic.BlockReason.OTHER_KIND,
            classify(isText = true, decoded = record)
        )
    }

    @Test
    fun sticker_isOtherKind() {
        assertEquals(
            MergeForwardLogic.BlockReason.OTHER_KIND,
            classify(isImage = true, isSticker = true)
        )
    }

    @Test
    fun undecryptableText_isBlocked() {
        assertEquals(
            MergeForwardLogic.BlockReason.UNDECRYPTABLE,
            classify(isText = true, decoded = null)
        )
    }

    @Test
    fun tempRoom_winsOverBurn() {
        // The order is the contract: a temp-room row that also
        // burns reports TEMP_ROOM, not BURN.
        assertEquals(
            MergeForwardLogic.BlockReason.TEMP_ROOM,
            classify(
                isText = true,
                decoded = plainText(),
                burnSeconds = 60,
                tempId = "room-1"
            )
        )
    }

    @Test
    fun itemKind_fourValues() {
        assertEquals(
            MergeForwardLogic.ITEM_TEXT,
            MergeForwardLogic.itemKind(isImage = false, isVoice = false, isVideo = false)
        )
        assertEquals(
            MergeForwardLogic.ITEM_IMAGE,
            MergeForwardLogic.itemKind(isImage = true, isVoice = false, isVideo = false)
        )
        assertEquals(
            MergeForwardLogic.ITEM_VOICE,
            MergeForwardLogic.itemKind(isImage = false, isVoice = true, isVideo = false)
        )
        assertEquals(
            MergeForwardLogic.ITEM_VIDEO,
            MergeForwardLogic.itemKind(isImage = false, isVoice = false, isVideo = true)
        )
        // Video wins over voice over image when several flags are set.
        assertEquals(
            MergeForwardLogic.ITEM_VIDEO,
            MergeForwardLogic.itemKind(isImage = true, isVoice = true, isVideo = true)
        )
    }
}
