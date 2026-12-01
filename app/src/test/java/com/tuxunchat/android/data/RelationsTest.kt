package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RelationsTest {

    private val me = "me-id"

    private fun rel(
        requester: String,
        addressee: String,
        status: String = Friendship.STATUS_PENDING
    ) = Friendship(requesterId = requester, addresseeId = addressee, status = status)

    @Test
    fun `self is self`() {
        assertEquals(
            RelationState.SELF,
            Relations.stateBetween(me, me, emptyList())
        )
    }

    @Test
    fun `no rows means no relation`() {
        assertEquals(
            RelationState.NONE,
            Relations.stateBetween(me, "other", listOf(rel("a", "b")))
        )
    }

    @Test
    fun `accepted in either direction is a friend`() {
        assertEquals(
            RelationState.FRIEND,
            Relations.stateBetween(me, "o1", listOf(rel(me, "o1", Friendship.STATUS_ACCEPTED)))
        )
        assertEquals(
            RelationState.FRIEND,
            Relations.stateBetween(me, "o2", listOf(rel("o2", me, Friendship.STATUS_ACCEPTED)))
        )
    }

    @Test
    fun `pending direction decides who waits`() {
        assertEquals(
            RelationState.OUTGOING_PENDING,
            Relations.stateBetween(me, "o1", listOf(rel(me, "o1")))
        )
        assertEquals(
            RelationState.INCOMING_PENDING,
            Relations.stateBetween(me, "o1", listOf(rel("o1", me)))
        )
    }

    @Test
    fun `accepted beats a leftover pending row`() {
        val rows = listOf(
            rel(me, "o1"),
            rel("o1", me, Friendship.STATUS_ACCEPTED)
        )
        assertEquals(RelationState.FRIEND, Relations.stateBetween(me, "o1", rows))
    }

    @Test
    fun `friend ids collect accepted others once`() {
        val rows = listOf(
            rel(me, "a", Friendship.STATUS_ACCEPTED),
            rel("b", me, Friendship.STATUS_ACCEPTED),
            rel(me, "c"),
            rel("d", me, Friendship.STATUS_BLOCKED),
            rel(me, "a", Friendship.STATUS_ACCEPTED)
        )
        assertEquals(listOf("a", "b"), Relations.friendIds(me, rows).sorted())
    }

    @Test
    fun `incoming and outgoing partition the pending rows`() {
        val rows = listOf(
            rel("x", me),
            rel("y", me),
            rel(me, "z"),
            rel(me, "w", Friendship.STATUS_ACCEPTED),
            rel("p", "q")
        )
        assertEquals(
            listOf("x", "y"),
            Relations.incomingRequests(me, rows).map { it.requesterId }
        )
        assertEquals(
            listOf("z"),
            Relations.outgoingRequests(me, rows).map { it.addresseeId }
        )
        assertEquals(2, Relations.pendingIncomingCount(me, rows))
    }

    @Test
    fun `friendship otherId flips with perspective`() {
        val row = rel(me, "other", Friendship.STATUS_ACCEPTED)
        assertEquals("other", row.otherId(me))
        assertEquals(me, row.otherId("other"))
    }

    @Test
    fun `search ordering puts the exact match first`() {
        fun p(username: String) = Profile(id = "id-$username", username = username)
        val hits = listOf(p("lisi2"), p("li"), p("lisi"), p("liam"))
        val ordered = SearchOrdering.order("lisi", hits)
        assertEquals(
            listOf("lisi", "li", "liam", "lisi2"),
            ordered.map { it.username }
        )
    }

    // ---- send blocking after friend deletion (§13.3) ----

    @Test
    fun `canMessage only for accepted friends`() {
        assertTrue(Relations.canMessage(RelationState.FRIEND))
        assertTrue(!Relations.canMessage(RelationState.NONE))
        assertTrue(!Relations.canMessage(RelationState.SELF))
        assertTrue(!Relations.canMessage(RelationState.OUTGOING_PENDING))
        assertTrue(!Relations.canMessage(RelationState.INCOMING_PENDING))
    }

    @Test
    fun `deleted friend resolves to NONE and cannot be messaged`() {
        // After removeRelation both directions are gone: no rows at all.
        val state = Relations.stateBetween(me, "ex-friend", emptyList())
        assertEquals(RelationState.NONE, state)
        assertTrue(!Relations.canMessage(state))
    }

    @Test
    fun `peerConvState distinguishes friend, deleted and not-yet-loaded`() {
        assertEquals(
            Relations.PeerConvState.FRIEND,
            Relations.peerConvState("a", setOf("a", "b"))
        )
        assertEquals(
            Relations.PeerConvState.NOT_FRIEND,
            Relations.peerConvState("gone", setOf("a", "b"))
        )
        // The list has not loaded yet: never claim "not a friend".
        assertEquals(
            Relations.PeerConvState.UNKNOWN,
            Relations.peerConvState("a", null)
        )
    }
}
