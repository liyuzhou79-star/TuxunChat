package com.tuxunchat.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Row of the `profiles` table (see schema.sql + schema-v2.sql). */
@Serializable
data class Profile(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("avatar_path") val avatarPath: String? = null,
    @SerialName("public_key") val publicKey: String = "",
    val activated: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    /**
     * Recovery-password-sealed identity backup (schema-v2 column).
     * Null on servers that have not run schema-v2 yet, and for
     * accounts that never uploaded a backup.
     */
    @SerialName("key_backup") val keyBackup: String? = null,
    /**
     * TChatID (schema-v6, rules replaced by schema-v7 §21): the
     * personal handle. The column is NULLABLE — an account whose
     * username never fit the format (or that registered before the
     * column existed) has NULL here, which means "not set yet".
     * This field must stay nullable: decoding an explicit NULL
     * into a non-null String throws and once trapped a real
     * account on the profile-retry screen (v2.0.2 field report).
     */
    @SerialName("tchat_id") val tchatId: String? = null,
    /** When the TChatID was last formally changed (schema-v7); drives the monthly rule. */
    @SerialName("tchat_id_changed_at") val tchatIdChangedAt: String? = null,
    /**
     * The one-line profile description (schema-v8, §23.3). NULL —
     * or the key absent entirely on a server that has not run
     * schema-v8 yet — means "no description"; the UI then shows
     * no line at all. Must stay nullable for the same reason as
     * [tchatId]: decoding an explicit NULL into a non-null field
     * throws and breaks profile loading.
     */
    val bio: String? = null,
    /**
     * The pat-a-pat suffix (schema-v10, §29.3): what friends see
     * after "patted you" — "X patted your <suffix>". NULL — or the
     * key absent entirely on a server that has not run schema-v10
     * yet — means "no suffix"; pats then render exactly as before.
     * Must stay nullable for the same reason as [tchatId].
     */
    @SerialName("pat_suffix") val patSuffix: String? = null,
    /**
     * Deactivated by the admin (schema-v11, §30.4): the gate keeps
     * the account out of the app until the admin restores it. The
     * key is absent entirely on a server that has not run
     * schema-v11 yet — the default false then applies, which is
     * exactly the pre-v11 behaviour. Must keep its default for the
     * same reason as [activated].
     */
    val deactivated: Boolean = false
) {
    val shownName: String
        get() = displayName.ifBlank { username }

    /** The handle to display: the TChatID, or the username while unset. */
    val shownTChatId: String
        get() = tchatId?.takeIf { it.isNotBlank() } ?: username

    /** The description to display (§23.3): null when unset or blank — no line is shown then. */
    val shownBio: String?
        get() = bio?.trim()?.takeIf { it.isNotEmpty() }

    /** The pat suffix to use (§29.3): null when unset or blank — pats render plain then. */
    val shownPatSuffix: String?
        get() = patSuffix?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * True while the current TChatID still counts as "not formally
     * set" — unset, or just the username mirrored in. Such an ID
     * can be set at any time and the change does not start the
     * monthly clock (§21.3).
     */
    val tchatIdIsDefault: Boolean
        get() = tchatId.isNullOrBlank() || tchatId == username

    /** yyyy-MM-dd of the next day a change is allowed, or null when changeable now. */
    val tchatIdNextChangeDate: String?
        get() = if (tchatIdIsDefault) {
            null
        } else {
            com.tuxunchat.android.util.TChatIdRules.nextChangeDate(tchatIdChangedAt)
        }

    /** True while the monthly cooldown (§21.3) still blocks a change. */
    val tchatIdLocked: Boolean
        get() = tchatIdNextChangeDate != null
}

/**
 * Insert body for a brand-new profile. Deliberately separate from
 * [Profile]: the insert must not mention `key_backup`, because on a
 * server that has not run schema-v2 yet the column does not exist
 * and PostgREST would reject the whole insert.
 */
@Serializable
data class ProfileInsert(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("public_key") val publicKey: String = ""
)

/**
 * Row of profile_secrets (schema-v5, audit B1): the recovery backup
 * blob, readable only by its owner. Deliberately NOT part of the
 * public [Profile] reads — other users' secrets are never selectable.
 */
@Serializable
data class ProfileSecret(
    @SerialName("user_id") val userId: String,
    @SerialName("key_backup") val keyBackup: String? = null
)

/** Parameters of the redeem_invite_code RPC. */
@Serializable
data class RedeemInviteParams(
    @SerialName("p_code") val code: String
)

