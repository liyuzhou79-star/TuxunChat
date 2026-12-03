package com.tuxunchat.android.data

/**
 * Friend-accept verification (§128.3, v2.3.65) — the pure half of
 * "did accepting that request really land".
 *
 * PostgREST reports success for an UPDATE that matched zero rows,
 * so `acceptRequest` used to come back Ok even when the requester
 * had withdrawn the request a moment earlier: the UI said "已添
 * 加" while no friendship existed. The repository now re-reads
 * the pair after the update and only reports success when an
 * ACCEPTED row between the two accounts is really there.
 *
 * Either direction counts — what matters is that the two accounts
 * are friends now, not who sent the request. A row that is still
 * PENDING (my own outgoing request to the same person, say) does
 * not count.
 */
object FriendAcceptLogic {

    /** True when an ACCEPTED friendship row joins [myId] and [requesterId]. */
    fun verifyAccepted(
        myId: String,
        requesterId: String,
        friendships: List<Friendship>
    ): Boolean = friendships.any {
        it.status == Friendship.STATUS_ACCEPTED &&
            ((it.requesterId == requesterId && it.addresseeId == myId) ||
                (it.requesterId == myId && it.addresseeId == requesterId))
    }
}
