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
        override val senderName: String
    ) : ForwardSource {
        override val sourceKind: String get() = FavoriteEntry.SOURCE_PEER
        override val sourceId: String get() = peerId
        override val sourceName: String get() = peerName
    }

    data class Group(
        val message: LocalGroupMessage,
        val groupId: String,
        val groupName: String,
        override val senderName: String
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
}

/**
 * In-memory hand-off from the moments interaction list back to the
 * feed (design card §12.5): the moment id the feed should scroll to
 * and highlight. A StateFlow so the feed still sees it when it is
 * recomposed after being covered by the interaction page.
 */
object MomentJumpBus {
    val pending = MutableStateFlow<String?>(null)
}