/** Row of the `messages` table (see schema.sql). The body is always ciphertext. */
@Serializable
data class MessageRow(
    val id: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("recipient_id") val recipientId: String,
    val ciphertext: String,
    @SerialName("msg_type") val msgType: String = TYPE_TEXT,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("delivered_at") val deliveredAt: String? = null,
    @SerialName("read_at") val readAt: String? = null,
    /** Recall stamp (schema-v6); null while the message stands. */
    @SerialName("recalled_at") val recalledAt: String? = null
) {
    companion object {
        const val TYPE_TEXT = "text"
        const val TYPE_IMAGE = "image"
    }

    /** The other party of this message, from [myId]'s point of view. */
    fun peerId(myId: String): String =
        if (senderId == myId) recipientId else senderId
}

/** Insert body for a new message; id and timestamps are server-assigned. */
@Serializable
data class MessageInsert(
    @SerialName("sender_id") val senderId: String,
    @SerialName("recipient_id") val recipientId: String,
    val ciphertext: String,
    @SerialName("msg_type") val msgType: String = MessageRow.TYPE_TEXT
)

/** Row of the `friendships` table (see schema.sql). */
@Serializable
data class Friendship(
    @SerialName("requester_id") val requesterId: String,
    @SerialName("addressee_id") val addresseeId: String,
    val status: String = STATUS_PENDING,
    @SerialName("created_at") val createdAt: String? = null,
    /**
     * Moments permissions (schema-v10, §29.4), one flag per party
     * per direction. "block" = the setter does not let the other
     * party see the setter's moments; "hide" = the setter does not
     * want to see the other party's moments. All default false —
     * and the keys are simply absent on a server that has not run
     * schema-v10 yet, which decodes to the same "no gate" state.
     */
    @SerialName("moments_block_by_requester") val momentsBlockByRequester: Boolean = false,
    @SerialName("moments_block_by_addressee") val momentsBlockByAddressee: Boolean = false,
    @SerialName("moments_hide_by_requester") val momentsHideByRequester: Boolean = false,
    @SerialName("moments_hide_by_addressee") val momentsHideByAddressee: Boolean = false
) {
    companion object {
        const val STATUS_PENDING = "pending"
        const val STATUS_ACCEPTED = "accepted"
        const val STATUS_BLOCKED = "blocked"
    }

    /** The other party of this relation, from [myId]'s point of view. */
    fun otherId(myId: String): String =
        if (requesterId == myId) addresseeId else requesterId
}

/**
 * Insert body for a new friend request. Deliberately separate from
 * [Friendship] (same reason as [ProfileInsert]): the insert must
 * not mention the schema-v10 permission columns, because on a
 * server that has not run schema-v10 yet they do not exist and
 * PostgREST would reject the whole insert.
 */
@Serializable
data class FriendshipInsert(
    @SerialName("requester_id") val requesterId: String,
    @SerialName("addressee_id") val addresseeId: String,
    val status: String = Friendship.STATUS_PENDING
)

/** Row of the `moments` table (see schema-v2.sql). Body is plaintext, friends-only via RLS. */
@Serializable
data class Moment(
    val id: String,
    @SerialName("author_id") val authorId: String,
    val body: String = "",
    @SerialName("image_paths") val imagePaths: List<String> = emptyList(),
    @SerialName("created_at") val createdAt: String? = null,
    /** Who may read it (schema-v6): "public" = all friends, "private" = author only. */
    val visibility: String = VISIBILITY_PUBLIC,
    /** Optional video attachment (schema-v6 §18.8): bucket path + length. */
    @SerialName("video_path") val videoPath: String? = null,
    /**
     * The column was added without NOT NULL (schema-v6), so rows
     * can carry NULL — the model must be nullable too (§21.5 audit;
     * same failure class as Profile.tchatId).
     */
    @SerialName("video_duration_sec") val videoDurationSec: Int? = null,
    /** Friends reminded to look at this post (§18.8); they can read it too. */
    @SerialName("remind_user_ids") val remindUserIds: List<String> = emptyList()
) {
    companion object {
        const val VISIBILITY_PUBLIC = "public"
        const val VISIBILITY_PRIVATE = "private"
    }

    val isPrivate: Boolean get() = visibility == VISIBILITY_PRIVATE
}

