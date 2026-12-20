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
     * The double-tap-avatar action verb (schema-v17, §76.5): a
     * [com.tuxunchat.android.util.PatVerbLogic] key choosing the
     * verb in "X <verb> Y" — the target's setting, like the suffix.
     * NULL — or the key absent entirely on a server that has not
     * run schema-v17 yet — means the default verb. Must stay
     * nullable for the same reason as [patSuffix].
     */
    @SerialName("pat_verb") val patVerb: String? = null,
    /**
     * Homepage music (schema-v20, §87.1): the title the owner
     * gave the song (NULL = unset), the `avatars`-bucket path of
     * the MP3 (NULL = no song — the capsule does not render),
     * the cover path (NULL = built-in note cover), and the
     * duration in seconds (parsed locally at upload; the capsule
     * and the player read it, never re-measure). All four must
     * stay nullable with defaults: decoding an explicit NULL into
     * a non-null field throws and breaks profile loading — the
     * same failure class as [tchatId].
     */
    @SerialName("music_title") val musicTitle: String? = null,
    @SerialName("music_path") val musicPath: String? = null,
    @SerialName("music_cover_path") val musicCoverPath: String? = null,
    @SerialName("music_duration_s") val musicDurationS: Int? = null,
    /**
     * Deactivated by the admin (schema-v11, §30.4): the gate keeps
     * the account out of the app until the admin restores it. The
     * key is absent entirely on a server that has not run
     * schema-v11 yet — the default false then applies, which is
     * exactly the pre-v11 behaviour. Must keep its default for the
     * same reason as [activated].
     */
    val deactivated: Boolean = false,
    /**
     * Gender (schema-v15, §59.8): 'male' / 'female' / null = not
     * shown. Absent on pre-v15 servers — nullable for the same
     * reason as [tchatId].
     */
    val gender: String? = null,
    /** Region (schema-v15, §59.8): free text, nullable like [gender]. */
    val region: String? = null,
    /**
     * Moments visibility time range (schema-v15, §59.7): 'all' /
     * '3d' / '1m' / '6m'. Defaults to 'all' when the key is absent
     * (pre-v15 server), which is exactly the historic behaviour.
     */
    @SerialName("moments_range") val momentsRange: String = RANGE_ALL,
    /** When my server-media usage first crossed the red line (schema-v15, §59.19). */
    @SerialName("media_over_since") val mediaOverSince: String? = null
) {
    companion object {
        const val RANGE_ALL = "all"
        const val RANGE_3D = "3d"
        const val RANGE_1M = "1m"
        const val RANGE_6M = "6m"
        const val GENDER_MALE = "male"
        const val GENDER_FEMALE = "female"
    }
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

    /** The pat verb key to snapshot (§76.5): always a known key, defaulting to "pat". */
    val shownPatVerb: String
        get() = com.tuxunchat.android.util.PatVerbLogic.normalize(patVerb)

    /** True while this profile has a homepage song (§87.1): the capsule renders exactly then. */
    val hasMusic: Boolean
        get() = !musicPath.isNullOrBlank()

    /** The song title to display (§87.1): the owner's name, or the file name without suffix. */
    val shownMusicTitle: String?
        get() {
            val named = musicTitle?.trim()?.takeIf { it.isNotEmpty() }
            if (named != null) return named
            val path = musicPath?.substringAfterLast('/') ?: return null
            return com.tuxunchat.android.data.MusicLogic.titleFromFileName(path)
        }

    /** The song length in seconds, or 0 while unset (§87.1). */
    val musicDurationSeconds: Int
        get() = (musicDurationS ?: 0).coerceAtLeast(0)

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
    @SerialName("recalled_at") val recalledAt: String? = null,
    /**
     * The recaller's rendered recall notice (schema-v15, §59.15),
     * snapshotted at recall time. Null for pre-v15 recalls — the
     * placeholder then renders from local default strings.
     */
    @SerialName("recall_note") val recallNote: String? = null,
    /** Burn-after-reading seconds snapshot (schema-v15, §59.16); null = no burn. */
    @SerialName("burn_seconds") val burnSeconds: Int? = null,
    /** Temp (screenshot-blocked) conversation id (schema-v15, §59.17); null = ordinary. */
    @SerialName("temp_id") val tempId: String? = null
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

/**
 * Insert body used only when the schema-v15 capability is live
 * (§59.16/§59.17): mentioning burn_seconds / temp_id against a
 * pre-v15 server would make PostgREST reject the whole insert,
 * so the plain [MessageInsert] stays the default path.
 */
@Serializable
data class MessageInsertV15(
    @SerialName("sender_id") val senderId: String,
    @SerialName("recipient_id") val recipientId: String,
    val ciphertext: String,
    @SerialName("msg_type") val msgType: String = MessageRow.TYPE_TEXT,
    @SerialName("burn_seconds") val burnSeconds: Int? = null,
    @SerialName("temp_id") val tempId: String? = null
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

/** Row of the `tcpay_wallets` table (schema-v19, §85.5). */
@Serializable
data class TcpayWalletRow(
    @SerialName("user_id") val userId: String,
    val balance: Long = 0,
    val welcomed: Boolean = false,
    @SerialName("updated_at") val updatedAt: String? = null
)

/** Row of the `tcpay_ledger` table (schema-v19, §85.5). Append-only by design. */
@Serializable
data class TcpayLedgerRow(
    val id: String,
    @SerialName("user_id") val userId: String,
    val delta: Long = 0,
    @SerialName("balance_after") val balanceAfter: Long = 0,
    val kind: String = "",
    @SerialName("ref_id") val refId: String? = null,
    val counterparty: String? = null,
    val note: String? = null,
    @SerialName("client_token") val clientToken: String? = null,
    @SerialName("created_at") val createdAt: String? = null
)

/** Row of the `tcpay_appreciation_settings` table (schema-v29, §121.18). */
@Serializable
data class TcpayAppreciationSettingsRow(
    @SerialName("user_id") val userId: String,
    @SerialName("copy_text") val copyText: String = "",
    val amounts: List<Int> = emptyList()
)

/** Row of the `tcpay_cosmetics_active` table (schema-v29, §121.17). */
@Serializable
data class TcpayCosmeticsActiveRow(
    @SerialName("user_id") val userId: String,
    @SerialName("cosmetic_key") val cosmeticKey: String = ""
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
    @SerialName("remind_user_ids") val remindUserIds: List<String> = emptyList(),
    /** Whole-body spoiler flag (schema-v15 addendum, §59.18). */
    val spoiler: Boolean = false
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
    @SerialName("remind_user_ids") val remindUserIds: List<String> = emptyList(),
    /** Whole-body spoiler flag (schema-v15 addendum, §59.18). */
    val spoiler: Boolean = false
)

/**
 * Row of the `shared_videos` table (schema-v15 §10, §59.24): the
 * short-video feed stores links and metadata only — the video
 * bytes and playback stay on the platform's own servers. The
 * shape is platform-extensible (platform + video id + original
 * URL); this version writes "youtube" only.
 */
@Serializable
data class SharedVideo(
    val id: String,
    @SerialName("author_id") val authorId: String,
    val platform: String = "youtube",
    @SerialName("video_id") val videoId: String,
    @SerialName("source_url") val sourceUrl: String = "",
    val title: String = "",
    @SerialName("thumb_url") val thumbUrl: String = "",
    @SerialName("created_at") val createdAt: String? = null
)

/** Insert body for a shared video; id and timestamps are server-assigned. */
@Serializable
data class SharedVideoInsert(
    @SerialName("author_id") val authorId: String,
    val platform: String,
    @SerialName("video_id") val videoId: String,
    @SerialName("source_url") val sourceUrl: String,
    val title: String = "",
    @SerialName("thumb_url") val thumbUrl: String = ""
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
    @SerialName("all_muted") val allMuted: Boolean = false,
    /** Burn-after-reading seconds for the whole group (schema-v15, §59.16); null = off. */
    @SerialName("burn_seconds") val burnSeconds: Int? = null,
    /** Who last set the group burn timer (schema-v15, §59.16). */
    @SerialName("burn_updated_by") val burnUpdatedBy: String? = null,
    /**
     * Owner switch "no AI bots may join" (schema-v32, §172.1).
     * Default false so a pre-v32 server payload without the
     * column decodes instead of crashing.
     */
    @SerialName("bot_join_blocked") val botJoinBlocked: Boolean = false,
    /**
     * A bot was unbound/deleted out of this group and the group
     * key still has to rotate (schema-v32, §172.2). The owner
     * or an admin opening the group rotates and clears it.
     */
    @SerialName("key_rotation_pending") val keyRotationPending: Boolean = false
)

/** Insert body for a new group; identical shape to the row (client id). */
@Serializable
data class GroupInsert(
    val id: String,
    val name: String,
    @SerialName("owner_id") val ownerId: String
)

/**
 * The group's current invite link (schema-v23 §92.2): the token
 * is the whole secret — the link text is just the
 * `tuxunchat://group/<token>` wrapper around it.
 */
@Serializable
data class GroupInviteLink(
    val token: String,
    @SerialName("created_at") val createdAt: String? = null
)

/**
 * What a link opener may know about the group (schema-v23
 * `group_invite_preview`, §92.2): name, size and owner name —
 * never the member list, never any message, never a key.
 * [myStatus] is pending / approved / rejected, or null when
 * the caller never applied; [isMember] is true once approved.
 */
@Serializable
data class GroupInvitePreview(
    @SerialName("group_id") val groupId: String,
    val name: String = "",
    @SerialName("member_count") val memberCount: Int = 0,
    @SerialName("owner_name") val ownerName: String = "",
    @SerialName("is_member") val isMember: Boolean = false,
    @SerialName("my_status") val myStatus: String? = null
)

/** Row of the `group_join_requests` table (schema-v23 §92.2). */
@Serializable
data class GroupJoinRequest(
    val id: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("user_id") val userId: String,
    val status: String = STATUS_PENDING,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("decided_by") val decidedBy: String? = null,
    @SerialName("decided_at") val decidedAt: String? = null
) {
    companion object {
        const val STATUS_PENDING = "pending"
        const val STATUS_APPROVED = "approved"
        const val STATUS_REJECTED = "rejected"
    }

    val isPending: Boolean get() = status == STATUS_PENDING
    val isApproved: Boolean get() = status == STATUS_APPROVED
    val isRejected: Boolean get() = status == STATUS_REJECTED
}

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

/**
 * Insert body for a `group_members` row (§83.2). The create /
 * invite paths used to insert the full [GroupMemberRow] — its
 * server-assigned fields (joined_at, nickname, muted_until)
 * rode along as null/default values and only stayed harmless
 * as long as the serializer omitted them. An insert body names
 * exactly the columns the client means to write; the rest is
 * the server's defaults (and the v13 insert trigger) to fill.
 */
@Serializable
data class GroupMemberInsert(
    @SerialName("group_id") val groupId: String,
    @SerialName("user_id") val userId: String,
    val role: String = GroupMemberRow.ROLE_MEMBER
)

/** Insert body for a `group_keys` row (§83.2); same reasoning
 *  as [GroupMemberInsert] — no created_at on the wire. */
@Serializable
data class GroupKeyInsert(
    @SerialName("group_id") val groupId: String,
    @SerialName("user_id") val userId: String,
    @SerialName("key_version") val keyVersion: Int,
    @SerialName("wrapped_key") val wrappedKey: String,
    @SerialName("wrapped_by") val wrappedBy: String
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
    @SerialName("recalled_at") val recalledAt: String? = null,
    /** Recaller's rendered recall notice (schema-v15, §59.15); see MessageRow. */
    @SerialName("recall_note") val recallNote: String? = null,
    /** Burn-after-reading seconds snapshot (schema-v15, §59.16); null = no burn. */
    @SerialName("burn_seconds") val burnSeconds: Int? = null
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

/** Group insert body with the v15 burn snapshot (§59.16); see MessageInsertV15. */
@Serializable
data class GroupMessageInsertV15(
    val id: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("sender_id") val senderId: String,
    val ciphertext: String,
    @SerialName("msg_type") val msgType: String = MessageRow.TYPE_TEXT,
    @SerialName("burn_seconds") val burnSeconds: Int? = null
)

/** Row of the `statuses` table (schema-v15, §59.13). */
@Serializable
data class StatusRow(
    val id: String,
    @SerialName("author_id") val authorId: String,
    val emoji: String = "",
    val body: String = "",
    @SerialName("image_path") val imagePath: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    /** Whole-body spoiler flag (schema-v15 addendum, §59.18). */
    val spoiler: Boolean = false
)

/** Insert body for a new status; id and created_at are server-assigned. */
@Serializable
data class StatusInsert(
    @SerialName("author_id") val authorId: String,
    val emoji: String,
    val body: String,
    @SerialName("image_path") val imagePath: String? = null,
    @SerialName("expires_at") val expiresAt: String,
    /** Whole-body spoiler flag (schema-v15 addendum, §59.18). */
    val spoiler: Boolean = false
)

/** Row of the `status_likes` table (schema-v15, §59.13). */
@Serializable
data class StatusLike(
    @SerialName("status_id") val statusId: String,
    @SerialName("user_id") val userId: String,
    @SerialName("created_at") val createdAt: String? = null
)

/** Row of the `status_comments` table (schema-v15, §59.13). */
@Serializable
data class StatusComment(
    val id: String,
    @SerialName("status_id") val statusId: String,
    @SerialName("author_id") val authorId: String,
    val body: String,
    @SerialName("created_at") val createdAt: String? = null
)

/** Insert body for a status comment. */
@Serializable
data class StatusCommentInsert(
    @SerialName("status_id") val statusId: String,
    @SerialName("author_id") val authorId: String,
    val body: String
)

/** Row of the `temp_convs` table (schema-v15, §59.17). */
@Serializable
data class TempConvRow(
    val id: String,
    @SerialName("user_a") val userA: String,
    @SerialName("user_b") val userB: String,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("allow_save_a") val allowSaveA: Boolean = false,
    @SerialName("allow_save_b") val allowSaveB: Boolean = false
) {
    fun peerId(myId: String): String = if (userA == myId) userB else userA

    /** Whether the OTHER party allows me to save their images. */
    fun peerAllowsSave(myId: String): Boolean =
        if (userA == myId) allowSaveB else allowSaveA

    /** Whether I allow the other party to save my images. */
    fun myAllowSave(myId: String): Boolean =
        if (userA == myId) allowSaveA else allowSaveB
}

/** Insert body for a temp conversation. */
@Serializable
data class TempConvInsert(
    @SerialName("user_a") val userA: String,
    @SerialName("user_b") val userB: String,
    @SerialName("expires_at") val expiresAt: String
)

/** Row of the `conv_burn` table (schema-v15, §59.16): the pair's current burn timer. */
@Serializable
data class ConvBurnRow(
    @SerialName("low_id") val lowId: String,
    @SerialName("high_id") val highId: String,
    val seconds: Int = 0,
    @SerialName("updated_by") val updatedBy: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null
)

/** Upsert body for `conv_burn` (updated_at is server-stamped). */
@Serializable
data class ConvBurnUpsert(
    @SerialName("low_id") val lowId: String,
    @SerialName("high_id") val highId: String,
    val seconds: Int,
    @SerialName("updated_by") val updatedBy: String
)

/** Row of the `conv_wipes` table (schema-v15, §59.14). */
@Serializable
data class ConvWipeRow(
    @SerialName("low_id") val lowId: String,
    @SerialName("high_id") val highId: String,
    @SerialName("wiped_by") val wipedBy: String,
    @SerialName("wiped_at") val wipedAt: String? = null
)
