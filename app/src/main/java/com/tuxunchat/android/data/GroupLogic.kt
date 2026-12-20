package com.tuxunchat.android.data

import com.tuxunchat.android.R
import com.tuxunchat.android.util.Str
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/**
 * The name to show for this group (§35.1): the row's own name, or —
 * when a payload ever arrives without one (the column is NOT NULL
 * server-side, so this is belt-and-braces) — the localized generic
 * label, the same fallback the group notification title uses.
 * Display surfaces read this, never [GroupRow.name] directly; the
 * one exception is the rename field, which edits the raw value.
 */
val GroupRow.displayName: String
    get() = name.ifBlank {
        Str.get(R.string.notif_group_fallback).ifEmpty { "群聊" }
    }

/**
 * One group message as kept on this device. Only the ciphertext is
 * stored — plaintext exists in memory while the UI shows it.
 * Unlike one-to-one messages there are no server receipts in v1
 * (design card §10): a message is sending, failed, or sent.
 */
@Serializable
data class LocalGroupMessage(
    val id: String,
    val groupId: String,
    val senderId: String,
    val msgType: String = MessageRow.TYPE_TEXT,
    val ciphertext: String,
    val createdAt: String,
    val createdMs: Long,
    /** Recall stamp (schema-v6); when set the row renders as a recall system line. */
    val recalledAt: String? = null,
    /** Recaller's notice parts (schema-v15, §59.15); see RecallNoteLogic. */
    val recallNote: String? = null,
    /** Burn-after-reading seconds snapshot (schema-v15, §59.16); null = no burn. */
    val burnSeconds: Int? = null,
    /**
     * When *I* first had this burn message in front of me (the
     * group was marked read with it present), stamped by
     * GroupStore.markRead (§60 F1). Local-only: never sent to the
     * server, preserved across merges. Null = I have not read it
     * yet, and an unread burn message never burns.
     */
    val burnSeenMs: Long? = null,
    val pending: Boolean = false,
    val failed: Boolean = false
) {
    fun isMine(myId: String): Boolean = senderId == myId

    /** Voice rows are msg_type 'image' with a gaud1:/gaud2: prefix (§11.3, §12.3). */
    fun isVoice(): Boolean =
        msgType == MessageRow.TYPE_IMAGE &&
            com.tuxunchat.android.crypto.MessageCrypto.isGroupVoicePayload(ciphertext)

    /** Video rows are msg_type 'image' with a gvid1:/gvid2: prefix (§13.1). */
    fun isVideo(): Boolean =
        msgType == MessageRow.TYPE_IMAGE &&
            com.tuxunchat.android.crypto.MessageCrypto.isGroupVideoPayload(ciphertext)

    /** Custom-sticker rows are msg_type 'image' with a gstk1: prefix (§17.6). */
    fun isSticker(): Boolean =
        msgType == MessageRow.TYPE_IMAGE &&
            com.tuxunchat.android.crypto.MessageCrypto.isGroupStickerPayload(ciphertext)

    fun isImage(): Boolean =
        msgType == MessageRow.TYPE_IMAGE && !isVoice() && !isVideo() && !isSticker()

    /** A recalled row shows the recall system line instead of its content. */
    val isRecalled: Boolean get() = recalledAt != null
}

/**
 * Pure group logic: row conversion, the permission matrix of design
 * card §10, group-key version bookkeeping, wrap-gap detection for the
 * self-healing re-wrap, unread counting and conversation aggregation.
 * Everything here is unit-tested; the repository and the RLS rules in
 * schema-v3.sql enforce the same rules on their side.
 */
object GroupLogic {

    // ---- conversion ----

    fun toLocal(row: GroupMessageRow): LocalGroupMessage = LocalGroupMessage(
        id = row.id,
        groupId = row.groupId,
        senderId = row.senderId,
        msgType = row.msgType,
        ciphertext = row.ciphertext,
        createdAt = row.createdAt ?: "",
        createdMs = ChatLogic.parseIsoMs(row.createdAt),
        recalledAt = row.recalledAt,
        recallNote = row.recallNote,
        burnSeconds = row.burnSeconds
    )

