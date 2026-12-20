package com.tuxunchat.android.data

import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * TXBot repository (design card §170): the owner-side calls —
 * status, pairing preview/confirm, pause/resume/unbind/delete —
 * all through the schema-v31 security-definer RPCs. The app
 * never writes a txbot table directly (the schema grants no
 * direct writes) and never trusts the QR payload for identity:
 * everything the confirm page shows comes from
 * txbot_pair_preview.
 *
 * Fail-soft (§170.2): while schema-v31 has not run on the
 * server, the RPCs answer 404/PGRST202 and the TXBot page says
 * "the server still needs one step" instead of pretending a
 * binding can happen. The server's own verdicts arrive as
 * `txbot: <word>` exceptions and map to honest failure classes
 * here — never to a generic shrug.
 */
class TxBotRepository {

    /** My bot as the server reports it; [bound] false = none yet. */
    data class BotStatus(
        val bound: Boolean,
        val botId: String = "",
        val username: String = "",
        val displayName: String = "",
        val tchatId: String? = null,
        val avatarPath: String? = null,
        /** active / paused (binding status words from the server). */
        val status: String = "",
        val scope: String = "",
        val lastSeenMs: Long = 0L,
        val boundAtMs: Long = 0L
    ) {
        /** §172: the binding includes group @ replies. */
        val hasGroupScope: Boolean get() = TxBotRpc.isGroupScope(scope)
    }

    /** What the confirm page shows — all of it server-returned. */
    data class PairPreview(
        val botId: String,
        val username: String,
        val displayName: String,
        val tchatId: String? = null,
        val avatarPath: String? = null,
        /** Bot identity public key (Base64); fingerprint is derived locally. */
        val publicKey: String = "",
        /** Bridge self-description — unverified, the page must say so. */
        val deviceLabel: String = "",
        val scope: String = "",
        /** Short check code the bridge shows too; compare before confirming. */
        val checkCode: String = "",
        val expiresAtMs: Long = 0L
    ) {
        /** §172: this pairing grants group @ replies too. */
        val hasGroupScope: Boolean get() = TxBotRpc.isGroupScope(scope)
    }

    /** Why a TXBot call failed, in user-presentable classes. */
    enum class Failure {
        /** schema-v31 has not run yet — "the server still needs one step". */
        RPC_MISSING,
        NETWORK,
        SESSION_EXPIRED,
        /** The pairing code's 2 minutes ran out. */
        EXPIRED,
        /** The code was already consumed (replay). */
        USED,
        /** No such session, or the code does not match. */
        INVALID,
        /** I already have a bot bound (one per owner, stage one). */
        ALREADY_BOUND,
        /** This bot already belongs to someone else. */
        BOUND_OTHER,
        /** Too many preview/confirm attempts for this (uid, sid). */
        RATE_LIMITED,
        /** Pause/unbind/delete with no bot of mine to act on. */
        NOT_OWNER,
        UNKNOWN
    }

    sealed interface Outcome<out T> {
        data class Ok<T>(val value: T) : Outcome<T>
        data class Failed(val failure: Failure) : Outcome<Nothing>
        data object NotConfigured : Outcome<Nothing>
    }

    private fun parseObject(
        result: io.github.jan.supabase.postgrest.result.PostgrestResult
    ): JsonObject? =
        result.decodeAsOrNull<JsonObject>()
            ?: runCatching {
                kotlinx.serialization.json.Json.parseToJsonElement(result.data)
                    as? JsonObject
            }.getOrNull()

    private fun JsonObject.text(key: String): String? =
        this[key]?.jsonPrimitive?.content?.takeIf { it != "null" }

    private fun JsonObject.bool(key: String): Boolean =
        this[key]?.jsonPrimitive?.content == "true"

