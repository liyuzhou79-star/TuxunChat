package com.tuxunchat.android.data

import com.tuxunchat.android.util.Pinyin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The member-list helpers (§98.1): role grouping and
 * name/TChatID search. The display name handed in is the one
 * the tile shows ([Profile.shownName]).
 */
class GroupMemberListLogicTest {

    private fun cell(
        userId: String,
        role: String = GroupMemberRow.ROLE_MEMBER,
        displayName: String = "",
        username: String = "",
        tchatId: String? = null
    ): GroupMemberListLogic.MemberCell =
        GroupMemberRow(groupId = "g1", userId = userId, role = role) to
            Profile(
                id = userId,
                username = username.ifEmpty { userId },
                displayName = displayName,
                tchatId = tchatId
            )

    private val nameOf: (GroupMemberListLogic.MemberCell) -> String =
        { it.second.shownName }

    @Test
    fun groupSections_ordersOwnerAdminsMembersAndOmitsEmptyGroups() {
        val cells = listOf(
            cell("bob", displayName = "Bob"),
            cell("carol", GroupMemberRow.ROLE_ADMIN, displayName = "Carol"),
            cell("owner", GroupMemberRow.ROLE_OWNER, displayName = "Owner"),
            cell("alice", displayName = "Alice"),
            cell("dave", GroupMemberRow.ROLE_ADMIN, displayName = "Dave")
        )
        val sections = GroupMemberListLogic.groupSections(cells, "me", nameOf)
        assertEquals(
            listOf(
                GroupMemberRow.ROLE_OWNER,
                GroupMemberRow.ROLE_ADMIN,
                GroupMemberRow.ROLE_MEMBER
            ),
            sections.map { it.role }
        )
        assertEquals(listOf("owner"), sections[0].cells.map { it.first.userId })
        assertEquals(
            listOf("carol", "dave"),
            sections[1].cells.map { it.first.userId }
        )
        assertEquals(
            listOf("alice", "bob"),
            sections[2].cells.map { it.first.userId }
        )
    }

    @Test
    fun groupSections_selfFirstWithinSectionThenNameOrder() {
        val cells = listOf(
            cell("bob", displayName = "Bob"),
            cell("me", displayName = "Zoe"),
            cell("alice", displayName = "alice")
        )
        val sections = GroupMemberListLogic.groupSections(cells, "me", nameOf)
        assertEquals(1, sections.size)
        assertEquals(
            listOf("me", "alice", "bob"),
            sections[0].cells.map { it.first.userId }
        )
    }

    @Test
    fun groupSections_unknownRoleFallsIntoMembers() {
        val cells = listOf(
            cell("weird", "superadmin", displayName = "Weird"),
            cell("alice", displayName = "Alice")
        )
        val sections = GroupMemberListLogic.groupSections(cells, "me", nameOf)
        assertEquals(1, sections.size)
        assertEquals(GroupMemberRow.ROLE_MEMBER, sections[0].role)
        assertEquals(
            listOf("alice", "weird"),
            sections[0].cells.map { it.first.userId }
        )
    }

    @Test
    fun filterMembers_matchesDisplayNameCaseInsensitive() {
        val cells = listOf(
            cell("alice", displayName = "Alice"),
            cell("bob", displayName = "Bob")
        )
        assertEquals(
            listOf("alice"),
            GroupMemberListLogic.filterMembers(cells, "ALI", nameOf)
                .map { it.first.userId }
        )
        assertEquals(
            listOf("alice"),
            GroupMemberListLogic.filterMembers(cells, "lic", nameOf)
                .map { it.first.userId }
        )
    }

