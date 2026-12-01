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