    /** A server row always wins over a local pending copy of itself. */
    fun mergeRow(local: LocalGroupMessage, row: GroupMessageRow): LocalGroupMessage {
        val server = toLocal(row)
        return local.copy(
            ciphertext = server.ciphertext,
            msgType = server.msgType,
            createdAt = server.createdAt,
            createdMs = server.createdMs,
            recalledAt = local.recalledAt ?: server.recalledAt,
            recallNote = local.recallNote ?: server.recallNote,
            burnSeconds = local.burnSeconds ?: server.burnSeconds,
            burnSeenMs = local.burnSeenMs,
            pending = false,
            failed = false
        )
    }

    /**
     * The moment a group burn message's countdown starts FOR ME
     * (§59.16 as corrected by §60 F1): my own messages count from
     * creation (I saw them when I sent them); other people's
     * count from when I first read them ([LocalGroupMessage
     * .burnSeenMs]). Null = no countdown yet — an unread message
     * never burns unseen.
     */
    fun burnAnchorMs(message: LocalGroupMessage, myId: String): Long? =
        if (message.senderId == myId) {
            message.createdMs.takeIf { it > 0L }
        } else {
            message.burnSeenMs
        }

    /** True when [message]'s burn countdown (see [burnAnchorMs]) has run out by [nowMs]. */
    fun burnExpired(message: LocalGroupMessage, myId: String, nowMs: Long): Boolean {
        val burn = message.burnSeconds ?: return false
        val anchor = burnAnchorMs(message, myId) ?: return false
        return anchor + burn * 1000L <= nowMs
    }

    // ---- permission matrix (design card §10, mirrored by RLS) ----

    fun isOwner(group: GroupRow, myId: String): Boolean = group.ownerId == myId

    fun isMember(members: List<GroupMemberRow>, myId: String): Boolean =
        members.any { it.userId == myId }

    /** Any current member may invite their friends. */
    fun canInvite(members: List<GroupMemberRow>, myId: String): Boolean =
        isMember(members, myId)

    /**
     * Who reviews link applications (§92.1): the owner, or a
     * member whose role is admin. A plain member may share the
     * link (any member can generate it) but never approves.
     * Mirrors the server-side `is_group_admin` in schema-v23.
     */
    fun canReviewJoinRequests(
        group: GroupRow,
        members: List<GroupMemberRow>,
        myId: String
    ): Boolean {
        if (isOwner(group, myId)) return true
        return members.any {
            it.userId == myId && it.role == GroupMemberRow.ROLE_ADMIN
        }
    }

    /** Only the owner renames the group. */
    fun canRename(group: GroupRow, myId: String): Boolean = isOwner(group, myId)

    /**
     * Who may remove a member (§93.2): the owner may remove any
     * member but themselves (the owner dissolves instead); an
     * admin may remove plain members only — not the owner, not
     * another admin, not themselves. A plain member removes
     * nobody. Mirrors the server-side `group_members_delete`
     * policy in schema-v24 (which the client gate alone must
     * never outrun: pre-v24 the server still refuses admins).
     */
    fun canKick(group: GroupRow, members: List<GroupMemberRow>, myId: String, targetId: String): Boolean {
        if (targetId == myId) return false
        val target = members.firstOrNull { it.userId == targetId } ?: return false
        if (isOwner(group, myId)) return true
        val myRole = members.firstOrNull { it.userId == myId }?.role
        if (myRole == GroupMemberRow.ROLE_ADMIN) {
            return target.role == GroupMemberRow.ROLE_MEMBER
        }
        return false
    }

