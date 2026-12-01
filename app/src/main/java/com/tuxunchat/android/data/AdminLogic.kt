package com.tuxunchat.android.data

/** Why an admin-status check failed, in machine terms (design card §30.2). */
enum class AdminFailureKind { NEEDS_UPGRADE, NETWORK, DENIED, UNKNOWN }

/**
 * The three-state answer to "am I the admin" (§30.2, audit U4).
 *
 * The old code collapsed every failure into "not admin", so the
 * admin entry vanished whenever the phone was offline or the RPC
 * was missing, with no way to tell the two apart and no retry.
 * [Failed] keeps the reason so the UI can show it and offer a retry.
 */
sealed interface AdminCheck {
    data object Admin : AdminCheck
    data object NotAdmin : AdminCheck
    data class Failed(val kind: AdminFailureKind) : AdminCheck
}

/** Pure parsing/classification for [AdminCheck]; unit-tested. */
object AdminLogic {

    /** Raw PostgREST body of the admin_am_i RPC: `true` / `false`, maybe quoted. */
    fun fromRawResult(raw: String?): AdminCheck =
        when (raw?.trim()?.trim('"')) {
            "true" -> AdminCheck.Admin
            "false" -> AdminCheck.NotAdmin
            else -> AdminCheck.Failed(AdminFailureKind.UNKNOWN)
        }

    /**
     * Buckets a failed admin RPC by its PostgREST error code and
     * raw message. Missing-function (the schema step was not run
     * yet) wins first, then an explicit denial, then the network.
     */
    fun classifyError(code: String?, rawMessage: String, isNetwork: Boolean): AdminFailureKind {
        val raw = rawMessage.lowercase()
        return when {
            code.equals("PGRST202", ignoreCase = true) ||
                code.equals("PGRST205", ignoreCase = true) ||
                raw.contains("could not find the function") ||
                raw.contains("schema cache") ||
                raw.contains("pgrst202") ->
                AdminFailureKind.NEEDS_UPGRADE
            code == "42501" || raw.contains("42501") ||
                raw.contains("not an app admin") ||
                raw.contains("permission denied") ->
                AdminFailureKind.DENIED
            isNetwork -> AdminFailureKind.NETWORK
            else -> AdminFailureKind.UNKNOWN
        }
    }

    /** Buckets a failed admin *write/list* RPC the same way (shared by AdminRepository). */
    fun isNeedsUpgrade(code: String?, rawMessage: String): Boolean =
        classifyError(code, rawMessage, isNetwork = false) == AdminFailureKind.NEEDS_UPGRADE
}
