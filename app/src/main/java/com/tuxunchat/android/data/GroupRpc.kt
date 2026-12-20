package com.tuxunchat.android.data

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Parameter assembly for the group-management RPCs (audit D2,
 * design card §32.2).
 *
 * The schema-v6 SECURITY DEFINER functions take named parameters
 * and PostgREST matches arguments BY NAME: a wrong name is not a
 * partial call, it is an error — and for two years the app sent
 * `p_group`/`p_user` where the functions declare
 * `p_group_id`/`p_user_id`/`p_new_owner`, so all four management
 * operations failed silently from the day they shipped. Every RPC
 * parameter object is built here, in one pure place, so the unit
 * tests can pin the exact name sets against the schema signatures:
 *
 * - group_set_announcement(p_group, p_text) — the one function
 *   whose short names were always right; kept as-is.
 * - group_set_member_role(p_group_id, p_user_id, p_role)
 * - group_set_member_mute(p_group_id, p_user_id, p_until)
 * - group_set_all_muted(p_group_id, p_muted)
 * - group_transfer_ownership(p_group_id, p_new_owner)
 */
object GroupRpcParams {

    fun announcement(groupId: String, text: String): JsonObject =
        buildJsonObject {
            put("p_group", groupId)
            put("p_text", text)
        }

    fun memberRole(groupId: String, userId: String, role: String): JsonObject =
        buildJsonObject {
            put("p_group_id", groupId)
            put("p_user_id", userId)
            put("p_role", role)
        }

    /**
     * Mute or unmute. `p_until` has NO default in the schema, so
     * unmuting must still send it — as an explicit JSON null —
     * instead of omitting the key (omission is the same by-name
     * error class as D2 itself).
     */
    fun memberMute(groupId: String, userId: String, untilMs: Long?): JsonObject =
        buildJsonObject {
            put("p_group_id", groupId)
            put("p_user_id", userId)
            if (untilMs != null) {
                put(
                    "p_until",
                    java.time.Instant.ofEpochMilli(untilMs).toString()
                )
            } else {
                put("p_until", JsonNull)
            }
        }

    fun allMuted(groupId: String, muted: Boolean): JsonObject =
        buildJsonObject {
            put("p_group_id", groupId)
            put("p_muted", muted)
        }

    fun transferOwnership(groupId: String, newOwnerId: String): JsonObject =
        buildJsonObject {
            put("p_group_id", groupId)
            put("p_new_owner", newOwnerId)
        }

    /** set_group_burn(p_group, p_seconds) — schema-v15 (§59.16). */
    fun setBurn(groupId: String, seconds: Int): JsonObject =
        buildJsonObject {
            put("p_group", groupId)
            put("p_seconds", seconds)
        }

    /** burn_expire_group_message(p_id) — schema-v15 (§59.16). */
    fun burnExpire(messageId: String): JsonObject =
        buildJsonObject {
            put("p_id", messageId)
        }

    /** group_set_bot_join_blocked(p_group_id, p_blocked) — schema-v32 (§172.1). */
    fun botJoinBlocked(groupId: String, blocked: Boolean): JsonObject =
        buildJsonObject {
            put("p_group_id", groupId)
            put("p_blocked", blocked)
        }

    /** group_clear_rotation_pending(p_group_id) — schema-v32 (§172.2). */
    fun clearRotationPending(groupId: String): JsonObject =
        buildJsonObject {
            put("p_group_id", groupId)
        }

    /** txbot_is_bot(p_user_id) — schema-v32 (§172.3). */
    fun txbotIsBot(userId: String): JsonObject =
        buildJsonObject {
            put("p_user_id", userId)
        }

    /** txbot_group_bots(p_group_id) — schema-v32 (§172.3). */
    fun txbotGroupBots(groupId: String): JsonObject =
        buildJsonObject {
            put("p_group_id", groupId)
        }
}

/**
 * Parameter assembly for the group-invite RPCs (design card
 * §92.2, schema-v23). Same rule as [GroupRpcParams]: PostgREST
 * matches arguments BY NAME, so the exact name sets are pinned
 * here and in the unit tests.
 *
 * - group_invite_link(p_group, p_regenerate)
 * - group_invite_preview(p_token)
 * - group_join_apply(p_token)
 * - group_join_decide(p_request_id, p_approve)
 */
object GroupInviteRpcParams {

    fun inviteLink(groupId: String, regenerate: Boolean): JsonObject =
        buildJsonObject {
            put("p_group", groupId)
            put("p_regenerate", regenerate)
        }

    fun invitePreview(token: String): JsonObject =
        buildJsonObject {
            put("p_token", token)
        }

    fun joinApply(token: String): JsonObject =
        buildJsonObject {
            put("p_token", token)
        }

    fun joinDecide(requestId: String, approve: Boolean): JsonObject =
        buildJsonObject {
            put("p_request_id", requestId)
            put("p_approve", approve)
        }
}

/**
 * Parameter assembly for group creation via RPC (design card
 * §119, schema-v25). The SECURITY DEFINER function
 * create_group_with_members(p_name, p_member_ids) inserts the
 * group row and the member rows in one call, so the RLS policy
 * on group_members no longer blocks creation (the owner's
 * real-device report of 2026-12-03: picking members and
 * tapping create died on the member insert). Same by-name rule
 * as [GroupRpcParams]: the exact name set is pinned here and
 * in the unit tests. The owner is NOT in p_member_ids — the
 * function takes auth.uid() as the owner itself.
 */
object GroupCreateRpcParams {

    fun createGroup(name: String, memberIds: List<String>): JsonObject =
        buildJsonObject {
            put("p_name", name)
            putJsonArray("p_member_ids") {
                memberIds.forEach { add(it) }
            }
        }
}

/** Why a group-management RPC failed, in user-presentable classes. */
enum class GroupAdminFailure {
    NETWORK, NO_PERMISSION, NOT_MEMBER,

    /** The RPC is not on the server yet — "the server still needs one step" (§172.1). */
    RPC_MISSING,
    UNKNOWN
}

/**
 * Classifies a group-management RPC failure (audit D2: failures
 * must leave a diagnosable trace, not a bare false). The schema
 * functions raise plain-English exceptions; PostgREST surfaces
 * them in the error text.
 */
object GroupAdminFailureLogic {

    fun classify(errorText: String?, isIoError: Boolean): GroupAdminFailure {
        val text = errorText.orEmpty().lowercase()
        if (isIoError ||
            text.contains("unable to resolve host") ||
            text.contains("unknownhost") ||
            text.contains("timeout") ||
            text.contains("timed out") ||
            text.contains("connection") ||
            text.contains("network") ||
            text.contains("ssl")
        ) {
            return GroupAdminFailure.NETWORK
        }
        // §172.1: a schema-v32 RPC the server does not have yet
        // answers PGRST202 / "could not find the function" — the
        // honest server-step class, never a generic failure.
        if (text.contains("pgrst202") ||
            text.contains("could not find the function") ||
            text.contains("schema cache")
        ) {
            return GroupAdminFailure.RPC_MISSING
        }
        if (text.contains("not a group member") ||
            text.contains("new owner must be a group member")
        ) {
            return GroupAdminFailure.NOT_MEMBER
        }
        if (text.contains("only the group owner") ||
            text.contains("only owner or admin") ||
            text.contains("txbot: protected group column") ||
            text.contains("no permission to mute") ||
            text.contains("group owner cannot be muted") ||
            text.contains("permission denied")
        ) {
            return GroupAdminFailure.NO_PERMISSION
        }
        return GroupAdminFailure.UNKNOWN
    }
}
