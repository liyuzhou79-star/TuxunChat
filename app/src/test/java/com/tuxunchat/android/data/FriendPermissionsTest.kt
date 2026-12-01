package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Per-friend Moments permissions (§29.4): the flags are read by
 * the setter's role on the shared row, both directions gate the
 * feed, and "chat only" is exactly "both switches on".
 */
class FriendPermissionsTest {

    private val req = "user-requester"
    private val addr = "user-addressee"

    private fun row(
        blockByReq: Boolean = false,
        blockByAddr: Boolean = false,
        hideByReq: Boolean = false,
        hideByAddr: Boolean = false,
        status: String = Friendship.STATUS_ACCEPTED
    ) = Friendship(
        requesterId = req,
        addresseeId = addr,
        status = status,
        momentsBlockByRequester = blockByReq,
        momentsBlockByAddressee = blockByAddr,
        momentsHideByRequester = hideByReq,
        momentsHideByAddressee = hideByAddr
    )

    @Test
    fun myAccess_readsMyRoleColumns() {
        val friendship = row(blockByReq = true, hideByAddr = true)
        assertEquals(
            FriendPermissions.Access(blockPeerView = true, hidePeerMoments = false),
            FriendPermissions.myAccess(friendship, req)
        )
        assertEquals(
            FriendPermissions.Access(blockPeerView = false, hidePeerMoments = true),
            FriendPermissions.myAccess(friendship, addr)
        )
    }

    @Test
    fun canView_openByDefaultForFriends() {
        assertTrue(FriendPermissions.canView(req, addr, row()))
        assertTrue(FriendPermissions.canView(addr, req, row()))
    }

    @Test
    fun canView_authorBlockStopsTheViewer() {
        // Requester blocked the addressee: addressee cannot see
        // requester's moments, but the reverse direction is open.
        val friendship = row(blockByReq = true)
        assertFalse(FriendPermissions.canView(addr, req, friendship))
        assertTrue(FriendPermissions.canView(req, addr, friendship))
        // And symmetrically for the addressee's block.
        val other = row(blockByAddr = true)
        assertFalse(FriendPermissions.canView(req, addr, other))
        assertTrue(FriendPermissions.canView(addr, req, other))
    }

    @Test
    fun canView_viewerHideFiltersTheirOwnFeed() {
        val friendship = row(hideByReq = true)
        assertFalse(FriendPermissions.canView(req, addr, friendship))
        assertTrue(FriendPermissions.canView(addr, req, friendship))
    }

    @Test
    fun canView_failsClosedWithoutAcceptedFriendship() {
        assertFalse(FriendPermissions.canView(req, addr, null))
        assertFalse(
            FriendPermissions.canView(req, addr, row(status = Friendship.STATUS_PENDING))
        )
        // A row between other people never applies.
        val strangers = Friendship(requesterId = "x", addresseeId = "y")
        assertFalse(FriendPermissions.canView(req, addr, strangers))
    }

    @Test
    fun canView_ownMomentsAlwaysPass() {
        assertTrue(FriendPermissions.canView(req, req, null))
        assertTrue(FriendPermissions.canView(req, req, row(blockByAddr = true)))
    }

    @Test
    fun chatOnly_isExactlyBothSwitchesOn() {
        assertTrue(
            FriendPermissions.isChatOnly(
                FriendPermissions.Access(blockPeerView = true, hidePeerMoments = true)
            )
        )
        assertFalse(
            FriendPermissions.isChatOnly(
                FriendPermissions.Access(blockPeerView = true, hidePeerMoments = false)
            )
        )
        assertFalse(
            FriendPermissions.isChatOnly(
                FriendPermissions.Access(blockPeerView = false, hidePeerMoments = false)
            )
        )
    }

    @Test
    fun feedGate_buildFeedHonoursBothDirections() {
        val moment = Moment(
            id = "m1",
            authorId = addr,
            body = "hello",
            createdAt = "2026-12-02T00:00:00+00:00"
        )
        // Open: the addressee's moment reaches the requester.
        val open = MomentsLogic.buildFeed(req, listOf(row()), listOf(moment), emptyList(), emptyList())
        assertEquals(1, open.size)
        // Author blocked the viewer: gone.
        val blocked = MomentsLogic.buildFeed(
            req, listOf(row(blockByAddr = true)), listOf(moment), emptyList(), emptyList()
        )
        assertTrue(blocked.isEmpty())
        // Viewer hid the author: gone from the viewer's feed…
        val hidden = MomentsLogic.buildFeed(
            req, listOf(row(hideByReq = true)), listOf(moment), emptyList(), emptyList()
        )
        assertTrue(hidden.isEmpty())
        // …but the author's own feed still shows it.
        val own = MomentsLogic.buildFeed(
            addr, listOf(row(hideByReq = true)), listOf(moment), emptyList(), emptyList()
        )
        assertEquals(1, own.size)
    }
}
