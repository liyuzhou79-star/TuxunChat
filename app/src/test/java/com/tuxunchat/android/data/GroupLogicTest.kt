package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class GroupLogicTest {

    private val group = GroupRow(id = "g1", name = "群聊", ownerId = "owner")
    private val members = listOf(
        GroupMemberRow(groupId = "g1", userId = "owner", role = GroupMemberRow.ROLE_OWNER),
        GroupMemberRow(groupId = "g1", userId = "alice", role = GroupMemberRow.ROLE_MEMBER),
        GroupMemberRow(groupId = "g1", userId = "bob", role = GroupMemberRow.ROLE_MEMBER)
    )
    // §93.2: one admin and a second admin, for the admin-kick matrix.
    private val membersWithAdmins = members + listOf(
        GroupMemberRow(groupId = "g1", userId = "carol", role = GroupMemberRow.ROLE_ADMIN),
        GroupMemberRow(groupId = "g1", userId = "dave", role = GroupMemberRow.ROLE_ADMIN)
    )

    // ---- permission matrix ----

    @Test
    fun permissions_ownerCanRenameKickDissolve_butNotLeave() {
        assertTrue(GroupLogic.canRename(group, "owner"))
        assertFalse(GroupLogic.canRename(group, "alice"))
        assertTrue(GroupLogic.canKick(group, members, "owner", "alice"))
        assertFalse(GroupLogic.canKick(group, members, "owner", "owner"))
        assertFalse(GroupLogic.canKick(group, members, "alice", "bob"))
        assertFalse(GroupLogic.canKick(group, members, "owner", "mallory"))
        assertTrue(GroupLogic.canDissolve(group, "owner"))
        assertFalse(GroupLogic.canDissolve(group, "alice"))
        assertFalse(GroupLogic.canLeave(group, members, "owner"))
        assertTrue(GroupLogic.canLeave(group, members, "alice"))
        assertFalse(GroupLogic.canLeave(group, members, "mallory"))
    }

    @Test
    fun permissions_adminCanKickPlainMembersOnly() {
        // §93.2: an admin removes plain members, and nothing else.
        assertTrue(GroupLogic.canKick(group, membersWithAdmins, "carol", "alice"))
        assertTrue(GroupLogic.canKick(group, membersWithAdmins, "carol", "bob"))
        assertFalse(GroupLogic.canKick(group, membersWithAdmins, "carol", "owner"))
        assertFalse(GroupLogic.canKick(group, membersWithAdmins, "carol", "dave"))
        assertFalse(GroupLogic.canKick(group, membersWithAdmins, "carol", "carol"))
        assertFalse(GroupLogic.canKick(group, membersWithAdmins, "carol", "mallory"))
        // The owner may still remove an admin (just not themselves).
        assertTrue(GroupLogic.canKick(group, membersWithAdmins, "owner", "carol"))
        assertFalse(GroupLogic.canKick(group, membersWithAdmins, "owner", "owner"))
        // A plain member removes nobody, even with admins around.
        assertFalse(GroupLogic.canKick(group, membersWithAdmins, "alice", "bob"))
        assertFalse(GroupLogic.canKick(group, membersWithAdmins, "mallory", "alice"))
    }

    @Test
    fun permissions_muteMatrix_ownerAdminMember() {
        // §97.5: same shape as the kick, plus the owner can never
        // be muted (the server raises on it too).
        assertTrue(GroupLogic.canMute(group, members, "owner", "alice"))
        assertFalse(GroupLogic.canMute(group, members, "owner", "owner"))
        assertFalse(GroupLogic.canMute(group, members, "alice", "bob"))
        assertFalse(GroupLogic.canMute(group, members, "owner", "mallory"))
        assertTrue(GroupLogic.canMute(group, membersWithAdmins, "carol", "alice"))
        assertTrue(GroupLogic.canMute(group, membersWithAdmins, "carol", "bob"))
        assertFalse(GroupLogic.canMute(group, membersWithAdmins, "carol", "owner"))
        assertFalse(GroupLogic.canMute(group, membersWithAdmins, "carol", "dave"))
        assertFalse(GroupLogic.canMute(group, membersWithAdmins, "carol", "carol"))
        assertFalse(GroupLogic.canMute(group, membersWithAdmins, "carol", "mallory"))
        // The owner may mute an admin (just not themselves).
        assertTrue(GroupLogic.canMute(group, membersWithAdmins, "owner", "carol"))
        assertFalse(GroupLogic.canMute(group, membersWithAdmins, "owner", "owner"))
        // A plain member mutes nobody, even with admins around.
        assertFalse(GroupLogic.canMute(group, membersWithAdmins, "alice", "bob"))
        assertFalse(GroupLogic.canMute(group, membersWithAdmins, "mallory", "alice"))
    }

    @Test
    fun permissions_anyMemberCanInvite_outsiderCannot() {
        assertTrue(GroupLogic.canInvite(members, "owner"))
        assertTrue(GroupLogic.canInvite(members, "alice"))
        assertFalse(GroupLogic.canInvite(members, "mallory"))
    }

    // ---- @所有人 gate (§59.4, judged in §72 F2/F4) ----

    @Test
    fun mentionAll_onlyOwnerAndAdminsCount() {
        val withAdmin = listOf(
            GroupMemberRow(groupId = "g1", userId = "owner", role = GroupMemberRow.ROLE_OWNER),
            GroupMemberRow(groupId = "g1", userId = "carol", role = GroupMemberRow.ROLE_ADMIN),
            GroupMemberRow(groupId = "g1", userId = "alice", role = GroupMemberRow.ROLE_MEMBER)
        )
        assertTrue(GroupLogic.senderMayMentionAll(withAdmin, "owner"))
        assertTrue(GroupLogic.senderMayMentionAll(withAdmin, "carol"))
        assertFalse(GroupLogic.senderMayMentionAll(withAdmin, "alice"))
        // Not on the roster (removed, or the roster never loaded).
        assertFalse(GroupLogic.senderMayMentionAll(withAdmin, "mallory"))
        assertFalse(GroupLogic.senderMayMentionAll(emptyList(), "owner"))
    }

    // ---- stale local groups (§72 F3) ----

    @Test
    fun staleLocalGroups_knownMinusMembership() {
        assertEquals(
            setOf("g2"),
            GroupLogic.staleLocalGroups(setOf("g1", "g2"), setOf("g1"))
        )
        assertEquals(
            emptySet<String>(),
            GroupLogic.staleLocalGroups(setOf("g1"), setOf("g1", "g2"))
        )
        assertEquals(
            emptySet<String>(),
            GroupLogic.staleLocalGroups(emptySet(), setOf("g1"))
        )
        // No membership left at all: everything known is stale.
        assertEquals(
            setOf("g1", "g2"),
            GroupLogic.staleLocalGroups(setOf("g1", "g2"), emptySet())
        )
    }

    // ---- refreshed group merge (§168 P0) ----

    @Test
    fun mergeRefreshedGroup_ownerTransferReplacesCachedRowInPlace() {
        val mine = listOf(
            GroupRow(id = "g1", name = "A", ownerId = "oldOwner"),
            GroupRow(id = "g2", name = "B", ownerId = "oldOwner")
        )
        val fresh = GroupRow(id = "g1", name = "A", ownerId = "me")
        val merged = GroupLogic.mergeRefreshedGroup(mine, fresh)
        // The new owner judges ownership by the fresh row, and
        // the list order is untouched.
        assertEquals(listOf("g1", "g2"), merged.map { it.id })
        assertTrue(GroupLogic.isOwner(merged[0], "me"))
        assertFalse(GroupLogic.isOwner(merged[0], "oldOwner"))
        // An unknown id is appended, never dropped.
        val appended = GroupLogic.mergeRefreshedGroup(
            mine, GroupRow(id = "g3", name = "C", ownerId = "me")
        )
        assertEquals(listOf("g1", "g2", "g3"), appended.map { it.id })
    }

    // ---- common groups (§37.2) ----

    @Test
    fun commonGroups_intersectsCountsAndKeepsMyOrder() {
        val mine = listOf(
            GroupRow(id = "g2", name = "B 群", ownerId = "owner"),
            GroupRow(id = "g1", name = "A 群", ownerId = "owner"),
            GroupRow(id = "g3", name = "C 群", ownerId = "owner")
        )
        val peerGroups = setOf("g1", "g3", "gX")
        val rows = listOf(
            GroupMemberRow(groupId = "g1", userId = "me"),
            GroupMemberRow(groupId = "g1", userId = "peer"),
            GroupMemberRow(groupId = "g1", userId = "alice"),
            GroupMemberRow(groupId = "g3", userId = "me"),
            GroupMemberRow(groupId = "g3", userId = "peer")
        )
        val common = GroupLogic.commonGroups(mine, peerGroups, rows)
        // g2 is mine but the peer is not in it; gX is the peer's but
        // not mine. Order follows my list (g1 before g3 here is the
        // input order, not the name order of the rows).
        assertEquals(listOf("g1", "g3"), common.map { it.group.id })
        assertEquals(3, common[0].memberCount)
        assertEquals(listOf("me", "peer", "alice"), common[0].memberIds)
        assertEquals(2, common[1].memberCount)
    }

    @Test
    fun commonGroups_emptyWhenNoOverlap() {
        val mine = listOf(GroupRow(id = "g1", name = "A", ownerId = "owner"))
        assertTrue(GroupLogic.commonGroups(mine, emptySet(), emptyList()).isEmpty())
        assertTrue(
            GroupLogic.commonGroups(mine, setOf("g9"), emptyList()).isEmpty()
        )
        assertTrue(
            GroupLogic.commonGroups(emptyList(), setOf("g1"), emptyList()).isEmpty()
        )
    }

    @Test
    fun commonGroups_respectsLimit() {
        val mine = (1..5).map { GroupRow(id = "g$it", name = "G$it", ownerId = "o") }
        val rows = mine.flatMap { g ->
            listOf(
                GroupMemberRow(groupId = g.id, userId = "me"),
                GroupMemberRow(groupId = g.id, userId = "peer")
            )
        }
        val common = GroupLogic.commonGroups(
            mine, mine.map { it.id }.toSet(), rows, limit = 2
        )
        assertEquals(listOf("g1", "g2"), common.map { it.group.id })
    }

    // ---- key version bookkeeping ----

    @Test
    fun pickEncryptVersion_usesHighestHeld() {
        assertEquals(3, GroupLogic.pickEncryptVersion(setOf(1, 3, 2)))
        assertEquals(1, GroupLogic.pickEncryptVersion(setOf(1)))
        assertNull(GroupLogic.pickEncryptVersion(emptySet()))
    }

    @Test
    fun versionsToWrapForNewMember_allHeldAscending() {
        assertEquals(
            listOf(1, 2, 5),
            GroupLogic.versionsToWrapForNewMember(setOf(5, 1, 2))
        )
        assertEquals(emptyList<Int>(), GroupLogic.versionsToWrapForNewMember(emptySet()))
    }

    @Test
    fun nextRotationVersion_onePastHighestKnown() {
        assertEquals(4, GroupLogic.nextRotationVersion(listOf(1, 3, 2)))
        assertEquals(1, GroupLogic.nextRotationVersion(emptyList()))
    }

    @Test
    fun membersMissingWrap_findsTheGaps() {
        val rows = listOf(
            GroupKeyRow("g1", "owner", 2, "w", "owner"),
            GroupKeyRow("g1", "alice", 2, "w", "owner"),
            GroupKeyRow("g1", "bob", 1, "w", "owner")
        )
        assertEquals(
            setOf("bob"),
            GroupLogic.membersMissingWrap(listOf("owner", "alice", "bob"), rows, 2)
        )
        assertEquals(
            setOf("owner", "alice"),
            GroupLogic.membersMissingWrap(listOf("owner", "alice", "bob"), rows, 1)
        )
        assertEquals(
            emptySet<String>(),
            GroupLogic.membersMissingWrap(listOf("owner", "alice"), rows, 2)
        )
    }

    @Test
    fun knownVersions_collectsDistinct() {
        val rows = listOf(
            GroupKeyRow("g1", "owner", 1, "w", "owner"),
            GroupKeyRow("g1", "alice", 1, "w", "owner"),
            GroupKeyRow("g1", "alice", 3, "w", "owner")
        )
        assertEquals(setOf(1, 3), GroupLogic.knownVersions(rows))
    }

    // ---- unread ----

    private fun msg(
        id: String,
        groupId: String = "g1",
        sender: String,
        ms: Long
    ) = LocalGroupMessage(
        id = id,
        groupId = groupId,
        senderId = sender,
        ciphertext = "gv1:1:x:y",
        createdAt = "",
        createdMs = ms
    )

    @Test
    fun groupUnread_countsOthersAfterWatermark_only() {
        val messages = listOf(
            msg("1", sender = "alice", ms = 100),
            msg("2", sender = "me", ms = 200),
            msg("3", sender = "bob", ms = 300),
            msg("4", groupId = "g2", sender = "alice", ms = 400)
        )
        assertEquals(1, GroupLogic.groupUnread(messages, "g1", "me", 150))
        assertEquals(2, GroupLogic.groupUnread(messages, "g1", "me", 0))
        assertEquals(0, GroupLogic.groupUnread(messages, "g1", "me", 300))
        assertEquals(
            3,
            GroupLogic.totalGroupUnread(messages, "me", mapOf("g1" to 0L, "g2" to 0L))
        )
        assertEquals(
            2,
            GroupLogic.totalGroupUnread(messages, "me", mapOf("g1" to 150L, "g2" to 0L))
        )
    }

    @Test
    fun groupUnreadBadge_leavesOutMutedGroups() {
        val messages = listOf(
            msg("1", sender = "alice", ms = 100),
            msg("2", sender = "bob", ms = 300),
            msg("4", groupId = "g2", sender = "alice", ms = 400)
        )
        val watermarks = mapOf("g1" to 0L, "g2" to 0L)
        assertEquals(
            3,
            GroupLogic.totalGroupUnreadBadge(messages, "me", watermarks, emptyMap())
        )
        assertEquals(
            1,
            GroupLogic.totalGroupUnreadBadge(
                messages, "me", watermarks, mapOf("g1" to ConvState(muted = true))
            )
        )
        assertEquals(
            0,
            GroupLogic.totalGroupUnreadBadge(
                messages, "me", watermarks,
                mapOf("g1" to ConvState(muted = true), "g2" to ConvState(muted = true))
            )
        )
    }

    // ---- mark as unread (§99.1) ----

    @Test
    fun markedUnread_badgesOneOnTopOfRealUnread() {
        // Watermark past everything: the flag alone badges 1.
        val messages = listOf(
            msg("1", sender = "alice", ms = 100),
            msg("2", sender = "bob", ms = 300)
        )
        val states = mapOf("g1" to ConvState(markedUnread = true))
        val convs = GroupLogic.buildGroupConversations(
            messages, "me", mapOf("g1" to 300L), states
        )
        assertEquals(1, convs.size)
        assertEquals(1, convs[0].unread)
        // Real unread wins: 2 unread stays 2, not 3.
        val fresh = GroupLogic.buildGroupConversations(
            messages, "me", mapOf("g1" to 0L), states
        )
        assertEquals(2, fresh[0].unread)
    }

    @Test
    fun markedUnread_badgeCountsOnceAndRespectsMuteAndVisibility() {
        val messages = listOf(
            msg("1", sender = "alice", ms = 100),
            msg("2", sender = "bob", ms = 300)
        )
        val read = mapOf("g1" to 300L)
        val states = mapOf("g1" to ConvState(markedUnread = true))
        // No real unread: the badge gains exactly 1.
        assertEquals(1, GroupLogic.totalGroupUnreadBadge(messages, "me", read, states))
        // Real unread present: counted once, not once more for the flag.
        val unread = mapOf("g1" to 0L)
        assertEquals(2, GroupLogic.totalGroupUnreadBadge(messages, "me", unread, states))
        // Muted: left out of the badge, like real unread.
        val muted = mapOf("g1" to ConvState(markedUnread = true, muted = true))
        assertEquals(0, GroupLogic.totalGroupUnreadBadge(messages, "me", read, muted))
        // No visible message (deleted conversation): no badge share.
        val hidden = mapOf("g1" to ConvState(markedUnread = true, hiddenUntilMs = 500))
        assertEquals(0, GroupLogic.totalGroupUnreadBadge(messages, "me", read, hidden))
    }

    @Test
    fun groupVoiceDetection_byCiphertextPrefix() {
        val voice = msg("v", sender = "alice", ms = 100).copy(
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = "gaud1:1:alice/group-g1/v.bin:5"
        )
        assertTrue(voice.isVoice())
        assertTrue(!voice.isImage())
        val image = msg("i", sender = "alice", ms = 100).copy(
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = "gimg1:1:alice/group-g1/i.bin"
        )
        assertTrue(image.isImage())
        assertTrue(!image.isVoice())
    }

    // ---- conversation aggregation ----

    @Test
    fun buildGroupConversations_pinnedFirstThenNewest_andHiddenStaysHidden() {
        val messages = listOf(
            msg("1", groupId = "g1", sender = "alice", ms = 100),
            msg("2", groupId = "g1", sender = "alice", ms = 500),
            msg("3", groupId = "g2", sender = "bob", ms = 300),
            msg("4", groupId = "g3", sender = "bob", ms = 900)
        )
        val states = mapOf(
            "g2" to ConvState(pinned = true),
            "g3" to ConvState(hiddenUntilMs = 1000)
        )
        val summaries = GroupLogic.buildGroupConversations(
            messages, "me", emptyMap(), states
        )
        // g3 is hidden (its only message predates the hide mark);
        // pinned g2 leads even though g1 is newer.
        assertEquals(listOf("g2", "g1"), summaries.map { it.groupId })
        assertEquals("2", summaries.first { it.groupId == "g1" }.lastMessage.id)
        assertEquals(2, summaries.first { it.groupId == "g1" }.unread)
    }

    @Test
    fun buildGroupConversations_hiddenGroupReturnsWithNewerMessage() {
        val messages = listOf(
            msg("1", groupId = "g3", sender = "bob", ms = 900),
            msg("2", groupId = "g3", sender = "bob", ms = 1500)
        )
        val states = mapOf("g3" to ConvState(hiddenUntilMs = 1000))
        val summaries = GroupLogic.buildGroupConversations(
            messages, "me", emptyMap(), states
        )
        assertEquals(1, summaries.size)
        assertEquals("2", summaries[0].lastMessage.id)
    }

    // ---- conversion / merge ----

    @Test
    fun mergeRow_serverCopyWinsAndClearsPending() {
        val local = msg("1", sender = "me", ms = 100).copy(pending = true, failed = true)
        val row = GroupMessageRow(
            id = "1", groupId = "g1", senderId = "me",
            ciphertext = "gv1:1:a:b", createdAt = "2026-12-01T00:00:00Z"
        )
        val merged = GroupLogic.mergeRow(local, row)
        assertFalse(merged.pending)
        assertFalse(merged.failed)
        assertEquals("gv1:1:a:b", merged.ciphertext)
    }

    // ---- timeline ----

    @Test
    fun buildTimeline_separatorsOnFirstAndDayChange() {
        val zone = ZoneId.of("UTC")
        val day1 = java.time.LocalDateTime.of(2026, 12, 1, 10, 0)
            .atZone(zone).toInstant().toEpochMilli()
        val day2 = java.time.LocalDateTime.of(2026, 12, 2, 9, 0)
            .atZone(zone).toInstant().toEpochMilli()
        val messages = listOf(
            msg("1", sender = "alice", ms = day1),
            msg("2", sender = "alice", ms = day1 + 60_000),
            msg("3", sender = "alice", ms = day2)
        )
        val items = GroupLogic.buildTimeline(messages, zone, day2)
        val separators = items.filterIsInstance<GroupLogic.GroupTimelineItem.Separator>()
        val entries = items.filterIsInstance<GroupLogic.GroupTimelineItem.Entry>()
        assertEquals(2, separators.size)
        assertEquals(3, entries.size)
    }

    // ---- media classification (§13.1) ----

    @Test
    fun groupMediaKinds_areMutuallyExclusive() {
        val base = msg("1", sender = "alice", ms = 100)
        val video = base.copy(
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = "gvid1:1:alice/group-g1/v.mp4.bin:9:alice/group-g1/v.thumb.bin"
        )
        assertTrue(video.isVideo())
        assertTrue(!video.isImage())
        assertTrue(!video.isVoice())

        val forwardedVideo = video.copy(
            ciphertext = "gvid2:1:alice/group-g1/v.mp4.bin:9:alice/group-g1/v.thumb.bin"
        )
        assertTrue(forwardedVideo.isVideo())

        val voice = base.copy(
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = "gaud1:1:alice/group-g1/a.bin:4"
        )
        assertTrue(voice.isVoice())
        assertTrue(!voice.isVideo())
        assertTrue(!voice.isImage())

        val image = base.copy(
            msgType = MessageRow.TYPE_IMAGE,
            ciphertext = "gimg1:1:alice/group-g1/i.bin"
        )
        assertTrue(image.isImage())
        assertTrue(!image.isVideo())
        assertTrue(!image.isVoice())
    }

    // ---- burn anchor (§60 F1) ----

    @Test
    fun burnAnchor_mineCountsFromCreation_othersFromSeenStamp() {
        val mine = msg("b1", sender = "me", ms = 1000).copy(burnSeconds = 60)
        assertEquals(1000L, GroupLogic.burnAnchorMs(mine, "me"))
        val theirs = msg("b2", sender = "alice", ms = 1000).copy(burnSeconds = 60)
        assertNull(GroupLogic.burnAnchorMs(theirs, "me"))
        val seen = theirs.copy(burnSeenMs = 5000)
        assertEquals(5000L, GroupLogic.burnAnchorMs(seen, "me"))
    }

    @Test
    fun burnExpired_unreadNeverBurns_seenBurnsAfterLifetime() {
        val theirs = msg("b3", sender = "alice", ms = 1000).copy(burnSeconds = 60)
        assertFalse(GroupLogic.burnExpired(theirs, "me", Long.MAX_VALUE / 2))
        val seen = theirs.copy(burnSeenMs = 5000)
        assertFalse(GroupLogic.burnExpired(seen, "me", 5000 + 59_999))
        assertTrue(GroupLogic.burnExpired(seen, "me", 5000 + 60_000))
        val mine = msg("b4", sender = "me", ms = 1000).copy(burnSeconds = 60)
        assertTrue(GroupLogic.burnExpired(mine, "me", 61_000))
        val noBurn = msg("b5", sender = "alice", ms = 1000).copy(burnSeenMs = 1)
        assertFalse(GroupLogic.burnExpired(noBurn, "me", Long.MAX_VALUE / 2))
    }

    // ---- data rows (§147 F2b) ----

    @Test
    fun dataRows_doNotLiftGroupOrCountUnread() {
        // A member votes: the vote row is newer than every real
        // message, but the group must stay sorted by the real last
        // message and the vote must not count unread.
        val messages = listOf(
            msg("1", sender = "alice", ms = 100),
            msg("v1", sender = "bob", ms = 500)
        )
        val dataRows = setOf("v1")
        val convs = GroupLogic.buildGroupConversations(
            messages, "me", emptyMap(), emptyMap(), dataRows
        )
        assertEquals(1, convs.size)
        assertEquals("1", convs[0].lastMessage.id)
        assertEquals(1, convs[0].unread)
        // Without the set the same rows would lift and double-count.
        val lifted = GroupLogic.buildGroupConversations(
            messages, "me", emptyMap(), emptyMap()
        )
        assertEquals("v1", lifted[0].lastMessage.id)
        assertEquals(2, lifted[0].unread)
        // Sorting: a vote at 900 must not lift this group above a
        // group whose real last message is at 200.
        val twoGroups = messages +
            msg("2", groupId = "g2", sender = "bob", ms = 200) +
            msg("v2", sender = "alice", ms = 900)
        val sorted = GroupLogic.buildGroupConversations(
            twoGroups, "me", emptyMap(), emptyMap(), setOf("v1", "v2")
        )
        assertEquals(listOf("g2", "g1"), sorted.map { it.groupId })
    }

    @Test
    fun dataRows_onlyDataRowsYieldNoGroup() {
        val messages = listOf(msg("v1", sender = "bob", ms = 500))
        assertTrue(
            GroupLogic.buildGroupConversations(
                messages, "me", emptyMap(), emptyMap(), setOf("v1")
            ).isEmpty()
        )
    }

    @Test
    fun groupUnread_skipsDataRows() {
        val messages = listOf(
            msg("1", sender = "alice", ms = 100),
            msg("v1", sender = "bob", ms = 500)
        )
        assertEquals(1, GroupLogic.groupUnread(messages, "g1", "me", 0L, setOf("v1")))
        assertEquals(2, GroupLogic.groupUnread(messages, "g1", "me", 0L))
        assertEquals(
            1,
            GroupLogic.totalGroupUnread(messages, "me", mapOf("g1" to 0L), setOf("v1"))
        )
    }

    @Test
    fun totalGroupUnreadBadge_skipsDataRows() {
        val messages = listOf(
            msg("1", sender = "alice", ms = 100),
            msg("v1", sender = "bob", ms = 500)
        )
        val watermarks = mapOf("g1" to 0L)
        assertEquals(
            1,
            GroupLogic.totalGroupUnreadBadge(
                messages, "me", watermarks, emptyMap(), setOf("v1")
            )
        )
        // A marked-unread group with only a vote has no visible
        // message — the flag alone must not badge.
        val onlyVote = listOf(msg("v1", sender = "bob", ms = 500))
        val states = mapOf("g1" to ConvState(markedUnread = true))
        assertEquals(
            0,
            GroupLogic.totalGroupUnreadBadge(
                onlyVote, "me", watermarks, states, setOf("v1")
            )
        )
        // Real unread + a vote + the flag: counted once, not twice.
        assertEquals(
            1,
            GroupLogic.totalGroupUnreadBadge(
                messages, "me", watermarks, states, setOf("v1")
            )
        )
    }

    @Test
    fun totalGroupUnreadBadge_skipsDeletedGroupUnread() {
        // §154 F1: same as the one-to-one side — deleting a group
        // conversation hides its row; its old unread must not
        // keep badging.
        val messages = listOf(
            msg("1", sender = "alice", ms = 100),
            msg("2", sender = "bob", ms = 300),
            msg("4", groupId = "g2", sender = "alice", ms = 400)
        )
        val watermarks = mapOf("g1" to 0L, "g2" to 0L)
        assertEquals(
            3,
            GroupLogic.totalGroupUnreadBadge(messages, "me", watermarks, emptyMap())
        )
        // g1 deleted after both its messages: only g2's one stays.
        assertEquals(
            1,
            GroupLogic.totalGroupUnreadBadge(
                messages, "me", watermarks,
                mapOf("g1" to ConvState(hiddenUntilMs = 500))
            )
        )
        // A newer message after the delete resurfaces the row and
        // badges again.
        val revived = messages + msg("5", sender = "alice", ms = 600)
        assertEquals(
            2,
            GroupLogic.totalGroupUnreadBadge(
                revived, "me", watermarks,
                mapOf("g1" to ConvState(hiddenUntilMs = 500))
            )
        )
        // Both deleted: badge is zero.
        assertEquals(
            0,
            GroupLogic.totalGroupUnreadBadge(
                messages, "me", watermarks,
                mapOf(
                    "g1" to ConvState(hiddenUntilMs = 500),
                    "g2" to ConvState(hiddenUntilMs = 500)
                )
            )
        )
    }

    @Test
    fun mergeRow_preservesBurnSeenStamp() {
        val local = msg("b6", sender = "alice", ms = 1000)
            .copy(burnSeconds = 60, burnSeenMs = 777)
        val row = GroupMessageRow(
            id = "b6", groupId = "g1", senderId = "alice",
            ciphertext = "gv1:1:x:y", burnSeconds = 60
        )
        val merged = GroupLogic.mergeRow(local, row)
        assertEquals(777L, merged.burnSeenMs)
        assertEquals(60, merged.burnSeconds)
    }
}
