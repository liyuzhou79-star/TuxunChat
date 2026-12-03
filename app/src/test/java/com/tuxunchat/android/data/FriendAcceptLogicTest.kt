package com.tuxunchat.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §128.3: accepting a request only counts when an ACCEPTED row is really there. */
class FriendAcceptLogicTest {

    private val me = "me"
    private val pal = "pal"

    @Test
    fun verifyAccepted_acceptedIncomingRequestCounts() {
        val rows = listOf(
            Friendship(requesterId = pal, addresseeId = me, status = Friendship.STATUS_ACCEPTED)
        )
        assertTrue(FriendAcceptLogic.verifyAccepted(me, pal, rows))
    }

    @Test
    fun verifyAccepted_pendingRequestDoesNotCount() {
        val rows = listOf(
            Friendship(requesterId = pal, addresseeId = me, status = Friendship.STATUS_PENDING)
        )
        assertFalse(FriendAcceptLogic.verifyAccepted(me, pal, rows))
    }

    @Test
    fun verifyAccepted_withdrawnRequestDoesNotCount() {
        // The requester withdrew: no row at all, and a stale
        // outgoing request of mine to someone else is not the pair.
        val rows = listOf(
            Friendship(requesterId = me, addresseeId = "someone-else", status = Friendship.STATUS_PENDING)
        )
        assertFalse(FriendAcceptLogic.verifyAccepted(me, pal, rows))
    }

    @Test
    fun verifyAccepted_reverseDirectionAcceptedCounts() {
        val rows = listOf(
            Friendship(requesterId = me, addresseeId = pal, status = Friendship.STATUS_ACCEPTED)
        )
        assertTrue(FriendAcceptLogic.verifyAccepted(me, pal, rows))
    }
}
