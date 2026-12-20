package com.tuxunchat.android.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit D2 (§32.2): the group-management RPCs failed silently from
 * v2.0.0 on because PostgREST binds parameters BY NAME and the app
 * sent the wrong names. These tests pin the exact parameter-name
 * set of every builder to the schema signatures in
 * schema-v6-policies.sql, so a rename on either side breaks the
 * build here instead of breaking group management on devices.
 */
class GroupRpcParamsTest {

    @Test
    fun announcementUsesSchemaNames() {
        val params = GroupRpcParams.announcement("g1", "hello")
        assertEquals(setOf("p_group", "p_text"), params.keys)
        assertEquals("g1", (params["p_group"] as JsonPrimitive).content)
        assertEquals("hello", (params["p_text"] as JsonPrimitive).content)
    }

    @Test
    fun memberRoleUsesSchemaNames() {
        val params = GroupRpcParams.memberRole("g1", "u1", "admin")
        assertEquals(setOf("p_group_id", "p_user_id", "p_role"), params.keys)
        assertEquals("admin", (params["p_role"] as JsonPrimitive).content)
    }

    @Test
    fun memberMuteSendsUntilAsIsoInstant() {
        val params = GroupRpcParams.memberMute("g1", "u1", 1_700_000_000_000L)
        assertEquals(setOf("p_group_id", "p_user_id", "p_until"), params.keys)
        assertEquals(
            "2023-11-14T22:13:20Z",
            (params["p_until"] as JsonPrimitive).content
        )
    }

    @Test
    fun unmuteStillSendsUntilAsExplicitNull() {
        // p_until has NO default in the schema: omitting the key is
        // the same by-name failure as D2 itself.
        val params = GroupRpcParams.memberMute("g1", "u1", null)
        assertEquals(setOf("p_group_id", "p_user_id", "p_until"), params.keys)
        assertTrue(params["p_until"] is JsonNull)
    }

    @Test
    fun allMutedUsesSchemaNames() {
        val params = GroupRpcParams.allMuted("g1", true)
        assertEquals(setOf("p_group_id", "p_muted"), params.keys)
        assertEquals("true", (params["p_muted"] as JsonPrimitive).content)
    }

    @Test
    fun transferOwnershipUsesSchemaNames() {
        val params = GroupRpcParams.transferOwnership("g1", "u2")
        assertEquals(setOf("p_group_id", "p_new_owner"), params.keys)
        assertEquals("u2", (params["p_new_owner"] as JsonPrimitive).content)
    }

    @Test
    fun classifyNetworkFailures() {
        assertEquals(
            GroupAdminFailure.NETWORK,
            GroupAdminFailureLogic.classify(null, isIoError = true)
        )
        assertEquals(
            GroupAdminFailure.NETWORK,
            GroupAdminFailureLogic.classify("Unable to resolve host x", false)
        )
        assertEquals(
            GroupAdminFailure.NETWORK,
            GroupAdminFailureLogic.classify("Read timed out", false)
        )
    }

    @Test
    fun classifyPermissionFailures() {
        assertEquals(
            GroupAdminFailure.NO_PERMISSION,
            GroupAdminFailureLogic.classify("only the group owner can do that", false)
        )
        assertEquals(
            GroupAdminFailure.NO_PERMISSION,
            GroupAdminFailureLogic.classify("only owner or admin can mute", false)
        )
        assertEquals(
            GroupAdminFailure.NO_PERMISSION,
            GroupAdminFailureLogic.classify("permission denied for function", false)
        )
    }

    @Test
    fun classifyMembershipFailures() {
        assertEquals(
            GroupAdminFailure.NOT_MEMBER,
            GroupAdminFailureLogic.classify("not a group member", false)
        )
        assertEquals(
            GroupAdminFailure.NOT_MEMBER,
            GroupAdminFailureLogic.classify("new owner must be a group member", false)
        )
    }

    @Test
    fun classifyUnknownFallback() {
        assertEquals(
            GroupAdminFailure.UNKNOWN,
            GroupAdminFailureLogic.classify("something else entirely", false)
        )
        assertEquals(
            GroupAdminFailure.UNKNOWN,
            GroupAdminFailureLogic.classify(null, false)
        )
    }

    // ---- create_group_with_members (§119, schema-v25) ----

    @Test
    fun createGroupUsesSchemaV25Names() {
        val params = GroupCreateRpcParams.createGroup(
            "测试群",
            listOf("u1", "u2")
        )
        assertEquals(setOf("p_name", "p_member_ids"), params.keys)
        assertEquals("测试群", (params["p_name"] as JsonPrimitive).content)
        val members = params["p_member_ids"] as JsonArray
        assertEquals(2, members.size)
        assertEquals("u1", (members[0] as JsonPrimitive).content)
        assertEquals("u2", (members[1] as JsonPrimitive).content)
    }

    @Test
    fun createGroupMemberIdsAreUuidStrings() {
        val params = GroupCreateRpcParams.createGroup(
            "g",
            listOf("707e5770-64b8-4137-b674-8ffcb6d116d6")
        )
        val members = params["p_member_ids"] as JsonArray
        assertEquals(
            "707e5770-64b8-4137-b674-8ffcb6d116d6",
            (members[0] as JsonPrimitive).content
        )
    }

    // ---- schema-v32 TXBot group RPCs (§172) ----

    @Test
    fun botJoinBlockedUsesSchemaV32Names() {
        val params = GroupRpcParams.botJoinBlocked("g1", true)
        assertEquals(setOf("p_group_id", "p_blocked"), params.keys)
        assertEquals("g1", (params["p_group_id"] as JsonPrimitive).content)
        assertEquals("true", (params["p_blocked"] as JsonPrimitive).content)
    }

    @Test
    fun clearRotationPendingUsesSchemaV32Names() {
        val params = GroupRpcParams.clearRotationPending("g1")
        assertEquals(setOf("p_group_id"), params.keys)
    }

    @Test
    fun txbotIsBotUsesSchemaV32Names() {
        val params = GroupRpcParams.txbotIsBot("u1")
        assertEquals(setOf("p_user_id"), params.keys)
        assertEquals("u1", (params["p_user_id"] as JsonPrimitive).content)
    }

    @Test
    fun txbotGroupBotsUsesSchemaV32Names() {
        val params = GroupRpcParams.txbotGroupBots("g1")
        assertEquals(setOf("p_group_id"), params.keys)
    }

    @Test
    fun classifyMissingRpcAsServerStep() {
        // §172.1: schema-v32 not run yet must read as the
        // server-step class, not a generic failure.
        assertEquals(
            GroupAdminFailure.RPC_MISSING,
            GroupAdminFailureLogic.classify(
                "Could not find the function public." +
                    "group_set_bot_join_blocked in the schema cache",
                false
            )
        )
        assertEquals(
            GroupAdminFailure.RPC_MISSING,
            GroupAdminFailureLogic.classify("PGRST202", false)
        )
        assertEquals(
            GroupAdminFailure.NO_PERMISSION,
            GroupAdminFailureLogic.classify(
                "only the group owner can set bot join blocked",
                false
            )
        )
    }

    @Test
    fun createGroupEmptyListStillShaped() {
        // The ≥2-invitee rule lives in the client (createGroup),
        // not in the parameter shape — an empty list still builds
        // a well-formed call.
        val params = GroupCreateRpcParams.createGroup("g", emptyList())
        assertEquals(setOf("p_name", "p_member_ids"), params.keys)
        assertEquals(0, (params["p_member_ids"] as JsonArray).size)
    }
}
