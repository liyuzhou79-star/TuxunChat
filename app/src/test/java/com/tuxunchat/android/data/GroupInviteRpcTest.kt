package com.tuxunchat.android.data

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Design card §92.2: the group-invite RPCs bind parameters BY
 * NAME (audit D2). These tests pin the exact parameter-name set
 * of every builder to the schema-v23 signatures, so a rename on
 * either side breaks the build here instead of breaking invite
 * links on devices.
 */
class GroupInviteRpcTest {

    @Test
    fun inviteLinkUsesSchemaNames() {
        val params = GroupInviteRpcParams.inviteLink("g1", false)
        assertEquals(setOf("p_group", "p_regenerate"), params.keys)
        assertEquals("g1", (params["p_group"] as JsonPrimitive).content)
        assertEquals("false", (params["p_regenerate"] as JsonPrimitive).content)
        val regen = GroupInviteRpcParams.inviteLink("g1", true)
        assertEquals("true", (regen["p_regenerate"] as JsonPrimitive).content)
    }

    @Test
    fun invitePreviewUsesSchemaNames() {
        val token = "0123456789abcdef0123456789abcdef"
        val params = GroupInviteRpcParams.invitePreview(token)
        assertEquals(setOf("p_token"), params.keys)
        assertEquals(token, (params["p_token"] as JsonPrimitive).content)
    }

    @Test
    fun joinApplyUsesSchemaNames() {
        val token = "0123456789abcdef0123456789abcdef"
        val params = GroupInviteRpcParams.joinApply(token)
        assertEquals(setOf("p_token"), params.keys)
        assertEquals(token, (params["p_token"] as JsonPrimitive).content)
    }

    @Test
    fun joinDecideUsesSchemaNames() {
        val params = GroupInviteRpcParams.joinDecide("req-1", true)
        assertEquals(setOf("p_request_id", "p_approve"), params.keys)
        assertEquals("req-1", (params["p_request_id"] as JsonPrimitive).content)
        assertEquals("true", (params["p_approve"] as JsonPrimitive).content)
        val reject = GroupInviteRpcParams.joinDecide("req-1", false)
        assertEquals("false", (reject["p_approve"] as JsonPrimitive).content)
    }
}
