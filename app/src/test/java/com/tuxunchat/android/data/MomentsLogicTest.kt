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

    // ---- feed actor fetch set (§28.7) ----

    @Test
    fun feedActorIds_includesNonAuthorLikersAndCommenters() {
        // The shipped bug: a liker who never authored a moment was
        // missing from the profile fetch and rendered as a generic
        // word. The fetch set must cover likers and commenters too.
        val moments = listOf(moment("m1", friend, "2026-12-01T01:00:00Z"))
        val likes = listOf(
            MomentLike(momentId = "m1", userId = stranger),
            MomentLike(momentId = "m1", userId = friend)
        )
        val comments = listOf(
            MomentComment(
                id = "c1", momentId = "m1", authorId = pendingPal, body = "hi"
            )
        )
        val ids = MomentsLogic.feedActorIds(moments, likes, comments)
        assertEquals(setOf(friend, stranger, pendingPal), ids)
    }

    @Test
    fun feedActorIds_dedupesAndHandlesEmpty() {
        assertTrue(MomentsLogic.feedActorIds(emptyList(), emptyList(), emptyList()).isEmpty())
        val moments = listOf(
            moment("m1", me, "2026-12-01T01:00:00Z"),
            moment("m2", me, "2026-12-01T02:00:00Z")
        )
        assertEquals(setOf(me), MomentsLogic.feedActorIds(moments, emptyList(), emptyList()))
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

    // ---- interaction inbox (v1.7.0, design card §12.5) ----

    private fun myMoment(id: String, body: String = "我的动态") =
        Moment(id = id, authorId = me, body = body)

    @Test
    fun interactions_collectsLikesAndCommentsNewestFirst() {
        val items = MomentsLogic.buildInteractions(
            myId = me,
            myMoments = listOf(myMoment("m1")),
            likes = listOf(
                MomentLike(
                    momentId = "m1", userId = friend,
                    createdAt = "2026-12-01T02:00:00Z"
                )
            ),
            comments = listOf(
                MomentComment(
                    id = "c1", momentId = "m1", authorId = friend,
                    body = "写得好", createdAt = "2026-12-01T03:00:00Z"
                )
            )
        )
        assertEquals(2, items.size)
        assertEquals(MomentsLogic.Interaction.Kind.COMMENT, items[0].kind)
        assertEquals("写得好", items[0].commentBody)
        assertEquals("我的动态", items[0].momentBody)
        assertEquals(MomentsLogic.Interaction.Kind.LIKE, items[1].kind)
    }

    @Test
    fun interactions_excludeMyOwnActions() {
        val items = MomentsLogic.buildInteractions(
            myId = me,
            myMoments = listOf(myMoment("m1")),
            likes = listOf(
                MomentLike(momentId = "m1", userId = me, createdAt = "2026-12-01T02:00:00Z")
            ),
            comments = listOf(
                MomentComment(
                    id = "c1", momentId = "m1", authorId = me,
                    body = "自言自语", createdAt = "2026-12-01T03:00:00Z"
                )
            )
        )
        assertTrue(items.isEmpty())
    }

    @Test
    fun interactions_dropDeletedMoments() {
        val items = MomentsLogic.buildInteractions(
            myId = me,
            myMoments = listOf(myMoment("m1")),
            likes = listOf(
                MomentLike(
                    momentId = "gone", userId = friend,
                    createdAt = "2026-12-01T02:00:00Z"
                )
            ),
            comments = emptyList()
        )
        assertTrue(items.isEmpty())
    }

    // ---- reminders in the inbox (v2.1.0, design card §23.1) ----

    @Test
    fun reminders_collectMomentsThatNameMe() {
        val items = MomentsLogic.buildReminders(
            myId = me,
            remindedMoments = listOf(
                Moment(
                    id = "r1", authorId = friend, body = "看看这个",
                    createdAt = "2026-12-01T04:00:00Z",
                    remindUserIds = listOf(me)
                )
            )
        )
        assertEquals(1, items.size)
        assertEquals(MomentsLogic.Interaction.Kind.REMIND, items[0].kind)
        assertEquals(friend, items[0].actorId)
        assertEquals("r1", items[0].momentId)
        assertEquals("看看这个", items[0].momentBody)
        assertEquals(null, items[0].commentBody)
    }

    @Test
    fun reminders_skipMyOwnPostsAndPostsNotNamingMe() {
        val items = MomentsLogic.buildReminders(
            myId = me,
            remindedMoments = listOf(
                Moment(
                    id = "r1", authorId = me, body = "我的",
                    createdAt = "2026-12-01T04:00:00Z",
                    remindUserIds = listOf(me, friend)
                ),
                Moment(
                    id = "r2", authorId = friend, body = "别人的",
                    createdAt = "2026-12-01T05:00:00Z",
                    remindUserIds = listOf("someone-else")
                )
            )
        )
        assertTrue(items.isEmpty())
    }

    @Test
    fun reminders_mergeWithInteractionsNewestFirst() {
        val likes = MomentsLogic.buildInteractions(
            myId = me,
            myMoments = listOf(myMoment("m1")),
            likes = listOf(
                MomentLike(
                    momentId = "m1", userId = friend,
                    createdAt = "2026-12-01T02:00:00Z"
                )
            ),
            comments = emptyList()
        )
        val reminders = MomentsLogic.buildReminders(
            myId = me,
            remindedMoments = listOf(
                Moment(
                    id = "r1", authorId = friend, body = "新动态",
                    createdAt = "2026-12-01T06:00:00Z",
                    remindUserIds = listOf(me)
                )
            )
        )
        val merged = MomentsLogic.sortInteractions(likes + reminders)
        assertEquals(2, merged.size)
        assertEquals(MomentsLogic.Interaction.Kind.REMIND, merged[0].kind)
        assertEquals(MomentsLogic.Interaction.Kind.LIKE, merged[1].kind)
        // The merged reminder counts toward the same unread
        // watermark: past the LIKE's time only the REMIND is
        // unread; at the newest item's own time nothing is.
        assertEquals(1, MomentsLogic.unreadInteractions(merged, merged[1].createdMs))
        assertEquals(0, MomentsLogic.unreadInteractions(merged, merged[0].createdMs))
    }

    @Test
    fun unreadInteractions_countsStrictlyAfterWatermark() {
        val items = listOf(
            MomentsLogic.Interaction(
                kind = MomentsLogic.Interaction.Kind.LIKE,
                actorId = friend, momentId = "m1", momentBody = "x",
                commentBody = null, createdMs = 100L
            ),
            MomentsLogic.Interaction(
                kind = MomentsLogic.Interaction.Kind.COMMENT,
                actorId = friend, momentId = "m1", momentBody = "x",
                commentBody = "hi", createdMs = 200L
            ),
            MomentsLogic.Interaction(
                kind = MomentsLogic.Interaction.Kind.LIKE,
                actorId = friend, momentId = "m1", momentBody = "x",
                commentBody = null, createdMs = 300L
            )
        )
        assertEquals(3, MomentsLogic.unreadInteractions(items, 0L))
        assertEquals(2, MomentsLogic.unreadInteractions(items, 100L))
        assertEquals(0, MomentsLogic.unreadInteractions(items, 300L))
    }

    // ---- spoiler flag reaches the inbox (§70 F2) ----

    @Test
    fun interactions_carryTheSpoilerFlag() {
        val items = MomentsLogic.buildInteractions(
            myId = me,
            myMoments = listOf(
                Moment(
                    id = "m1", authorId = me, body = "结局是……",
                    spoiler = true
                ),
                myMoment("m2")
            ),
            likes = listOf(
                MomentLike(
                    momentId = "m1", userId = friend,
                    createdAt = "2026-12-01T02:00:00Z"
                ),
                MomentLike(
                    momentId = "m2", userId = friend,
                    createdAt = "2026-12-01T03:00:00Z"
                )
            ),
            comments = listOf(
                MomentComment(
                    id = "c1", momentId = "m1", authorId = friend,
                    body = "我猜到了", createdAt = "2026-12-01T04:00:00Z"
                )
            )
        )
        assertEquals(3, items.size)
        val byMoment = items.associateBy { it.momentId to it.kind }
        assertTrue(
            byMoment.getValue("m1" to MomentsLogic.Interaction.Kind.LIKE)
                .momentSpoiler
        )
        assertTrue(
            byMoment.getValue("m1" to MomentsLogic.Interaction.Kind.COMMENT)
                .momentSpoiler
        )
        assertFalse(
            byMoment.getValue("m2" to MomentsLogic.Interaction.Kind.LIKE)
                .momentSpoiler
        )
    }

    @Test
    fun reminders_carryTheSpoilerFlag() {
        val items = MomentsLogic.buildReminders(
            myId = me,
            remindedMoments = listOf(
                Moment(
                    id = "r1", authorId = friend, body = "别点开",
                    createdAt = "2026-12-01T04:00:00Z",
                    remindUserIds = listOf(me),
                    spoiler = true
                )
            )
        )
        assertEquals(1, items.size)
        assertTrue(items[0].momentSpoiler)
    }

    // ---- permission-denied classification (audit C4) ----

    @Test
    fun permissionDenied_detects42501Code() {
        assertTrue(MomentsLogic.isPermissionDenied("42501", null))
        assertTrue(MomentsLogic.isPermissionDenied("42501", "anything"))
    }

    @Test
    fun permissionDenied_detectsMessageText() {
        assertTrue(
            MomentsLogic.isPermissionDenied(
                null, "permission denied for table profiles"
            )
        )
        assertTrue(
            MomentsLogic.isPermissionDenied(
                "401", "Permission Denied for schema public"
            )
        )
    }

    @Test
    fun permissionDenied_ignoresOtherErrors() {
        assertFalse(MomentsLogic.isPermissionDenied(null, null))
        assertFalse(MomentsLogic.isPermissionDenied("42P01", "relation x does not exist"))
        assertFalse(MomentsLogic.isPermissionDenied(null, "network timeout"))
    }

    // ---- newest visible (§128.2) ----

    private val blocked = "blocked"
    private val hidden = "hidden"
    private val ranged = "ranged"
    private val nowMs = ChatLogic.parseIsoMs("2026-12-04T12:00:00Z")

    private val gatedFriendships = listOf(
        Friendship(requesterId = me, addresseeId = friend, status = Friendship.STATUS_ACCEPTED),
        Friendship(
            requesterId = blocked, addresseeId = me, status = Friendship.STATUS_ACCEPTED,
            momentsBlockByRequester = true
        ),
        Friendship(
            requesterId = me, addresseeId = hidden, status = Friendship.STATUS_ACCEPTED,
            momentsHideByRequester = true
        ),
        Friendship(requesterId = me, addresseeId = ranged, status = Friendship.STATUS_ACCEPTED)
    )

    private val gatedProfiles = mapOf(
        ranged to Profile(id = ranged, username = ranged, momentsRange = Profile.RANGE_3D)
    )

    @Test
    fun newestVisible_skipsBlockedAuthor() {
        val moments = listOf(
            moment("new", blocked, "2026-12-04T11:00:00Z"),
            moment("old", friend, "2026-12-04T10:00:00Z")
        )
        assertEquals("old", MomentsLogic.newestVisible(me, gatedFriendships, moments, gatedProfiles, nowMs)?.id)
    }

    @Test
    fun newestVisible_skipsHiddenAuthor() {
        val moments = listOf(
            moment("new", hidden, "2026-12-04T11:00:00Z"),
            moment("old", friend, "2026-12-04T10:00:00Z")
        )
        assertEquals("old", MomentsLogic.newestVisible(me, gatedFriendships, moments, gatedProfiles, nowMs)?.id)
    }

    @Test
    fun newestVisible_skipsOutOfRangeAuthor() {
        // Ranged author's 3-day window shut at 2026-12-01T12:00Z;
        // a post from that morning is already out of range.
        val moments = listOf(
            moment("new", ranged, "2026-12-01T00:00:00Z"),
            moment("old", friend, "2026-11-30T00:00:00Z")
        )
        assertEquals("old", MomentsLogic.newestVisible(me, gatedFriendships, moments, gatedProfiles, nowMs)?.id)
    }

    @Test
    fun newestVisible_inRangeMomentPasses() {
        val moments = listOf(
            moment("new", ranged, "2026-12-03T12:00:00Z"),
            moment("old", friend, "2026-12-03T10:00:00Z")
        )
        assertEquals("new", MomentsLogic.newestVisible(me, gatedFriendships, moments, gatedProfiles, nowMs)?.id)
    }

    @Test
    fun newestVisible_returnsNullWhenAllBlocked() {
        val moments = listOf(
            moment("b", blocked, "2026-12-04T11:00:00Z"),
            moment("h", hidden, "2026-12-04T10:00:00Z"),
            moment("s", stranger, "2026-12-04T09:00:00Z")
        )
        assertEquals(null, MomentsLogic.newestVisible(me, gatedFriendships, moments, gatedProfiles, nowMs))
    }

    @Test
    fun newestVisible_ownMomentAlwaysPasses() {
        val moments = listOf(moment("mine", me, "2026-12-04T11:00:00Z"))
        assertEquals("mine", MomentsLogic.newestVisible(me, gatedFriendships, moments, gatedProfiles, nowMs)?.id)
    }
}