    /**
     * Who may mute a member (§97.5): the same shape as [canKick]
     * with one extra bar — the owner themselves can never be
     * muted (the server raises on it too, in
     * `group_set_member_mute`). The owner mutes anyone but
     * themselves; an admin mutes plain members only; a plain
     * member mutes nobody. The "until lifted" duration rides the
     * same RPC and the same matrix — it is a duration, not a
     * separate permission.
     */
    fun canMute(group: GroupRow, members: List<GroupMemberRow>, myId: String, targetId: String): Boolean {
        if (targetId == myId) return false
        val target = members.firstOrNull { it.userId == targetId } ?: return false
        if (target.role == GroupMemberRow.ROLE_OWNER) return false
        if (isOwner(group, myId)) return true
        val myRole = members.firstOrNull { it.userId == myId }?.role
        if (myRole == GroupMemberRow.ROLE_ADMIN) {
            return target.role == GroupMemberRow.ROLE_MEMBER
        }
        return false
    }

    /** Invitation applications refresh themselves while the review page is open (§93.4). */
    const val JOIN_REQUESTS_POLL_MS = 20_000L

    /** Ordinary members may leave any time; the owner cannot leave, only dissolve. */
    fun canLeave(group: GroupRow, members: List<GroupMemberRow>, myId: String): Boolean =
        isMember(members, myId) && !isOwner(group, myId)

    /** Only the owner dissolves the group. */
    fun canDissolve(group: GroupRow, myId: String): Boolean = isOwner(group, myId)

    /**
     * Whether [senderId]'s @所有人 counts (§59.4): only the
     * owner's and the admins' do — a plain member's mention-all
     * flag is inert, and a sender who is not on the roster at
     * all (already removed, or a roster that failed to load)
     * never counts. This is the one rule both mention-detection
     * paths (live and catch-up) judge by.
     */
    fun senderMayMentionAll(
        members: List<GroupMemberRow>,
        senderId: String
    ): Boolean {
        val sender = members.firstOrNull { it.userId == senderId } ?: return false
        return sender.isOwner || sender.role == GroupMemberRow.ROLE_ADMIN
    }

    /**
     * Locally known groups I no longer hold a membership row
     * for (§72 F3): the offline kick/dissolution leftovers a
     * successful membership refresh reconciles away. A pure set
     * difference — the caller only runs it after the membership
     * query has actually succeeded.
     */
    fun staleLocalGroups(
        knownGroupIds: Set<String>,
        memberGroupIds: Set<String>
    ): Set<String> = knownGroupIds - memberGroupIds

    /**
     * §168 P0: fold one freshly fetched group row into the cached
     * group list. Ownership transfer changes groups.owner_id on
     * the server, but the new owner only receives a group_members
     * UPDATE — without this merge the cached row keeps naming the
     * old owner and every owner-gated surface stays locked for
     * the new owner until a full refresh. Same-id rows are
     * replaced in place (list order untouched); an unknown id is
     * appended so a just-joined group is never dropped.
     */
    fun mergeRefreshedGroup(
        groups: List<GroupRow>,
        fresh: GroupRow
    ): List<GroupRow> =
        if (groups.any { it.id == fresh.id }) {
            groups.map { if (it.id == fresh.id) fresh else it }
        } else {
            groups + fresh
        }

    // ---- key version bookkeeping ----

    /**
     * The version new messages are encrypted under: the highest one I
     * actually hold. (If the group rotated past me, my messages stay
     * readable by everyone who kept the older keys; the missing copy
     * for me is healed separately — sending must not block on it.)
     */
    fun pickEncryptVersion(heldVersions: Set<Int>): Int? = heldVersions.maxOrNull()

    /** Every version I hold gets wrapped for a new member, so they can read the full history. */
    fun versionsToWrapForNewMember(heldVersions: Set<Int>): List<Int> =
        heldVersions.sorted()

    /** The next version number for a rotation: one past the highest anyone has issued. */
    fun nextRotationVersion(knownVersions: Collection<Int>): Int =
        (knownVersions.maxOrNull() ?: 0) + 1

