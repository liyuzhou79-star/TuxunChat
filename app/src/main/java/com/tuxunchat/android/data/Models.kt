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
    @SerialName("key_backup") val keyBackup: String? = null
) {
    val shownName: String
        get() = displayName.ifBlank { username }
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
    @SerialName("read_at") val readAt: String? = null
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
    @SerialName("created_at") val createdAt: String? = null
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

/** Row of the `moments` table (see schema-v2.sql). Body is plaintext, friends-only via RLS. */
@Serializable
data class Moment(
    val id: String,
    @SerialName("author_id") val authorId: String,
    val body: String = "",
    @SerialName("image_paths") val imagePaths: List<String> = emptyList(),
    @SerialName("created_at") val createdAt: String? = null
)

/** Insert body for a new moment; id and timestamps are server-assigned. */
@Serializable
data class MomentInsert(
    @SerialName("author_id") val authorId: String,
    val body: String,
    @SerialName("image_paths") val imagePaths: List<String> = emptyList()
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
    val name: String = "群聊",
    @SerialName("owner_id") val ownerId: String,
    @SerialName("created_at") val createdAt: String? = null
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
    @SerialName("joined_at") val joinedAt: String? = null
) {
    companion object {
        const val ROLE_OWNER = "owner"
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
    @SerialName("created_at") val createdAt: String? = null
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
