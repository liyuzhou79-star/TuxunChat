package com.tuxunchat.android.data

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * In-memory hand-off for the forward picker (design card §12.3): the
 * chat pages stash the message to forward here, the picker page
 * reads it. Holds the local message object itself — nothing is
 * persisted, a process death simply empties it and the picker shows
 * its empty state.
 */
sealed interface ForwardSource {
    /** Where the message lives: conversation kind + id + display names. */
    val sourceKind: String
    val sourceId: String
    val sourceName: String
    val senderName: String

    data class Peer(
        val message: LocalMessage,
        val peerId: String,
        val peerName: String,
        override val senderName: String,
        /**
         * §113.1: the message's edited body when the source screen
         * knows one (null = not edited). Text forwards carry the
         * edited text, not the stale original.
         */
        val editedBody: String? = null
    ) : ForwardSource {
        override val sourceKind: String get() = FavoriteEntry.SOURCE_PEER
        override val sourceId: String get() = peerId
        override val sourceName: String get() = peerName
    }

    data class Group(
        val message: LocalGroupMessage,
        val groupId: String,
        val groupName: String,
        override val senderName: String,
        /** §113.1: same as [Peer.editedBody] — the edited text when known. */
        val editedBody: String? = null
    ) : ForwardSource {
        override val sourceKind: String get() = FavoriteEntry.SOURCE_GROUP
        override val sourceId: String get() = groupId
        override val sourceName: String get() = groupName
    }
}

object ForwardBus {
    var source: ForwardSource? = null

    /**
     * Multi-select forwarding (§13.5): several sources forwarded in
     * order to every picked target. The picker prefers this list and
     * falls back to the single [source] for the long-press path.
     */
    var sources: List<ForwardSource> = emptyList()

    /**
     * Merged forwarding (§112.1): one draft (the selected messages
     * in send order, with sender-name snapshots) sent as a single
     * record to every picked target. Mutually exclusive with
     * [sources] — whichever path opened the picker wins.
     */
    var mergedDraft: MergedDraft? = null

    /**
     * §85.3: how many transfer cards the multi-select forward
     * filtered out on the way here (they are claim credentials and
     * never leave the conversation). The picker reads this once
     * and says it out loud; 0 means nothing was skipped.
     */
    var skippedTransferCount: Int = 0

    /**
     * §86.1: the same, for packet cards filtered out of a
     * multi-select forward.
     */
    var skippedPacketCount: Int = 0

    /**
     * §112.1: the same, for messages a merged forward (or a
     * plain multi-select forward that met a merged record)
     * filtered out. One shared count, one shared line on the
     * picker — the per-reason split is a draft-time concern and
     * is already summarised by the screen that opened it.
     */
    var skippedMergeCount: Int = 0
}

/** One message inside a merged-forward draft (§112.1). */
data class MergedDraftItem(
    val source: ForwardSource,
    /** The sender's display name, snapshotted when the draft was built. */
    val senderName: String
)

/**
 * A merged-forward draft (§112.1): the selected messages in send
 * order plus the source conversation's display name. The [id] is
 * minted by the sender so the picker can de-duplicate retries per
 * target without re-sending records that already landed.
 */
data class MergedDraft(
    val id: String,
    val items: List<MergedDraftItem>,
    val sourceName: String
)

/**
 * In-memory hand-off from the moments interaction list back to the
 * feed (design card §12.5): the moment id the feed should scroll to
 * and highlight, plus its author id (§104.1: when the moment is not
 * in the loaded feed, the feed falls back to the author's moments
 * page instead of dropping the jump silently). A StateFlow so the
 * feed still sees it when it is recomposed after being covered by
 * the interaction page.
 */
object MomentJumpBus {
    data class Target(val momentId: String, val authorId: String?)

    val pending = MutableStateFlow<Target?>(null)
}

/**
 * In-memory hand-off from the chat-history pages back to a chat
 * page (design card §29.2): which conversation, and which message
 * the chat page should scroll to and highlight when it comes to
 * the front. A StateFlow so the chat page still sees it when it is
 * recomposed after being covered by the history pages.
 */
object ChatJumpBus {

    data class Target(
        val isGroup: Boolean,
        val conversationId: String,
        val messageId: String
    )

    val pending = MutableStateFlow<Target?>(null)

    fun request(isGroup: Boolean, conversationId: String, messageId: String) {
        pending.value = Target(isGroup, conversationId, messageId)
    }

    /** Clears the pending target once a chat page has consumed it. */
    fun consume(target: Target) {
        if (pending.value == target) pending.value = null
    }
}
