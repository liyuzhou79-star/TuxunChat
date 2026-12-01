package com.tuxunchat.android.data

/**
 * Per-friend Moments permissions (design card §29.4), decided
 * purely from the one friendships row both parties share.
 *
 * Each direction is stored per setter role on the row
 * (schema-v10): "block" = I do not let them see my moments,
 * "hide" = I do not want to see their moments. This version
 * enforces the flags at the client assembly layer (the feed and
 * the reminder inbox); the moments RLS policy is deliberately
 * untouched, and the same flags are the data foundation for a
 * future server-side policy upgrade.
 */
object FriendPermissions {

    /** My two settings toward the other party of [friendship]. */
    data class Access(
        val blockPeerView: Boolean,
        val hidePeerMoments: Boolean
    )

    fun myAccess(friendship: Friendship, myId: String): Access =
        if (friendship.requesterId == myId) {
            Access(
                blockPeerView = friendship.momentsBlockByRequester,
                hidePeerMoments = friendship.momentsHideByRequester
            )
        } else {
            Access(
                blockPeerView = friendship.momentsBlockByAddressee,
                hidePeerMoments = friendship.momentsHideByAddressee
            )
        }

    /** True when [authorId] set "don't let them see mine" against [viewerId]. */
    fun authorBlocksViewer(
        friendship: Friendship,
        authorId: String,
        viewerId: String
    ): Boolean {
        if (friendship.otherId(authorId) != viewerId) return false
        return if (friendship.requesterId == authorId) {
            friendship.momentsBlockByRequester
        } else {
            friendship.momentsBlockByAddressee
        }
    }

    /** True when [viewerId] set "don't see theirs" against [authorId]. */
    fun viewerHidesAuthor(
        friendship: Friendship,
        viewerId: String,
        authorId: String
    ): Boolean {
        if (friendship.otherId(viewerId) != authorId) return false
        return if (friendship.requesterId == viewerId) {
            friendship.momentsHideByRequester
        } else {
            friendship.momentsHideByAddressee
        }
    }

    /**
     * The gate: own moments always pass; otherwise the pair must
     * be accepted friends AND neither directional flag may be set.
     * A null or non-accepted row fails closed, exactly like the
     * pre-permissions visibility rule.
     */
    fun canView(viewerId: String, authorId: String, friendship: Friendship?): Boolean {
        if (viewerId == authorId) return true
        if (friendship == null) return false
        if (friendship.status != Friendship.STATUS_ACCEPTED) return false
        if (friendship.otherId(viewerId) != authorId) return false
        return !authorBlocksViewer(friendship, authorId, viewerId) &&
            !viewerHidesAuthor(friendship, viewerId, authorId)
    }

    /** The "仅聊天" radio state, derived: both switches on (§29.4). */
    fun isChatOnly(access: Access): Boolean =
        access.blockPeerView && access.hidePeerMoments
}