    /**
     * Members who have no wrapped copy of [version] yet — the gap the
     * self-healing re-wrap fills whenever a key holder opens the group.
     */
    fun membersMissingWrap(
        memberIds: Collection<String>,
        keyRows: List<GroupKeyRow>,
        version: Int
    ): Set<String> {
        val covered = keyRows.filter { it.keyVersion == version }
            .map { it.userId }
            .toSet()
        return memberIds.filter { it !in covered }.toSet()
    }

    /** Versions present in the server rows for this group. */
    fun knownVersions(keyRows: List<GroupKeyRow>): Set<Int> =
        keyRows.map { it.keyVersion }.toSet()

    // ---- unread & conversation aggregation ----

    /** Incoming group messages newer than my read watermark. My own never count. */
    fun groupUnread(
        messages: List<LocalGroupMessage>,
        groupId: String,
        myId: String,
        lastReadMs: Long,
        // §147 F2b: data rows (poll votes / chain rows / group edits)
        // are not new messages — they never count unread.
        dataRowIds: Set<String> = emptySet()
    ): Int = messages.count {
        it.groupId == groupId && it.senderId != myId &&
            it.id !in dataRowIds && it.createdMs > lastReadMs
    }

    fun totalGroupUnread(
        messages: List<LocalGroupMessage>,
        myId: String,
        lastReadMs: Map<String, Long>,
        // §147 F2b: see [groupUnread].
        dataRowIds: Set<String> = emptySet()
    ): Int = messages
        .map { it.groupId }
        .distinct()
        .sumOf { groupUnread(messages, it, myId, lastReadMs[it] ?: 0L, dataRowIds) }

    /** Navigation-badge share of group unread: muted groups are left out (§11.4). */
    fun totalGroupUnreadBadge(
        messages: List<LocalGroupMessage>,
        myId: String,
        lastReadMs: Map<String, Long>,
        convStates: Map<String, ConvState>,
        // §147 F2b: see [groupUnread].
        dataRowIds: Set<String> = emptySet()
    ): Int = messages
        .map { it.groupId }
        .distinct()
        .filter { convStates[it]?.muted != true }
        .sumOf {
            // §154 F1: a deleted group conversation's old unread
            // never badges — the row is gone, so a share for it
            // could never be reconciled with anything on screen.
            // The hide moment raises the watermark like a read
            // stamp; messages newer than it still count and the
            // row resurfaces with them.
            groupUnread(
                messages, it, myId,
                maxOf(lastReadMs[it] ?: 0L, convStates[it]?.hiddenUntilMs ?: 0L),
                dataRowIds
            )
        } +
        convStates.entries.count { (groupId, state) ->
            // §99.1: a group marked unread badges 1 even with no
            // genuinely unread rows — but only when it has a visible
            // message and no real unread (those are counted above).
            // §147 F2b: a data row alone is not a visible message.
            state.markedUnread && state.muted != true &&
                groupUnread(messages, groupId, myId, lastReadMs[groupId] ?: 0L, dataRowIds) == 0 &&
                messages.any {
                    it.groupId == groupId && it.id !in dataRowIds &&
                        it.createdMs > state.hiddenUntilMs
                }
        }

    // ---- chat timeline (same separator rules as the one-to-one timeline) ----

    sealed interface GroupTimelineItem {
        val key: String

        data class Separator(val label: String, val atMs: Long) : GroupTimelineItem {
            override val key: String get() = "gsep-$atMs"
        }

        data class Entry(val message: LocalGroupMessage) : GroupTimelineItem {
            override val key: String get() = "gmsg-${message.id}"
        }
    }

    private const val GAP_MS = 5 * 60 * 1000L