/** Insert body for a new moment; id and timestamps are server-assigned. */
@Serializable
data class MomentInsert(
    @SerialName("author_id") val authorId: String,
    val body: String,
    @SerialName("image_paths") val imagePaths: List<String> = emptyList(),
    val visibility: String = Moment.VISIBILITY_PUBLIC,
    @SerialName("video_path") val videoPath: String? = null,
    @SerialName("video_duration_sec") val videoDurationSec: Int = 0,
    @SerialName("remind_user_ids") val remindUserIds: List<String> = emptyList()
)

/** Row of the `moment_likes` table (see schema-v2.sql). */
@Serializable
data class MomentLike(
    @SerialName("moment_id") val momentId: String,
    @SerialName("user_id") val userId: String,
    @SerialName("created_at") val createdAt: String? = null
)

/** Row of the `moment_comments` table (see schema-v2.sql). */
@Serializable
data class MomentComment(
    val id: String,
    @SerialName("moment_id") val momentId: String,
    @SerialName("author_id") val authorId: String,
    val body: String,
    @SerialName("created_at") val createdAt: String? = null
)

/** Insert body for a new comment on a moment. */
@Serializable
data class MomentCommentInsert(
    @SerialName("moment_id") val momentId: String,
    @SerialName("author_id") val authorId: String,
    val body: String
)

/** Row of the `groups` table (see schema-v3.sql). The id is client-generated. */
@Serializable
data class GroupRow(
    val id: String,
    // §35.1: the column is NOT NULL server-side, so this default
    // only fires for a payload that omits the column entirely.
    // It stays blank — display surfaces resolve the localized
    // generic label through GroupRow.displayName instead of a
    // hardcoded one baked into the model.
    val name: String = "",
    @SerialName("owner_id") val ownerId: String,
    @SerialName("created_at") val createdAt: String? = null,
    /** Group announcement (schema-v6); edited by the owner only. */
    val announcement: String = "",
    @SerialName("announcement_at") val announcementAt: String? = null,
    /** All-member mute (schema-v6 §18.7): plain members cannot post while on. */
    @SerialName("all_muted") val allMuted: Boolean = false
)

/** Insert body for a new group; identical shape to the row (client id). */
@Serializable
data class GroupInsert(
    val id: String,
    val name: String,
    @SerialName("owner_id") val ownerId: String
)

/** Row of the `group_members` table (see schema-v3.sql). */
@Serializable
data class GroupMemberRow(
    @SerialName("group_id") val groupId: String,
    @SerialName("user_id") val userId: String,
    val role: String = ROLE_MEMBER,
    @SerialName("joined_at") val joinedAt: String? = null,
    /** In-group nickname (schema-v6); blank means "use the global name". */
    val nickname: String = "",
    /** Member mute deadline (schema-v6 §18.7); null or past means free to post. */
    @SerialName("muted_until") val mutedUntil: String? = null
) {
    /** True while this member's mute deadline is still in the future. */
    fun isMuted(nowMs: Long): Boolean {
        val until = mutedUntil ?: return false
        val ms = runCatching { java.time.Instant.parse(until).toEpochMilli() }
            .getOrNull() ?: return false
        return ms > nowMs
    }

    companion object {
        const val ROLE_OWNER = "owner"
        const val ROLE_ADMIN = "admin"
        const val ROLE_MEMBER = "member"
    }

    val isOwner: Boolean get() = role == ROLE_OWNER
}

/** Row of the `group_keys` table: one member's wrapped copy of one key version. */
@Serializable
data class GroupKeyRow(
    @SerialName("group_id") val groupId: String,
    @SerialName("user_id") val userId: String,
    @SerialName("key_version") val keyVersion: Int,
    @SerialName("wrapped_key") val wrappedKey: String,
    @SerialName("wrapped_by") val wrappedBy: String,
    @SerialName("created_at") val createdAt: String? = null
)

/** Row of the `group_messages` table. The body is always ciphertext. Id is client-generated. */
@Serializable
data class GroupMessageRow(
    val id: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("sender_id") val senderId: String,
    val ciphertext: String,
    @SerialName("msg_type") val msgType: String = MessageRow.TYPE_TEXT,
    @SerialName("created_at") val createdAt: String? = null,
    /** Recall stamp (schema-v6); null while the message stands. */
    @SerialName("recalled_at") val recalledAt: String? = null
)

/** Insert body for a group message; identical shape to the row (client id). */
@Serializable
data class GroupMessageInsert(
    val id: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("sender_id") val senderId: String,
    val ciphertext: String,
    @SerialName("msg_type") val msgType: String = MessageRow.TYPE_TEXT
)
