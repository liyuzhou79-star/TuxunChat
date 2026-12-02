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
                val decoded = chat.decryptEnvelope(message, peerKey) ?: return false
                sendText(target, decoded.body, decoded.spoilerRanges)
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
                val decoded = groups.decryptEnvelope(message) ?: return false
                sendText(target, decoded.body, decoded.spoilerRanges)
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
