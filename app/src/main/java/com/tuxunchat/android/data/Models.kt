package com.tuxunchat.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Row of the `profiles` table (see schema.sql). */
@Serializable
data class Profile(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("avatar_path") val avatarPath: String? = null,
    @SerialName("public_key") val publicKey: String = "",
    val activated: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null
) {
    val shownName: String
        get() = displayName.ifBlank { username }
}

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
