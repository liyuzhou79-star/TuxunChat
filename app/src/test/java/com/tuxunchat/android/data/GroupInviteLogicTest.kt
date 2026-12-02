package com.tuxunchat.android.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupInviteLogicTest {

    private val group = GroupRow(id = "g1", name = "群聊", ownerId = "owner")
    private val members = listOf(
        GroupMemberRow(groupId = "g1", userId = "owner", role = GroupMemberRow.ROLE_OWNER),
        GroupMemberRow(groupId = "g1", userId = "carol", role = GroupMemberRow.ROLE_ADMIN),
        GroupMemberRow(groupId = "g1", userId = "alice", role = GroupMemberRow.ROLE_MEMBER)
    )

    @Test
    fun `review is owner or admin only`() {
        // §92.1: the owner reviews, an admin reviews, a plain
        // member shares the link but never approves, an outsider
        // does neither.
        assertTrue(GroupLogic.canReviewJoinRequests(group, members, "owner"))
        assertTrue(GroupLogic.canReviewJoinRequests(group, members, "carol"))
        assertFalse(GroupLogic.canReviewJoinRequests(group, members, "alice"))
        assertFalse(GroupLogic.canReviewJoinRequests(group, members, "mallory"))
    }

    @Test
    fun `review needs a member row for the admin role`() {
        // An admin role claimed without a roster row counts for
        // nothing — the roster is the proof, not the claim.
        val strangers = listOf(
            GroupMemberRow(groupId = "g1", userId = "owner", role = GroupMemberRow.ROLE_OWNER)
        )
        assertFalse(GroupLogic.canReviewJoinRequests(group, strangers, "carol"))
        // The owner reviews even if the roster failed to load.
        assertTrue(GroupLogic.canReviewJoinRequests(group, emptyList(), "owner"))
        assertFalse(GroupLogic.canReviewJoinRequests(group, emptyList(), "alice"))
    }
}