    /**
     * Maps a thrown failure to its honest class. The server's
     * `txbot: <word>` verdicts win first; a missing schema is
     * the narrow TcpayLogic.isSchemaMissing shape (never a bare
     * 42883 — that lesson is §169's neighbour, the PIN saga).
     */
    private fun classify(e: Exception): Failure {
        val facts = TcpayLogic.extractTcpayFailureFacts(e)
        val raw = facts.rawText
        return when {
            raw.contains("txbot: expired") -> Failure.EXPIRED
            raw.contains("txbot: used") -> Failure.USED
            raw.contains("txbot: invalid") -> Failure.INVALID
            raw.contains("txbot: already_bound") -> Failure.ALREADY_BOUND
            raw.contains("txbot: bound_other") -> Failure.BOUND_OTHER
            raw.contains("txbot: rate_limited") -> Failure.RATE_LIMITED
            raw.contains("txbot: not_owner") -> Failure.NOT_OWNER
            TcpayLogic.isSchemaMissing(facts.postgrestCode, raw) ||
                raw.contains("404") || raw.contains("pgrst202") ||
                raw.contains("could not find the function") ->
                Failure.RPC_MISSING
            facts.postgrestCode?.uppercase() == "PGRST301" ||
                raw.contains("jwt expired") ||
                raw.contains("invalid jwt") ||
                raw.contains("session expired") ->
                Failure.SESSION_EXPIRED
            facts.isNetwork -> Failure.NETWORK
            else -> Failure.UNKNOWN
        }
    }

    /** My bot's binding status (unbound is a normal answer). */
    suspend fun status(): Outcome<BotStatus> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(client.postgrest.rpc("txbot_status"))
                ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                BotStatus(
                    bound = obj.bool("bound"),
                    botId = obj.text("bot_id") ?: "",
                    username = obj.text("username") ?: "",
                    displayName = obj.text("display_name") ?: "",
                    tchatId = obj.text("tchat_id"),
                    avatarPath = obj.text("avatar_path"),
                    status = obj.text("status") ?: "",
                    scope = obj.text("scope") ?: "",
                    lastSeenMs = TcpayLogic.parseIsoMs(obj.text("last_seen_at")),
                    boundAtMs = TcpayLogic.parseIsoMs(obj.text("bound_at"))
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Preview a scanned pairing code; does not consume it. */
    suspend fun pairPreview(sid: String, code: String): Outcome<PairPreview> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "txbot_pair_preview",
                    TxBotRpc.pairPreview(sid, code)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                PairPreview(
                    botId = obj.text("bot_id") ?: "",
                    username = obj.text("username") ?: "",
                    displayName = obj.text("display_name") ?: "",
                    tchatId = obj.text("tchat_id"),
                    avatarPath = obj.text("avatar_path"),
                    publicKey = obj.text("public_key") ?: "",
                    deviceLabel = obj.text("device_label") ?: "",
                    scope = obj.text("scope") ?: "",
                    checkCode = obj.text("check_code") ?: "",
                    expiresAtMs = TcpayLogic.parseIsoMs(obj.text("expires_at"))
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Confirm the binding; the server consumes the code atomically. */
    suspend fun pairConfirm(sid: String, code: String): Outcome<BotStatus> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            val obj = parseObject(
                client.postgrest.rpc(
                    "txbot_pair_confirm",
                    TxBotRpc.pairConfirm(sid, code)
                )
            ) ?: return Outcome.Failed(Failure.UNKNOWN)
            Outcome.Ok(
                BotStatus(
                    bound = true,
                    botId = obj.text("bot_id") ?: "",
                    username = obj.text("username") ?: "",
                    displayName = obj.text("display_name") ?: "",
                    tchatId = obj.text("tchat_id"),
                    avatarPath = obj.text("avatar_path"),
                    status = obj.text("status") ?: "active",
                    scope = obj.text("scope") ?: ""
                )
            )
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    private suspend fun simpleRpc(name: String): Outcome<Unit> {
        val client = Backend.client ?: return Outcome.NotConfigured
        return try {
            client.postgrest.rpc(name)
            Outcome.Ok(Unit)
        } catch (e: Exception) {
            Outcome.Failed(classify(e))
        }
    }

    /** Pause replies; the binding stays. */
    suspend fun pause(): Outcome<Unit> = simpleRpc("txbot_pause")

    /** Resume replies after a pause. */
    suspend fun resume(): Outcome<Unit> = simpleRpc("txbot_resume")

    /** Revoke the binding; chat history stays. */
    suspend fun unbind(): Outcome<Unit> = simpleRpc("txbot_unbind")

    /** Delete the bot registration and binding (irreversible). */
    suspend fun delete(): Outcome<Unit> = simpleRpc("txbot_delete")
}
