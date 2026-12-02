package com.tuxunchat.android.data

import kotlinx.serialization.json.JsonObject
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
}
