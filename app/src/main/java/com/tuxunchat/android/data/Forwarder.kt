package com.tuxunchat.android.data

import com.tuxunchat.android.crypto.MessageCrypto

/** One destination of a forward: a friend (one-to-one) or a group. */
sealed interface ForwardTarget {
    data class Peer(val peerId: String) : ForwardTarget
    data class Group(val groupId: String) : ForwardTarget
}

/**
 * The forward engine (design card §12.3): decrypts the source message
 * on this device, then re-encrypts it for each target conversation
 * under that conversation's own keys, always with the forwarded flag
 * set — text via the v2 envelope, images/voice via the `img2:` /
 * `aud2:` / `gimg2:` / `gaud2:` pointer prefixes. A quoted text is
 * forwarded as its body only (the quote block stays behind).
 */
class Forwarder(
    private val chat: ChatRepository,
    private val groups: GroupRepository,
    private val crypto: MessageCrypto
) {

    /** True when the message landed at [target]. */
    suspend fun forward(source: ForwardSource, target: ForwardTarget): Boolean =
        when (source) {
            is ForwardSource.Peer -> forwardFromPeer(source, target)
            is ForwardSource.Group -> forwardFromGroup(source, target)
        }

    /**
     * Merged forwarding (design card §112.1): builds one
     * chat-history record from [draft] and sends it to [target].
     * Every item is resolved first — text decrypted, media
     * decrypted and re-sealed for the target — and ANY failure
     * fails the whole send: a record that silently drops an item
     * would be a false record.
     */
    suspend fun forwardMerged(draft: MergedDraft, target: ForwardTarget): Boolean {
        val items = mutableListOf<MergeItem>()
        for (draftItem in draft.items) {
            val item = when (val source = draftItem.source) {
                is ForwardSource.Peer ->
                    mergePeerItem(source, draftItem.senderName, target)
                is ForwardSource.Group ->
                    mergeGroupItem(source, draftItem.senderName, target)
            } ?: return false
            items += item
        }
        if (items.isEmpty()) return false
        val plaintext = TextEnvelope.encodeMergeForward(items, draft.sourceName)
        return when (target) {
            is ForwardTarget.Peer -> chat.sendMergeRecord(target.peerId, plaintext)
            is ForwardTarget.Group -> groups.sendMergeRecord(target.groupId, plaintext)
        }
    }

    private suspend fun mergePeerItem(
        source: ForwardSource.Peer,
        senderName: String,
        target: ForwardTarget
    ): MergeItem? {
        val message = source.message
        val peerKey = chat.peerPublicKey(source.peerId) ?: return null
        return when {
            message.isVideo() -> {
                val bytes = chat.videoPlainBytes(message, peerKey) ?: return null
                val thumb = chat.videoThumbBytes(message, peerKey) ?: return null
                val duration = crypto.parseVideoPayload(message.ciphertext)?.durationSec
                    ?: return null
                val pointer = uploadVideo(target, bytes, thumb, duration) ?: return null
                MergeItem(
                    MergeForwardLogic.ITEM_VIDEO, senderName, message.createdMs,
                    pointer = pointer, durationSec = duration
                )
            }
            message.isVoice() -> {
                val bytes = chat.voicePlainBytes(message, peerKey) ?: return null
                val duration = crypto.parseVoicePayload(message.ciphertext)?.durationSec
                    ?: return null
                val pointer = uploadVoice(target, bytes, duration) ?: return null
                MergeItem(
                    MergeForwardLogic.ITEM_VOICE, senderName, message.createdMs,
                    pointer = pointer, durationSec = duration
                )
            }
            message.isImage() -> {
                val bytes = chat.imagePlainBytes(message, peerKey) ?: return null
                val pointer = uploadImage(target, bytes) ?: return null
                MergeItem(
                    MergeForwardLogic.ITEM_IMAGE, senderName, message.createdMs,
                    pointer = pointer
                )
            }
            else -> {
                // §67 F3: a quoted text rides as its body only — the
                // quote block stays behind, exactly like a plain
                // single forward.
                val decoded = chat.decryptEnvelope(message, peerKey) ?: return null
                MergeItem(
                    MergeForwardLogic.ITEM_TEXT, senderName, message.createdMs,
                    body = source.editedBody ?: decoded.body
                )
            }
        }
    }

    private suspend fun mergeGroupItem(
        source: ForwardSource.Group,
        senderName: String,
        target: ForwardTarget
    ): MergeItem? {
        val message = source.message
        return when {
            message.isVideo() -> {
                val bytes = groups.videoPlainBytes(message) ?: return null
                val thumb = groups.videoThumbBytes(message) ?: return null
                val duration = crypto.parseGroupVideoPayload(message.ciphertext)?.durationSec
                    ?: return null
                val pointer = uploadVideo(target, bytes, thumb, duration) ?: return null
                MergeItem(
                    MergeForwardLogic.ITEM_VIDEO, senderName, message.createdMs,
                    pointer = pointer, durationSec = duration
                )
            }
            message.isVoice() -> {
                val bytes = groups.voicePlainBytes(message) ?: return null
                val duration = crypto.parseGroupVoicePayload(message.ciphertext)?.durationSec
                    ?: return null
                val pointer = uploadVoice(target, bytes, duration) ?: return null
                MergeItem(
                    MergeForwardLogic.ITEM_VOICE, senderName, message.createdMs,
                    pointer = pointer, durationSec = duration
                )
            }
            message.isImage() -> {
                val bytes = groups.imagePlainBytes(message) ?: return null
                val pointer = uploadImage(target, bytes) ?: return null
                MergeItem(
                    MergeForwardLogic.ITEM_IMAGE, senderName, message.createdMs,
                    pointer = pointer
                )
            }
            else -> {
                val decoded = groups.decryptEnvelope(message) ?: return null
                MergeItem(
                    MergeForwardLogic.ITEM_TEXT, senderName, message.createdMs,
                    body = source.editedBody ?: decoded.body
                )
            }
        }
    }

    private suspend fun uploadImage(target: ForwardTarget, bytes: ByteArray): String? =
        when (target) {
            is ForwardTarget.Peer -> chat.uploadImagePointer(target.peerId, bytes)
            is ForwardTarget.Group -> groups.uploadGroupImagePointer(target.groupId, bytes)
        }

    private suspend fun uploadVoice(
        target: ForwardTarget,
        bytes: ByteArray,
        durationSec: Int
    ): String? = when (target) {
        is ForwardTarget.Peer -> chat.uploadVoicePointer(target.peerId, bytes, durationSec)
        is ForwardTarget.Group ->
            groups.uploadGroupVoicePointer(target.groupId, bytes, durationSec)
    }

    private suspend fun uploadVideo(
        target: ForwardTarget,
        bytes: ByteArray,
        thumbBytes: ByteArray,
        durationSec: Int
    ): String? = when (target) {
        is ForwardTarget.Peer ->
            chat.uploadVideoPointer(target.peerId, bytes, thumbBytes, durationSec)
        is ForwardTarget.Group ->
            groups.uploadGroupVideoPointer(target.groupId, bytes, thumbBytes, durationSec)
    }

    private suspend fun forwardFromPeer(
        source: ForwardSource.Peer,
        target: ForwardTarget
    ): Boolean {
        val message = source.message
        val peerKey = chat.peerPublicKey(source.peerId) ?: return false
        return when {
            message.isVideo() -> {
                val bytes = chat.videoPlainBytes(message, peerKey) ?: return false
                val thumb = chat.videoThumbBytes(message, peerKey) ?: return false
                val duration = crypto.parseVideoPayload(message.ciphertext)?.durationSec
                    ?: return false
                sendVideo(target, bytes, thumb, duration)
            }
            message.isVoice() -> {
                val bytes = chat.voicePlainBytes(message, peerKey) ?: return false
                val duration = crypto.parseVoicePayload(message.ciphertext)?.durationSec
                    ?: return false
                sendVoice(target, bytes, duration)
            }
            message.isImage() -> {
                val bytes = chat.imagePlainBytes(message, peerKey) ?: return false
                sendImage(target, bytes)
            }
            else -> {
                // §67 F3: the spoiler ranges ride along — a
                // forwarded spoiler stays covered at the target.
                // §113.1: an edited source forwards its new text
                // (the ranges belong to the original body, and
                // edited rows never carry spoilers anyway).
                val decoded = chat.decryptEnvelope(message, peerKey) ?: return false
                sendText(target, source.editedBody ?: decoded.body, decoded.spoilerRanges)
            }
        }
    }

    private suspend fun forwardFromGroup(
        source: ForwardSource.Group,
        target: ForwardTarget
    ): Boolean {
        val message = source.message
        return when {
            message.isVideo() -> {
                val bytes = groups.videoPlainBytes(message) ?: return false
                val thumb = groups.videoThumbBytes(message) ?: return false
                val duration = crypto.parseGroupVideoPayload(message.ciphertext)?.durationSec
                    ?: return false
                sendVideo(target, bytes, thumb, duration)
            }
            message.isVoice() -> {
                val bytes = groups.voicePlainBytes(message) ?: return false
                val duration = crypto.parseGroupVoicePayload(message.ciphertext)?.durationSec
                    ?: return false
                sendVoice(target, bytes, duration)
            }
            message.isImage() -> {
                val bytes = groups.imagePlainBytes(message) ?: return false
                sendImage(target, bytes)
            }
            else -> {
                // §67 F3: ranges ride along, as on the peer path.
                // §113.1: an edited source forwards its new text.
                val decoded = groups.decryptEnvelope(message) ?: return false
                sendText(target, source.editedBody ?: decoded.body, decoded.spoilerRanges)
            }
        }
    }

    private suspend fun sendText(
        target: ForwardTarget,
        body: String,
        spoilerRanges: List<IntRange> = emptyList()
    ): Boolean =
        when (target) {
            is ForwardTarget.Peer -> chat.sendText(
                target.peerId, body, forwarded = true, spoilerRanges = spoilerRanges
            )
            is ForwardTarget.Group -> groups.sendText(
                target.groupId, body, forwarded = true, spoilerRanges = spoilerRanges
            )
        }

    private suspend fun sendImage(target: ForwardTarget, bytes: ByteArray): Boolean =
        when (target) {
            is ForwardTarget.Peer -> chat.sendImage(target.peerId, bytes, forwarded = true)
            is ForwardTarget.Group -> groups.sendImage(target.groupId, bytes, forwarded = true)
        }

    private suspend fun sendVoice(
        target: ForwardTarget,
        bytes: ByteArray,
        durationSec: Int
    ): Boolean = when (target) {
        is ForwardTarget.Peer ->
            chat.sendVoice(target.peerId, bytes, durationSec, forwarded = true)
        is ForwardTarget.Group ->
            groups.sendVoice(target.groupId, bytes, durationSec, forwarded = true)
    }

    private suspend fun sendVideo(
        target: ForwardTarget,
        bytes: ByteArray,
        thumbBytes: ByteArray,
        durationSec: Int
    ): Boolean = when (target) {
        is ForwardTarget.Peer ->
            chat.sendVideo(target.peerId, bytes, thumbBytes, durationSec, forwarded = true)
        is ForwardTarget.Group ->
            groups.sendVideo(target.groupId, bytes, thumbBytes, durationSec, forwarded = true)
    }
}