    /** Input must be sorted oldest first. */
    fun buildTimeline(
        messagesAsc: List<LocalGroupMessage>,
        zone: ZoneId,
        nowMs: Long,
        // Audit W3: same localized labels as the one-to-one timeline.
        labels: ChatLogic.TimeLabels = ChatLogic.TimeLabels()
    ): List<GroupTimelineItem> {
        val items = mutableListOf<GroupTimelineItem>()
        var previous: LocalGroupMessage? = null
        for (message in messagesAsc) {
            val prev = previous
            val needSeparator = prev == null ||
                message.createdMs - prev.createdMs > GAP_MS ||
                dayOf(message.createdMs, zone) != dayOf(prev.createdMs, zone)
            if (needSeparator) {
                items += GroupTimelineItem.Separator(
                    label = ChatLogic.separatorLabel(message.createdMs, zone, nowMs, labels),
                    atMs = message.createdMs
                )
            }
            items += GroupTimelineItem.Entry(message)
            previous = message
        }
        return items
    }

    private fun dayOf(epochMs: Long, zone: ZoneId) =
        Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

    data class GroupConversationSummary(
        val groupId: String,
        val lastMessage: LocalGroupMessage,
        val unread: Int,
        val pinned: Boolean
    )

    /**
     * One summary per group that has visible messages: pinned first,
     * then newest first — same ordering as the one-to-one list, so the
     * two can be merged by timestamp. A group hidden with "delete
     * conversation" only returns with a newer message.
     */
    fun buildGroupConversations(
        messages: List<LocalGroupMessage>,
        myId: String,
        lastReadMs: Map<String, Long>,
        convStates: Map<String, ConvState>,
        // §147 F2b: data rows (poll votes / chain rows / group edits)
        // are not new messages — they must not lift the group to the
        // top or count unread. Filtered out of `visible` before the
        // last row is picked; a group with only data rows yields no row.
        dataRowIds: Set<String> = emptySet()
    ): List<GroupConversationSummary> {
        val byGroup = messages.groupBy { it.groupId }
        val summaries = byGroup.mapNotNull { (groupId, msgs) ->
            val state = convStates[groupId] ?: ConvState()
            val visible = msgs.filter {
                it.createdMs > state.hiddenUntilMs && it.id !in dataRowIds
            }
            if (visible.isEmpty()) return@mapNotNull null
            val last = visible.maxWithOrNull(
                compareBy<LocalGroupMessage> { it.createdMs }.thenBy { it.id }
            ) ?: return@mapNotNull null
            GroupConversationSummary(
                groupId = groupId,
                lastMessage = last,
                // §99.1: marked-unread badges 1 on top of real unread.
                unread = maxOf(
                    groupUnread(visible, groupId, myId, lastReadMs[groupId] ?: 0L, dataRowIds),
                    if (state.markedUnread) 1 else 0
                ),
                pinned = state.pinned
            )
        }
        return summaries.sortedWith(
            compareByDescending<GroupConversationSummary> { it.pinned }
                .thenByDescending { it.lastMessage.createdMs }
                .thenBy { it.groupId }
        )
    }

    /** One group two people share, with its member count and member ids (§37.2). */
    data class CommonGroup(
        val group: GroupRow,
        val memberCount: Int,
        val memberIds: List<String>
    )

    /**
     * Common groups of me and one peer (§37.2), assembled locally
     * from three already-fetched inputs — my group list, the peer's
     * group ids (one batched query upstream), and the member rows
     * of the shared groups (one batched query upstream). Keeps the
     * order of [myGroups] (name order). The intersection is capped
     * at [limit] as a defensive bound; the member count is the
     * number of fetched rows for that group.
     */
    fun commonGroups(
        myGroups: List<GroupRow>,
        peerGroupIds: Set<String>,
        memberRows: List<GroupMemberRow>,
        limit: Int = 100
    ): List<CommonGroup> {
        val rowsByGroup = memberRows.groupBy { it.groupId }
        return myGroups
            .filter { it.id in peerGroupIds }
            .take(limit)
            .map { group ->
                val rows = rowsByGroup[group.id].orEmpty()
                CommonGroup(
                    group = group,
                    memberCount = rows.size,
                    memberIds = rows.map { it.userId }
                )
            }
    }
}
