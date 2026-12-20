package com.tuxunchat.android.data

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §172.0: TXBot scope words and the pair-create parameter
 * shape. PostgREST binds by name, so p_scope must ride with
 * exactly that name, and the scope constants must match the
 * schema-v32 check constraint byte for byte.
 */
class TxBotRpcTest {

    @Test
    fun scopeWordsMatchSchema() {
        assertEquals("owner_dm_only", TxBotRpc.SCOPE_OWNER_DM_ONLY)
        assertEquals(
            "owner_dm_and_group_mention",
            TxBotRpc.SCOPE_OWNER_DM_AND_GROUP_MENTION
        )
    }

    @Test
    fun isGroupScopeOnlyForGroupScope() {
        assertTrue(
            TxBotRpc.isGroupScope("owner_dm_and_group_mention")
        )
        assertFalse(TxBotRpc.isGroupScope("owner_dm_only"))
        assertFalse(TxBotRpc.isGroupScope(""))
        assertFalse(TxBotRpc.isGroupScope(null))
    }

    @Test
    fun pairCreateDefaultsToGroupScope() {
        val params = TxBotRpc.pairCreate("my-pc")
        assertEquals(setOf("p_device_label", "p_scope"), params.keys)
        assertEquals(
            "my-pc",
            (params["p_device_label"] as JsonPrimitive).content
        )
        assertEquals(
            "owner_dm_and_group_mention",
            (params["p_scope"] as JsonPrimitive).content
        )
    }

    @Test
    fun pairCreateCanAskPrivateOnly() {
        val params = TxBotRpc.pairCreate(
            "my-pc",
            TxBotRpc.SCOPE_OWNER_DM_ONLY
        )
        assertEquals(
            "owner_dm_only",
            (params["p_scope"] as JsonPrimitive).content
        )
    }
}
