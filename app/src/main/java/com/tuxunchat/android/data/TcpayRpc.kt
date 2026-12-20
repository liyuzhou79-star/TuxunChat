package com.tuxunchat.android.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Parameter assembly for the TCPay RPCs (design card §85.5/§85.6).
 *
 * The schema-v19 security-definer functions take named parameters
 * and PostgREST matches arguments BY NAME — the same by-name trap
 * that broke group management for five releases (§32.2), so every
 * TCPay RPC parameter object is built here, in one pure place, and
 * the unit tests pin the exact name sets against the schema
 * signatures:
 *
 * - tcpay_open_wallet() — no parameters.
 * - tcpay_transfer(p_to, p_amount, p_note, p_client_token)
 * - tcpay_claim_transfer(p_transfer_id)
 * - tcpay_transfer_status(p_transfer_id)
 *
 * Packet RPCs (tcpay_send_packet / tcpay_claim_packet /
 * tcpay_packet_detail) get their builders with the v2 red-packet
 * build, when the client first calls them — not before.
 *
 * - tcpay_send_packet(p_scope, p_peer_or_group, p_kind, p_total,
 *   p_count, p_blessing, p_skin, p_client_token)
 * - tcpay_claim_packet(p_packet_id)
 * - tcpay_packet_detail(p_packet_id)
 *
 * Admin + check-in RPCs (§90.4): tcpay_checkin() /
 * tcpay_checkin_status() / admin_tcpay_overview() take no
 * parameters and are called as rpc(name) — the same as
 * tcpay_open_wallet, no empty builder is minted for them.
 *
 * - admin_tcpay_grant(p_user, p_amount, p_note)
 * - admin_tcpay_ledger(p_user, p_limit)
 *
 * Order-code payment RPCs (§167.1, schema-v30):
 * - tcpay_create_order(p_merchant_app, p_item, p_amount, p_client_token)
 *   — merchant side, called by TuxunDL, never by this app.
 * - tcpay_order_detail(p_code)
 * - tcpay_pay_order(p_code, p_client_token, p_pay_password)
 * - tcpay_order_status(p_order_id)
 *   — merchant side, called by TuxunDL, never by this app.
 */
object TcpayRpc {

    fun transfer(
        toUserId: String,
        amount: Long,
        note: String?,
        clientToken: String
    ): JsonObject = buildJsonObject {
        put("p_to", toUserId)
        put("p_amount", amount)
        if (note != null) {
            put("p_note", note)
        } else {
            put("p_note", "")
        }
        put("p_client_token", clientToken)
    }

    fun claimTransfer(transferId: String): JsonObject = buildJsonObject {
        put("p_transfer_id", transferId)
    }

    fun transferStatus(transferId: String): JsonObject = buildJsonObject {
        put("p_transfer_id", transferId)
    }

    /**
     * Sends a packet (§86.5): scope "dm" (peer id) or "group"
     * (group id), kind "normal" / "lucky" / "gift", the total in
     * whole coins, the share count, the blessing and (gifts only)
     * the skin key. The client token is the idempotency key.
     */
    fun sendPacket(
        scope: String,
        peerOrGroupId: String,
        kind: String,
        total: Long,
        count: Int,
        blessing: String?,
        skin: String?,
        clientToken: String
    ): JsonObject = buildJsonObject {
        put("p_scope", scope)
        put("p_peer_or_group", peerOrGroupId)
        put("p_kind", kind)
        put("p_total", total)
        put("p_count", count)
        put("p_blessing", blessing ?: "")
        put("p_skin", skin ?: "")
        put("p_client_token", clientToken)
    }

    /** Claims one share of a packet (§86.5). */
    fun claimPacket(packetId: String): JsonObject = buildJsonObject {
        put("p_packet_id", packetId)
    }

    /** Reads a packet's authoritative state and claim list (§86.5). */
    fun packetDetail(packetId: String): JsonObject = buildJsonObject {
        put("p_packet_id", packetId)
    }

