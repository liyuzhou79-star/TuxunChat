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
}
