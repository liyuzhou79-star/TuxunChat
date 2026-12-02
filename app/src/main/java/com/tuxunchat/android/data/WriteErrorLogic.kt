package com.tuxunchat.android.data

/**
 * The one classification ruler for backend WRITE failures
 * (§68 F1). Until v2.3.11 every repository kept its own copy of
 * the "what went wrong" logic and the copies had drifted apart:
 * a missing GRANT (Postgres 42501) read as "server not upgraded
 * yet" on the moments/groups surfaces but as its own honest
 * "server setup" line on status/profile, the friends surface
 * recognised the code only when it happened to appear in the
 * error text, and two writers still hand-matched network text
 * patterns that [NetErrorLogic] had superseded in §49.1.
 *
 * The order is deliberate: a server code is hard evidence and
 * outranks the transport guess — a 42501 that also smells like
 * a network hiccup is still a 42501. REFUSED covers the server
 * actively saying no (constraint violations, RLS policy text)
 * so callers can word it as a refusal instead of an outage.
 * Anything else is UNKNOWN and must be worded as a plain
 * failure, never as a made-up cause ("not open yet" and friends
 * are banned from fallback copy).
 */
enum class WriteErrorKind {
    /** 42501: the table/column exists but this role has no privilege (missing GRANT). */
    PERMISSION_DENIED,

    /** The table/column/function genuinely does not exist yet (schema step not run). */
    SCHEMA_MISSING,

    /** The request never really reached the server. */
    NETWORK,

    /** The server answered and refused the write: constraint or RLS policy. */
    REFUSED,

    /** Anything else; the honest generic wording applies. */
    UNKNOWN
}

object WriteErrorLogic {

    private val REFUSAL_CODES = setOf(
        "23503", // foreign_key_violation
        "23505", // unique_violation
        "23514", // check_violation
        "23P01" // exclusion_violation
    )

    /**
     * Classifies a write failure. [isNetwork] must come from
     * [NetErrorLogic.isNetworkError] at the call site (it needs
     * the Throwable for its cause-chain walk).
     */
    fun kind(errorCode: String?, errorText: String?, isNetwork: Boolean): WriteErrorKind {
        if (MomentsLogic.isPermissionDenied(errorCode, errorText)) {
            return WriteErrorKind.PERMISSION_DENIED
        }
        if (MomentsLogic.isSchemaMissing(errorCode, errorText)) {
            return WriteErrorKind.SCHEMA_MISSING
        }
        if (isNetwork) return WriteErrorKind.NETWORK
        val text = errorText.orEmpty().lowercase()
        if (errorCode.orEmpty() in REFUSAL_CODES ||
            text.contains("row-level security") ||
            text.contains("violates") ||
            (text.contains("new row") && text.contains("policy"))
        ) {
            return WriteErrorKind.REFUSED
        }
        return WriteErrorKind.UNKNOWN
    }
}