    /**
     * Grants coins as the admin (§90.4): the target user, the
     * amount in whole coins and an optional note. The server
     * re-checks the admin identity inside the function — this
     * builder only assembles the by-name arguments.
     */
    fun adminGrant(
        userId: String,
        amount: Long,
        note: String?
    ): JsonObject = buildJsonObject {
        put("p_user", userId)
        put("p_amount", amount)
        put("p_note", note ?: "")
    }

    /**
     * The admin ledger for one user (§90.4): the target user and
     * the row limit. The server caps the limit at 100 and re-checks
     * the admin identity inside the function.
     */
    fun adminLedger(userId: String, limit: Int): JsonObject = buildJsonObject {
        put("p_user", userId)
        put("p_limit", limit)
    }

    // ---------- §121 钱包大版（v2.3.58）：schema-v27/v28/v29 ----------

    /** PIN status — no parameters (§121.1). */
    fun payPasswordStatus(): JsonObject = buildJsonObject {}

    /** Set / change the payment PIN (§121.1). */
    fun setPayPassword(oldPassword: String?, newPassword: String): JsonObject =
        buildJsonObject {
            // §127.0 P0: PostgREST matches arguments BY NAME —
            // the server function is tcpay_set_pay_password(
            // p_old_password, p_new_password). The short names
            // p_old / p_new matched nothing, so every set/change
            // came back 404 PGRST202 and the PIN page showed the
            // "server not ready yet" card.
            put("p_old_password", oldPassword ?: "")
            put("p_new_password", newPassword)
        }

    /** Forgot-PIN reset (§121.1): requires a fresh login server-side. */
    fun resetPayPassword(newPassword: String): JsonObject =
        buildJsonObject {
            // §127.0 P0: same name mismatch as setPayPassword —
            // the server wants p_new_password, not p_new.
            put("p_new_password", newPassword)
        }

    /** Transfer via the PIN wrapper (§121.1/§121.17): empty password when unset. */
    fun transferPin(
        toUserId: String,
        amount: Long,
        note: String?,
        clientToken: String,
        payPassword: String
    ): JsonObject = buildJsonObject {
        put("p_to", toUserId)
        put("p_amount", amount)
        put("p_note", note ?: "")
        put("p_client_token", clientToken)
        put("p_pay_password", payPassword)
    }

    /** Send a packet via the PIN wrapper (§121.1/§121.17). */
    fun sendPacketPin(
        scope: String,
        peerOrGroup: String,
        kind: String,
        total: Long,
        count: Int,
        blessing: String?,
        skin: String?,
        clientToken: String,
        payPassword: String
    ): JsonObject = buildJsonObject {
        put("p_scope", scope)
        put("p_peer_or_group", peerOrGroup)
        put("p_kind", kind)
        put("p_total", total)
        put("p_count", count)
        put("p_blessing", blessing ?: "")
        put("p_skin", skin ?: "")
        put("p_client_token", clientToken)
        put("p_pay_password", payPassword)
    }

    /** Recall an unclaimed transfer (§121.12). */
    fun recallTransfer(transferId: String): JsonObject = buildJsonObject {
        put("p_transfer_id", transferId)
    }

    /** Pending incoming + outgoing (§121.15). */
    fun pendingIncoming(): JsonObject = buildJsonObject {}

    /** Create a group collection (§121.9). */
    fun createCollection(
        groupId: String,
        title: String,
        amountEach: Long,
        clientToken: String
    ): JsonObject = buildJsonObject {
        put("p_group_id", groupId)
        put("p_title", title)
        put("p_amount_each", amountEach)
        put("p_client_token", clientToken)
    }

    /** Pay into a group collection (§121.9). */
    fun payCollection(
        collectionId: String,
        clientToken: String,
        payPassword: String
    ): JsonObject = buildJsonObject {
        put("p_collection_id", collectionId)
        put("p_client_token", clientToken)
        put("p_pay_password", payPassword)
    }