    @Test
    fun filterMembers_matchesTchatIdAndUsername() {
        val cells = listOf(
            cell("bob", displayName = "Bobby", username = "bob", tchatId = "bob77"),
            cell("carol", displayName = "Caro", username = "carol_x")
        )
        assertEquals(
            listOf("bob"),
            GroupMemberListLogic.filterMembers(cells, "bob77", nameOf)
                .map { it.first.userId }
        )
        assertEquals(
            listOf("carol"),
            GroupMemberListLogic.filterMembers(cells, "carol_x", nameOf)
                .map { it.first.userId }
        )
        // A TChatID is matched even when the display name differs.
        assertTrue(
            GroupMemberListLogic.filterMembers(cells, "BOB77", nameOf)
                .map { it.first.userId } == listOf("bob")
        )
    }

    @Test
    fun filterMembers_blankQueryReturnsAllAndNoMatchReturnsEmpty() {
        val cells = listOf(
            cell("alice", displayName = "Alice"),
            cell("bob", displayName = "Bob")
        )
        assertEquals(
            cells,
            GroupMemberListLogic.filterMembers(cells, "   ", nameOf)
        )
        assertTrue(
            GroupMemberListLogic.filterMembers(cells, "zzz", nameOf).isEmpty()
        )
    }

    @Test
    fun filterMembers_matchesDisplayNameByPinyin() {
        // §157.4: the display name matches by full pinyin,
        // initials and a middle syllable — the same §59.9 ruler
        // every other member picker uses. The fake provider
        // stands in for ICU, which JVM tests do not have.
        val cells = listOf(
            cell("zhang", displayName = "张小明"),
            cell("ww", displayName = "王五", username = "ww")
        )
        Pinyin.providerOverride = Pinyin.Provider { name ->
            when (name) {
                "张小明" -> "zhangxiaoming" to "zxm"
                else -> null
            }
        }
        try {
            assertEquals(
                listOf("zhang"),
                GroupMemberListLogic.filterMembers(cells, "zhang", nameOf)
                    .map { it.first.userId }
            )
            assertEquals(
                listOf("zhang"),
                GroupMemberListLogic.filterMembers(cells, "zxm", nameOf)
                    .map { it.first.userId }
            )
            assertEquals(
                listOf("zhang"),
                GroupMemberListLogic.filterMembers(cells, "xiao", nameOf)
                    .map { it.first.userId }
            )
            assertTrue(
                GroupMemberListLogic.filterMembers(cells, "lisi", nameOf).isEmpty()
            )
            // No provider row for 王五: only the substring path hits.
            // (Its username is "ww" on purpose — the default would
            // be the user id, and "wang" must not match it by the
            // TChatID/username substring key instead.)
            assertTrue(
                GroupMemberListLogic.filterMembers(cells, "wang", nameOf).isEmpty()
            )
            assertEquals(
                listOf("ww"),
                GroupMemberListLogic.filterMembers(cells, "王", nameOf)
                    .map { it.first.userId }
            )
        } finally {
            Pinyin.providerOverride = null
        }
    }

    @Test
    fun filterMembers_pinyinAppliesOnlyToDisplayName() {
        // §157.4: the pinyin path is the display name's only; a
        // TChatID or username is still plain substring.
        val cells = listOf(
            cell(
                "zhang", displayName = "张小明",
                username = "xiaoming", tchatId = "zm001"
            )
        )
        Pinyin.providerOverride = Pinyin.Provider { name ->
            when (name) {
                "张小明" -> "zhangxiaoming" to "zxm"
                else -> null
            }
        }
        try {
            assertEquals(
                listOf("zhang"),
                GroupMemberListLogic.filterMembers(cells, "zxm", nameOf)
                    .map { it.first.userId }
            )
            assertEquals(
                listOf("zhang"),
                GroupMemberListLogic.filterMembers(cells, "zm001", nameOf)
                    .map { it.first.userId }
            )
            assertEquals(
                listOf("zhang"),
                GroupMemberListLogic.filterMembers(cells, "XIAOMING", nameOf)
                    .map { it.first.userId }
            )
        } finally {
            Pinyin.providerOverride = null
        }
    }
}
