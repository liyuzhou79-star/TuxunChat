package com.tuxunchat.android.data

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The TCPay RPC parameter objects (§85.5/§85.6): PostgREST matches
 * arguments BY NAME, so these tests pin the exact name sets
 * against the schema-v19 function signatures. A rename on either
 * side breaks the test before it breaks a real transfer.
 */
class TcpayRpcTest {

    @Test
    fun `transfer carries the exact schema-v19 names`() {
        val params = TcpayRpc.transfer(
            toUserId = "peer-1",
            amount = 250L,
            note = "谢谢",
            clientToken = "token-1"
        )
        assertEquals(
            setOf("p_to", "p_amount", "p_note", "p_client_token"),
            params.keys
        )
        assertEquals(JsonPrimitive("peer-1"), params["p_to"])
        assertEquals(JsonPrimitive(250L), params["p_amount"])
        assertEquals(JsonPrimitive("谢谢"), params["p_note"])
        assertEquals(JsonPrimitive("token-1"), params["p_client_token"])
    }

    @Test
    fun `transfer sends an empty note instead of omitting it`() {
        // The function declares p_note text (nullable in the
        // signature, but the client always sends a value) — an
        // omitted key would be a different call shape.
        val params = TcpayRpc.transfer(
            toUserId = "peer-1",
            amount = 10L,
            note = null,
            clientToken = "token-2"
        )
        assertTrue(params.containsKey("p_note"))
        assertEquals(JsonPrimitive(""), params["p_note"])
    }

    @Test
    fun `claim and status take only the transfer id`() {
        assertEquals(
            setOf("p_transfer_id"),
            TcpayRpc.claimTransfer("transfer-9").keys
        )
        assertEquals(
            JsonPrimitive("transfer-9"),
            TcpayRpc.claimTransfer("transfer-9")["p_transfer_id"]
        )
        assertEquals(
            setOf("p_transfer_id"),
            TcpayRpc.transferStatus("transfer-9").keys
        )
        assertEquals(
            JsonPrimitive("transfer-9"),
            TcpayRpc.transferStatus("transfer-9")["p_transfer_id"]
        )
    }

    @Test
    fun `admin grant carries the exact schema-v19 names`() {
        val params = TcpayRpc.adminGrant(
            userId = "user-7",
            amount = 500L,
            note = "活动奖励"
        )
        assertEquals(
            setOf("p_user", "p_amount", "p_note"),
            params.keys
        )
        assertEquals(JsonPrimitive("user-7"), params["p_user"])
        assertEquals(JsonPrimitive(500L), params["p_amount"])
        assertEquals(JsonPrimitive("活动奖励"), params["p_note"])
        // A missing note is an empty note, never an omitted key.
        assertEquals(
            JsonPrimitive(""),
            TcpayRpc.adminGrant("user-7", 1L, null)["p_note"]
        )
    }

    @Test
    fun `admin ledger carries the exact schema-v19 names`() {
        val params = TcpayRpc.adminLedger("user-7", 50)
        assertEquals(
            setOf("p_user", "p_limit"),
            params.keys
        )
        assertEquals(JsonPrimitive("user-7"), params["p_user"])
        assertEquals(JsonPrimitive(50), params["p_limit"])
    }
}