    /** One collection's detail (§121.9). */
    fun collectionDetail(collectionId: String): JsonObject = buildJsonObject {
        put("p_collection_id", collectionId)
    }

    /** Send a password packet (§121.10). */
    fun sendPacketPw(
        scope: String,
        peerOrGroup: String,
        kind: String,
        total: Long,
        count: Int,
        blessing: String?,
        skin: String?,
        clientToken: String,
        payPassword: String,
        packetPassword: String
    ): JsonObject = buildJsonObject {
        put("p_scope", scope)
        put("p_peer_or_group", peerOrGroup)
        put("p_kind", kind)
        put("p_total", total)
        put("p_count", count)
        put("p_blessing", blessing ?: "")
        put("p_skin", skin ?: "")
        put("p_client_token", clientToken)
        put("p_pay_password", payPassword)
        put("p_packet_password", packetPassword)
    }

    /** Claim a password packet (§121.10). */
    fun claimPacketPw(packetId: String, packetPassword: String): JsonObject =
        buildJsonObject {
            put("p_packet_id", packetId)
            put("p_password", packetPassword)
        }

    /** Packet statistics for one year (§121.6). */
    fun packetStats(year: Int): JsonObject = buildJsonObject {
        put("p_year", year)
    }

    /** Buy a cosmetic frame (§121.17). */
    fun buyCosmetic(key: String): JsonObject = buildJsonObject {
        put("p_key", key)
    }

    /** Wear / remove a cosmetic frame (§121.17). */
    fun setCosmetic(key: String): JsonObject = buildJsonObject {
        put("p_key", key)
    }

    /** My cosmetics: owned + active (§121.17). */
    fun myCosmetics(): JsonObject = buildJsonObject {}

    /** Set my appreciation copy + six tiers (§121.18). */
    fun setAppreciationSettings(copy: String, amounts: List<Long>): JsonObject =
        buildJsonObject {
            put("p_copy", copy)
            put("p_amounts", buildJsonArray {
                amounts.forEach { add(JsonPrimitive(it)) }
            })
        }

    /** Send an appreciation (§121.18). */
    fun appreciate(
        toUserId: String,
        amount: Long,
        clientToken: String,
        payPassword: String
    ): JsonObject = buildJsonObject {
        put("p_to", toUserId)
        put("p_amount", amount)
        put("p_client_token", clientToken)
        put("p_pay_password", payPassword)
    }

    // ---------- §167 订单码付款（v2.3.103）：schema-v30 ----------
    //
    // createOrder / orderStatus are the MERCHANT side: TuxunDL calls
    // them, this app never does (by design). The builders still live
    // here so the parameter names are pinned in code, in tests, and
    // in the triple-check script — a merchant-side name mismatch
    // would be just as dead on device as a payer-side one (§127.0).

    /**
     * Merchant creates an order (§167.1 + §169.1): the merchant
     * key is checked against its server-side hash and the item /
     * amount come from the product registry — the caller cannot
     * name a price.
     */
    fun createOrder(
        merchantApp: String,
        merchantKey: String,
        productId: String,
        clientToken: String
    ): JsonObject = buildJsonObject {
        put("p_merchant_app", merchantApp)
        put("p_merchant_key", merchantKey)
        put("p_product_id", productId)
        put("p_client_token", clientToken)
    }

    /** Payer looks up an order by its 32-char code (§167.1). */
    fun orderDetail(code: String): JsonObject = buildJsonObject {
        put("p_code", code)
    }

    /** Payer pays an order (§167.1): atomic server-side. */
    fun payOrder(
        code: String,
        clientToken: String,
        payPassword: String
    ): JsonObject = buildJsonObject {
        put("p_code", code)
        put("p_client_token", clientToken)
        put("p_pay_password", payPassword)
    }

    /** Merchant checks an order's status (§167.1): unlock depends on this. */
    fun orderStatus(orderId: String): JsonObject = buildJsonObject {
        put("p_order_id", orderId)
    }
}
