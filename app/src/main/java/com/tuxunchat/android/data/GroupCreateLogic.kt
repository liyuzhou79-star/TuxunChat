package com.tuxunchat.android.data

/**
 * How a failed group creation explains itself (§83, from the
 * owner's real-device report of 2026-12-03: picking two
 * members and tapping create produced only "try again later"
 * with no cause). The create chain has three server legs —
 * group row, member rows, wrapped key rows — and the shared
 * [WriteErrorLogic] ruler says WHAT the server answered; this
 * object pairs that with WHERE the chain stopped, so the
 * failure line can carry both. Before §83 the repository's
 * generic classify() collapsed REFUSED and UNKNOWN into the
 * bare fallback string and threw the server code away, which
 * is exactly the causeless failure the report showed.
 *
 * §119: the create chain has two server legs now — the
 * create_group_with_members RPC (schema-v25, which inserts
 * the group row and the member rows in one SECURITY DEFINER
 * call), then the wrapped key rows. The old GROUP_ROW and
 * MEMBER_ROWS legs died on the group_members RLS policy.
 * Pure JVM, unit-tested.
 */
object GroupCreateLogic {

    /** The leg of the create chain a failure died on. */
    enum class Step { CREATE_RPC, KEY_ROWS }

    /**
     * The legs of the invite chain (§84.6: §83's "name the step
     * and the server code" treatment extended from create to the
     * other group write paths, whose failures used to collapse
     * into the same causeless fallback).
     */
    enum class InviteStep { MEMBER_ROWS, KEY_ROWS }

    /** The legs of the kick chain: remove the member, then rotate. */
    enum class KickStep { REMOVE_MEMBER, ROTATE_KEYS }

    /** The heal chain has one write leg: topping up wrapped keys. */
    enum class HealStep { KEY_ROWS }

    /** Which user-facing explanation a classified failure gets. */
    enum class Explanation { PERMISSION, NEEDS_UPGRADE, NETWORK, REFUSED, UNKNOWN }

    fun explanationOf(kind: WriteErrorKind): Explanation = when (kind) {
        WriteErrorKind.PERMISSION_DENIED -> Explanation.PERMISSION
        WriteErrorKind.SCHEMA_MISSING -> Explanation.NEEDS_UPGRADE
        WriteErrorKind.NETWORK -> Explanation.NETWORK
        WriteErrorKind.REFUSED -> Explanation.REFUSED
        WriteErrorKind.UNKNOWN -> Explanation.UNKNOWN
    }

    /**
     * The diagnostic detail carried in the REFUSED / UNKNOWN
     * lines: the server's error code when the failure came
     * from the backend (a Postgres code names the refusal
     * precisely — 23503 a dangling member id, 42501 a missing
     * grant, and so on), else the exception's own short
     * message (a local crypto failure names itself there),
     * else a plain dash rather than an empty bracket.
     */
    /**
     * §172.1: the schema-v32 join guard refused a bot because
     * the owner turned on "no AI bots may join". The server
     * raises the exact word `txbot: bot_join_blocked`; the
     * invite surfaces name that fact instead of flattening it
     * into the generic refused line.
     */
    fun isBotJoinBlocked(errorText: String?): Boolean =
        errorText.orEmpty().lowercase().contains("txbot: bot_join_blocked")

    fun detailOf(serverCode: String?, errorMessage: String?): String =
        serverCode?.takeIf { it.isNotBlank() }
            ?: errorMessage?.trim()?.takeIf { it.isNotEmpty() }
            ?: "—"
}
