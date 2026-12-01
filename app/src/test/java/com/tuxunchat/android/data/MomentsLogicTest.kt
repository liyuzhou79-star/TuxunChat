package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MomentsLogicTest {

    private val me = "me"
    private val friend = "friend"
    private val stranger = "stranger"
    private val pendingPal = "pending-pal"

    private val friendships = listOf(
        Friendship(requesterId = me, addresseeId = friend, status = Friendship.STATUS_ACCEPTED),
        Friendship(requesterId = pendingPal, addresseeId = me, status = Friendship.STATUS_PENDING),
        Friendship(requesterId = me, addresseeId = stranger, status = Friendship.STATUS_BLOCKED)
    )

    // ---- visibility ----

    @Test
    fun visibility_ownAndAcceptedFriendsOnly() {
        assertTrue(MomentsLogic.canSeeMoment(me, me, friendships))
        assertTrue(MomentsLogic.canSeeMoment(me, friend, friendships))
        assertFalse(MomentsLogic.canSeeMoment(me, pendingPal, friendships))
        assertFalse(MomentsLogic.canSeeMoment(me, stranger, friendships))
        assertFalse(MomentsLogic.canSeeMoment(me, "someone-else", friendships))
    }

    @Test
    fun visibleAuthors_containsMeAndFriends() {
        assertEquals(
            setOf(me, friend),
            MomentsLogic.visibleAuthorIds(me, friendships)
        )
    }

    @Test
    fun visibility_friendshipDirectionDoesNotMatter() {
        val reversed = listOf(
            Friendship(requesterId = friend, addresseeId = me, status = Friendship.STATUS_ACCEPTED)
        )
        assertTrue(MomentsLogic.canSeeMoment(me, friend, reversed))
    }

    // ---- feed assembly ----

    private fun moment(id: String, author: String, createdAt: String) =
        Moment(id = id, authorId = author, body = "body-$id", createdAt = createdAt)

    @Test
    fun buildFeed_sortsNewestFirstAndDropsInvisible() {
        val moments = listOf(
            moment("m1", friend, "2026-12-01T01:00:00Z"),
            moment("m2", me, "2026-12-01T03:00:00Z"),
            moment("m3", stranger, "2026-12-01T04:00:00Z"),
            moment("m4", friend, "2026-12-01T02:00:00Z")
        )
        val feed = MomentsLogic.buildFeed(me, friendships, moments, emptyList(), emptyList())
        assertEquals(listOf("m2", "m4", "m1"), feed.map { it.moment.id })
    }

    @Test
    fun buildFeed_groupsLikesAndComments() {
        val moments = listOf(moment("m1", friend, "2026-12-01T01:00:00Z"))
        val likes = listOf(
            MomentLike(momentId = "m1", userId = me),
            MomentLike(momentId = "m1", userId = friend),
            MomentLike(momentId = "other", userId = me)
        )
        val comments = listOf(
            MomentComment(
                id = "c2", momentId = "m1", authorId = me, body = "second",
                createdAt = "2026-12-01T02:00:00Z"
            ),
            MomentComment(
                id = "c1", momentId = "m1", authorId = friend, body = "first",
                createdAt = "2026-12-01T01:30:00Z"
            )
        )
        val feed = MomentsLogic.buildFeed(me, friendships, moments, likes, comments)
        assertEquals(1, feed.size)
        val item = feed.single()
        assertEquals(2, item.likeCount)
        assertTrue(item.likedByMe)
        assertEquals(listOf("c1", "c2"), item.comments.map { it.id })
    }

    @Test
    fun buildFeed_notLikedByMe() {
        val moments = listOf(moment("m1", friend, "2026-12-01T01:00:00Z"))
        val likes = listOf(MomentLike(momentId = "m1", userId = friend))
        val feed = MomentsLogic.buildFeed(me, friendships, moments, likes, emptyList())
        assertFalse(feed.single().likedByMe)
        assertEquals(1, feed.single().likeCount)
    }

    // ---- unseen watermark ----

    @Test
    fun hasUnseen_comparesTimestamps() {
        assertTrue(MomentsLogic.hasUnseen("2026-12-01T05:00:00Z", 0L))
        assertFalse(MomentsLogic.hasUnseen(null, 0L))
        assertFalse(MomentsLogic.hasUnseen("", 0L))
        val seenMs = ChatLogic.parseIsoMs("2026-12-01T06:00:00Z")
        assertFalse(MomentsLogic.hasUnseen("2026-12-01T05:00:00Z", seenMs))
        assertTrue(MomentsLogic.hasUnseen("2026-12-01T07:00:00Z", seenMs))
    }

    // ---- schema-missing detection ----

    @Test
    fun schemaMissing_postgrestCodes() {
        assertTrue(MomentsLogic.isSchemaMissing("PGRST205", ""))
        assertTrue(MomentsLogic.isSchemaMissing("42P01", ""))
        assertTrue(
            MomentsLogic.isSchemaMissing(
                null, "Could not find the table 'public.moments' in the schema cache"
            )
        )
        assertTrue(
            MomentsLogic.isSchemaMissing(null, "relation \"public.moments\" does not exist")
        )
    }

    @Test
    fun schemaMissing_unrelatedErrorsAreNotMissing() {
        assertFalse(MomentsLogic.isSchemaMissing("42501", "permission denied"))
        assertFalse(MomentsLogic.isSchemaMissing(null, "network timeout"))
        assertFalse(MomentsLogic.isSchemaMissing(null, null))
        assertFalse(MomentsLogic.isSchemaMissing("", ""))
    }
}
