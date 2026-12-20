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

    // ---------- §121 钱包大版（v2.3.58）：schema-v27/v28/v29 ----------

    @Test
    fun `pay password status takes no parameters`() {
        assertEquals(emptySet<String>(), TcpayRpc.payPasswordStatus().keys)
    }

    @Test
    fun `set pay password sends old and new, empty old for a first set`() {
        // §127.0 P0: the server function is
        // tcpay_set_pay_password(p_old_password, p_new_password)
        // (schema-v27.sql:139-142). The short names p_old / p_new
        // matched nothing — PostgREST answered 404 PGRST202 and
        // the PIN page showed the "server not ready yet" card.
        // The old test pinned the wrong names, so CI stayed green
        // while the real call failed; the names below were read
        // off the schema file, not from the builder.
        val first = TcpayRpc.setPayPassword(null, "123456")
        assertEquals(setOf("p_old_password", "p_new_password"), first.keys)
        assertEquals(JsonPrimitive(""), first["p_old_password"])
        assertEquals(JsonPrimitive("123456"), first["p_new_password"])
        val change = TcpayRpc.setPayPassword("000000", "654321")
        assertEquals(JsonPrimitive("000000"), change["p_old_password"])
        assertEquals(JsonPrimitive("654321"), change["p_new_password"])
    }

    @Test
    fun `reset pay password sends only the new one`() {
        // §127.0 P0: the server function is
        // tcpay_reset_pay_password(p_new_password)
        // (schema-v27.sql:181-183) — not p_new.
        val params = TcpayRpc.resetPayPassword("654321")
        assertEquals(setOf("p_new_password"), params.keys)
        assertEquals(JsonPrimitive("654321"), params["p_new_password"])
    }

    @Test
    fun `transfer pin carries the exact schema-v27 names`() {
        val params = TcpayRpc.transferPin(
            toUserId = "peer-1",
            amount = 250L,
            note = "谢谢",
            clientToken = "token-1",
            payPassword = "123456"
        )
        assertEquals(
            setOf(
                "p_to", "p_amount", "p_note", "p_client_token",
                "p_pay_password"
            ),
            params.keys
        )
        assertEquals(JsonPrimitive("peer-1"), params["p_to"])
        assertEquals(JsonPrimitive(250L), params["p_amount"])
        assertEquals(JsonPrimitive("谢谢"), params["p_note"])
        assertEquals(JsonPrimitive("token-1"), params["p_client_token"])
        assertEquals(JsonPrimitive("123456"), params["p_pay_password"])
    }

    @Test
    fun `send packet pin carries the exact schema-v27 names`() {
        val params = TcpayRpc.sendPacketPin(
            scope = "dm",
            peerOrGroup = "peer-1",
            kind = "lucky",
            total = 100L,
            count = 5,
            blessing = "恭喜发财",
            skin = null,
            clientToken = "token-2",
            payPassword = ""
        )
        assertEquals(
            setOf(
                "p_scope", "p_peer_or_group", "p_kind", "p_total",
                "p_count", "p_blessing", "p_skin", "p_client_token",
                "p_pay_password"
            ),
            params.keys
        )
        assertEquals(JsonPrimitive("dm"), params["p_scope"])
        assertEquals(JsonPrimitive("peer-1"), params["p_peer_or_group"])
        assertEquals(JsonPrimitive("lucky"), params["p_kind"])
        assertEquals(JsonPrimitive(100L), params["p_total"])
        assertEquals(JsonPrimitive(5), params["p_count"])
        assertEquals(JsonPrimitive("恭喜发财"), params["p_blessing"])
        assertEquals(JsonPrimitive(""), params["p_skin"])
        assertEquals(JsonPrimitive("token-2"), params["p_client_token"])
        assertEquals(JsonPrimitive(""), params["p_pay_password"])
    }

    @Test
    fun `recall transfer and pending incoming take their own shapes`() {
        assertEquals(
            setOf("p_transfer_id"),
            TcpayRpc.recallTransfer("transfer-9").keys
        )
        assertEquals(
            JsonPrimitive("transfer-9"),
            TcpayRpc.recallTransfer("transfer-9")["p_transfer_id"]
        )
        assertEquals(emptySet<String>(), TcpayRpc.pendingIncoming().keys)
    }

    @Test
    fun `create collection carries the exact schema-v28 names`() {
        val params = TcpayRpc.createCollection(
            groupId = "group-1",
            title = "周末聚餐 AA",
            amountEach = 50L,
            clientToken = "token-3"
        )
        assertEquals(
            setOf("p_group_id", "p_title", "p_amount_each", "p_client_token"),
            params.keys
        )
        assertEquals(JsonPrimitive("group-1"), params["p_group_id"])
        assertEquals(JsonPrimitive("周末聚餐 AA"), params["p_title"])
        assertEquals(JsonPrimitive(50L), params["p_amount_each"])
        assertEquals(JsonPrimitive("token-3"), params["p_client_token"])
    }

    @Test
    fun `pay collection and collection detail take their ids`() {
        val pay = TcpayRpc.payCollection(
            collectionId = "col-1",
            clientToken = "token-4",
            payPassword = "123456"
        )
        assertEquals(
            setOf("p_collection_id", "p_client_token", "p_pay_password"),
            pay.keys
        )
        assertEquals(JsonPrimitive("col-1"), pay["p_collection_id"])
        assertEquals(JsonPrimitive("token-4"), pay["p_client_token"])
        assertEquals(JsonPrimitive("123456"), pay["p_pay_password"])
        assertEquals(
            setOf("p_collection_id"),
            TcpayRpc.collectionDetail("col-1").keys
        )
        assertEquals(
            JsonPrimitive("col-1"),
            TcpayRpc.collectionDetail("col-1")["p_collection_id"]
        )
    }

    @Test
    fun `send packet pw adds the packet password to the pin shape`() {
        val params = TcpayRpc.sendPacketPw(
            scope = "group",
            peerOrGroup = "group-1",
            kind = "normal",
            total = 100L,
            count = 5,
            blessing = null,
            skin = null,
            clientToken = "token-5",
            payPassword = "123456",
            packetPassword = "8888"
        )
        assertEquals(
            setOf(
                "p_scope", "p_peer_or_group", "p_kind", "p_total",
                "p_count", "p_blessing", "p_skin", "p_client_token",
                "p_pay_password", "p_packet_password"
            ),
            params.keys
        )
        assertEquals(JsonPrimitive("8888"), params["p_packet_password"])
        assertEquals(JsonPrimitive(""), params["p_blessing"])
    }

    @Test
    fun `claim packet pw takes the packet id and the password`() {
        val params = TcpayRpc.claimPacketPw("packet-1", "8888")
        assertEquals(setOf("p_packet_id", "p_password"), params.keys)
        assertEquals(JsonPrimitive("packet-1"), params["p_packet_id"])
        assertEquals(JsonPrimitive("8888"), params["p_password"])
    }

    @Test
    fun `packet stats takes only the year`() {
        val params = TcpayRpc.packetStats(2026)
        assertEquals(setOf("p_year"), params.keys)
        assertEquals(JsonPrimitive(2026), params["p_year"])
    }

    @Test
    fun `cosmetics take a single key, my cosmetics takes none`() {
        assertEquals(setOf("p_key"), TcpayRpc.buyCosmetic("gold").keys)
        assertEquals(JsonPrimitive("gold"), TcpayRpc.buyCosmetic("gold")["p_key"])
        assertEquals(setOf("p_key"), TcpayRpc.setCosmetic("rainbow").keys)
        assertEquals(
            JsonPrimitive("rainbow"),
            TcpayRpc.setCosmetic("rainbow")["p_key"]
        )
        assertEquals(emptySet<String>(), TcpayRpc.myCosmetics().keys)
    }

    @Test
    fun `set appreciation settings carries copy and six tiers`() {
        val params = TcpayRpc.setAppreciationSettings(
            "谢谢支持",
            listOf(1L, 2L, 5L, 8L, 10L, 20L)
        )
        assertEquals(setOf("p_copy", "p_amounts"), params.keys)
        assertEquals(JsonPrimitive("谢谢支持"), params["p_copy"])
        assertEquals("[1,2,5,8,10,20]", params["p_amounts"].toString())
    }

    @Test
    fun `appreciate carries the exact schema-v29 names`() {
        val params = TcpayRpc.appreciate(
            toUserId = "user-7",
            amount = 8L,
            clientToken = "token-6",
            payPassword = "123456"
        )
        assertEquals(
            setOf("p_to", "p_amount", "p_client_token", "p_pay_password"),
            params.keys
        )
        assertEquals(JsonPrimitive("user-7"), params["p_to"])
        assertEquals(JsonPrimitive(8L), params["p_amount"])
        assertEquals(JsonPrimitive("token-6"), params["p_client_token"])
        assertEquals(JsonPrimitive("123456"), params["p_pay_password"])
    }

    // ---- §167: order-code payment (schema-v30) ----

    @Test
    fun `createOrder carries the exact schema-v30 names`() {
        // Merchant side (TuxunDL calls it) — pinned here all the
        // same: a merchant-side name mismatch is just as dead on
        // device as a payer-side one (§127.0).
        val params = TcpayRpc.createOrder(
            merchantApp = "tuxundl",
            merchantKey = "key-7",
            productId = "buyout",
            clientToken = "token-7"
        )
        assertEquals(
            setOf(
                "p_merchant_app", "p_merchant_key",
                "p_product_id", "p_client_token"
            ),
            params.keys
        )
        assertEquals(JsonPrimitive("tuxundl"), params["p_merchant_app"])
        assertEquals(JsonPrimitive("key-7"), params["p_merchant_key"])
        assertEquals(JsonPrimitive("buyout"), params["p_product_id"])
        assertEquals(JsonPrimitive("token-7"), params["p_client_token"])
    }

    @Test
    fun `orderDetail takes only the code`() {
        val code = "0123456789abcdef0123456789abcdef"
        assertEquals(setOf("p_code"), TcpayRpc.orderDetail(code).keys)
        assertEquals(JsonPrimitive(code), TcpayRpc.orderDetail(code)["p_code"])
    }

    @Test
    fun `payOrder carries the exact schema-v30 names`() {
        val params = TcpayRpc.payOrder(
            code = "0123456789abcdef0123456789abcdef",
            clientToken = "token-8",
            payPassword = "123456"
        )
        assertEquals(
            setOf("p_code", "p_client_token", "p_pay_password"),
            params.keys
        )
        assertEquals(
            JsonPrimitive("0123456789abcdef0123456789abcdef"),
            params["p_code"]
        )
        assertEquals(JsonPrimitive("token-8"), params["p_client_token"])
        assertEquals(JsonPrimitive("123456"), params["p_pay_password"])
    }

    @Test
    fun `orderStatus takes only the order id`() {
        // Merchant side (TuxunDL calls it) — pinned like createOrder.
        val orderId = "11111111-2222-3333-4444-555555555555"
        assertEquals(setOf("p_order_id"), TcpayRpc.orderStatus(orderId).keys)
        assertEquals(JsonPrimitive(orderId), TcpayRpc.orderStatus(orderId)["p_order_id"])
    }
}
