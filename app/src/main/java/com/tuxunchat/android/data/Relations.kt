package com.tuxunchat.android.data

/** Where I stand with another user, derived from the friendships rows. */
enum class RelationState {
    /** The profile is my own. */
    SELF,

    /** An accepted friendship exists (either direction). */
    FRIEND,

    /** I sent a request and it is still pending. */
    OUTGOING_PENDING,

    /** They sent me a request and it is still pending. */
    INCOMING_PENDING,

    /** No relation row at all. */
    NONE
}

/**
 * Pure relation logic over the friendships table. The RLS rules only
 * ever hand a user the rows they take part in, so everything here can
 * be computed locally from one query. Unit-tested.
 */
object Relations {

    fun stateBetween(myId: String, otherId: String, friendships: List<Friendship>): RelationState {
        if (myId == otherId) return RelationState.SELF
        var outgoing = false
        var incoming = false
        for (f in friendships) {
            val mine = f.requesterId == myId && f.addresseeId == otherId
            val theirs = f.requesterId == otherId && f.addresseeId == myId
            if (!mine && !theirs) continue
            when (f.status) {
                Friendship.STATUS_ACCEPTED -> return RelationState.FRIEND
                Friendship.STATUS_PENDING -> if (mine) outgoing = true else incoming = true
            }
        }
        return when {
            outgoing -> RelationState.OUTGOING_PENDING
            incoming -> RelationState.INCOMING_PENDING
            else -> RelationState.NONE
        }
    }

    /** Ids of everyone I have an accepted friendship with. */
    fun friendIds(myId: String, friendships: List<Friendship>): List<String> =
        friendships
            .filter { it.status == Friendship.STATUS_ACCEPTED }
            .map { it.otherId(myId) }
            .distinct()

    /** Pending requests sent to me (I am the addressee), oldest first. */
    fun incomingRequests(myId: String, friendships: List<Friendship>): List<Friendship> =
        friendships.filter {
            it.status == Friendship.STATUS_PENDING && it.addresseeId == myId
        }

    /** Pending requests I sent (I am the requester), oldest first. */
    fun outgoingRequests(myId: String, friendships: List<Friendship>): List<Friendship> =
        friendships.filter {
            it.status == Friendship.STATUS_PENDING && it.requesterId == myId
        }

    /** How many requests are waiting for my answer (tab badge). */
    fun pendingIncomingCount(myId: String, friendships: List<Friendship>): Int =
        incomingRequests(myId, friendships).size

    /**
     * Only an accepted friendship may exchange messages (design card
     * §13.3): after a friend is deleted the send path is blocked with
     * an explanation, and the conversation row is annotated. Pure so
     * the whole matrix is unit-tested.
     */
    fun canMessage(state: RelationState): Boolean = state == RelationState.FRIEND

    /** Conversation-row peer state for the "已不是好友" annotation (§13.3). */
    enum class PeerConvState { FRIEND, NOT_FRIEND, UNKNOWN }

    /**
     * [friendIds] null means the friendship list has not loaded yet —
     * the row must not claim "not a friend" in that case.
     */
    fun peerConvState(peerId: String, friendIds: Set<String>?): PeerConvState = when {
        friendIds == null -> PeerConvState.UNKNOWN
        peerId in friendIds -> PeerConvState.FRIEND
        else -> PeerConvState.NOT_FRIEND
    }
}
