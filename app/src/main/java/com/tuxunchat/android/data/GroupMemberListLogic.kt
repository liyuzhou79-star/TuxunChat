package com.tuxunchat.android.data

import com.tuxunchat.android.util.Pinyin

/**
 * Pure member-list logic for the group manage page (§98.1):
 * role grouping and name/TChatID search. The display name
 * matches by substring, full pinyin or pinyin initials
 * (§157.4 — the same §59.9 ruler every other member picker
 * in the app uses); a TChatID or username is plain substring.
 * Everything here is unit-tested; the UI only renders what
 * these functions return.
 * The display name handed in is the one the tile actually shows
 * ([Profile.shownName]); the in-group nickname is not used in
 * the member grid, so it is not a search key here either.
 */
object GroupMemberListLogic {

    /** One member cell: the member row plus its resolved profile. */
    typealias MemberCell = Pair<GroupMemberRow, Profile>

    /** One role section of the member list, in display order. */
    data class MemberSection(val role: String, val cells: List<MemberCell>)

    /**
     * Groups cells into owner → admins → plain members, in that
     * order; empty groups are omitted. Inside a group, I come
     * first, then everyone else by display name (case-insensitive,
     * userId breaks ties so the order is stable). A role the
     * server never writes falls into the plain-members group
     * rather than vanishing from the list.
     */
    fun groupSections(
        cells: List<MemberCell>,
        myId: String,
        displayName: (MemberCell) -> String
    ): List<MemberSection> {
        val sorted = cells.sortedWith(
            compareBy<MemberCell> { it.first.userId != myId }
                .thenBy { displayName(it).lowercase() }
                .thenBy { it.first.userId }
        )
        val owners = sorted.filter { it.first.isOwner }
        val admins = sorted.filter {
            !it.first.isOwner && it.first.role == GroupMemberRow.ROLE_ADMIN
        }
        val members = sorted.filter {
            !it.first.isOwner && it.first.role != GroupMemberRow.ROLE_ADMIN
        }
        return listOf(
            MemberSection(GroupMemberRow.ROLE_OWNER, owners),
            MemberSection(GroupMemberRow.ROLE_ADMIN, admins),
            MemberSection(GroupMemberRow.ROLE_MEMBER, members)
        ).filter { it.cells.isNotEmpty() }
    }

    /**
     * Filters cells by display name (substring, full pinyin or
     * pinyin initials — §157.4), TChatID or username
     * (case-insensitive, substring). A blank query returns the
     * list untouched; no match returns an empty list and the UI
     * says so. Only the loaded roster is searched — the member
     * load fetches it in full, so there is no unloaded remainder
     * to promise.
     */
    fun filterMembers(
        cells: List<MemberCell>,
        query: String,
        displayName: (MemberCell) -> String
    ): List<MemberCell> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return cells
        return cells.filter { cell ->
            // §157.4: the display name matches by pinyin too
            // (§59.9 — full pinyin / initials, substring first).
            // The TChatID and username keys stay plain substring.
            Pinyin.matches(q, displayName(cell)) ||
                cell.second.shownTChatId.lowercase().contains(q) ||
                cell.second.username.lowercase().contains(q)
        }
    }
}
