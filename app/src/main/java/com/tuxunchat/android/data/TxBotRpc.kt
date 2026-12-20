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
 * - txbot_pair_create(p_device_label, p_scope) — bridge side,
 *   called by the bot's own login on the owner's AI computer,
 *   never by this app. The builder still lives here so the
 *   names are pinned in code and tests. p_scope arrived with
 *   schema-v32 (§172.0); the server default is the group
 *   scope, and the old one-argument signature was dropped
 *   server-side so old bridges keep working by name.
 * - txbot_pair_preview(p_sid, p_code) — owner scans, no consume.
 * - txbot_pair_confirm(p_sid, p_code) — owner confirms, atomic.
 * - txbot_status() — no parameters, called as rpc(name).
 * - txbot_pause() / txbot_resume() / txbot_unbind() /
 *   txbot_delete() — no parameters, called as rpc(name).
 * - txbot_heartbeat() — bridge side, no parameters.
 * - txbot_pair_poll(p_sid) — bridge side; builder pinned here.
 */
object TxBotRpc {

    /** Replies to the owner private chat only (§170). */
    const val SCOPE_OWNER_DM_ONLY = "owner_dm_only"

    /** Owner private chat plus group @ replies (§172.0). */
    const val SCOPE_OWNER_DM_AND_GROUP_MENTION =
        "owner_dm_and_group_mention"

    /** True when [scope] includes group @ replies (§172). */
    fun isGroupScope(scope: String?): Boolean =
        scope == SCOPE_OWNER_DM_AND_GROUP_MENTION

    /** Bridge mints a pairing session (§170.4); not called by this app. */
    fun pairCreate(
        deviceLabel: String,
        scope: String = SCOPE_OWNER_DM_AND_GROUP_MENTION
    ): JsonObject = buildJsonObject {
        put("p_device_label", deviceLabel)
        put("p_scope", scope)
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
