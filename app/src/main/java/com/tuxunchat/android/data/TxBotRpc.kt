package com.tuxunchat.android.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Parameter assembly for the TXBot RPCs (design card §170.4,
 * schema-v31). PostgREST matches arguments BY NAME — the same
 * by-name trap that broke group management for five releases
 * (§32.2) — so every TXBot RPC parameter object is built here,
 * in one pure place, and the unit tests pin the exact name
 * sets against the schema signatures:
 *
 * - txbot_pair_create(p_device_label) — bridge side, called by
 *   the bot's own login on the owner's AI computer, never by
 *   this app. The builder still lives here so the name is
 *   pinned in code and tests before the bridge stage ships.
 * - txbot_pair_preview(p_sid, p_code) — owner scans, no consume.
 * - txbot_pair_confirm(p_sid, p_code) — owner confirms, atomic.
 * - txbot_status() — no parameters, called as rpc(name).
 * - txbot_pause() / txbot_resume() / txbot_unbind() /
 *   txbot_delete() — no parameters, called as rpc(name).
 * - txbot_heartbeat() — bridge side, no parameters.
 * - txbot_pair_poll(p_sid) — bridge side; builder pinned here.
 */
object TxBotRpc {

    /** Bridge mints a pairing session (§170.4); not called by this app. */
    fun pairCreate(deviceLabel: String): JsonObject = buildJsonObject {
        put("p_device_label", deviceLabel)
    }

    /** Owner previews a scanned pairing code; does not consume it. */
    fun pairPreview(sid: String, code: String): JsonObject = buildJsonObject {
        put("p_sid", sid)
        put("p_code", code)
    }

    /** Owner confirms the binding; the server consumes the code. */
    fun pairConfirm(sid: String, code: String): JsonObject = buildJsonObject {
        put("p_sid", sid)
        put("p_code", code)
    }

    /** Bridge polls the pairing outcome (§170.4); not called by this app. */
    fun pairPoll(sid: String): JsonObject = buildJsonObject {
        put("p_sid", sid)
    }
}
