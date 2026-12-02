package com.tuxunchat.android.data

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The TCPay packet RPC parameter objects (§86.5): PostgREST
 * matches arguments BY NAME, so these tests pin the exact name
 * sets against the schema-v19 function signatures. A rename on
 * either side breaks the test before it breaks a real packet.
 */
class TcpayPacketRpcTest {

    @Test
    fun `send packet carries the exact schema-v19 names`() {
        val params = TcpayRpc.sendPacket(
            scope = "group",
            peerOrGroupId = "group-1",
            kind = "lucky",
            total = 100L,
            count = 5,
            blessing = "恭喜发财",
            skin = null,
            clientToken = "token-1"
        )
        assertEquals(
            setOf(
                "p_scope", "p_peer_or_group", "p_kind", "p_total",
                "p_count", "p_blessing", "p_skin", "p_client_token"
            ),
            params.keys
        )
        assertEquals(JsonPrimitive("group"), params["p_scope"])
        assertEquals(JsonPrimitive("group-1"), params["p_peer_or_group"])
        assertEquals(JsonPrimitive("lucky"), params["p_kind"])
        assertEquals(JsonPrimitive(100L), params["p_total"])
        assertEquals(JsonPrimitive(5), params["p_count"])
        assertEquals(JsonPrimitive("恭喜发财"), params["p_blessing"])
        assertEquals(JsonPrimitive(""), params["p_skin"])
        assertEquals(JsonPrimitive("token-1"), params["p_client_token"])
    }

    @Test
    fun `send packet carries the gift skin and a null blessing as empty`() {
        val params = TcpayRpc.sendPacket(
            scope = "dm",
            peerOrGroupId = "peer-1",
            kind = "gift",
            total = 88L,
            count = 1,
            blessing = null,
            skin = "rocket",
            clientToken = "token-2"
        )
        assertEquals(JsonPrimitive("dm"), params["p_scope"])
        assertEquals(JsonPrimitive("gift"), params["p_kind"])
        assertEquals(JsonPrimitive("rocket"), params["p_skin"])
        assertTrue(params.containsKey("p_blessing"))
        assertEquals(JsonPrimitive(""), params["p_blessing"])
    }

    @Test
    fun `claim and detail take only the packet id`() {
        val claim = TcpayRpc.claimPacket("packet-1")
        assertEquals(setOf("p_packet_id"), claim.keys)
        assertEquals(JsonPrimitive("packet-1"), claim["p_packet_id"])
        val detail = TcpayRpc.packetDetail("packet-1")
        assertEquals(setOf("p_packet_id"), detail.keys)
        assertEquals(JsonPrimitive("packet-1"), detail["p_packet_id"])
    }
}
