package com.tuxunchat.android.data

/**
 * Why a 1:1 send failed, in the four shapes the UI can act on
 * (design card §19.2). Until v2.0.0 every send failure collapsed
 * into one Boolean and the chat page always said "check your
 * network" — including when the server had actively rejected the
 * row (RLS policy / check constraint), which sent the owner
 * debugging his Wi-Fi instead of his server rules.
 */
enum class SendFailureKind {
    /** The request never reached the server (or the reply never came back). */
    NETWORK,

    /** The server answered and refused the row: policy, grant or constraint. */
    SERVER_REJECTED,

    /** Local key material missing or the seal failed — nothing was sent. */
    KEY,

    /**
     * §168 F4: a failed attachment row whose sealed file is in
     * neither the bucket nor the on-device cache (or cannot be
     * re-uploaded). Retrying it this round cannot land, so the
     * outbox may skip past it instead of starving every later
     * row forever; the row itself stays failed and is retried
     * next round like any other.
     */
    ATTACHMENT_UNAVAILABLE,

    /** Anything else; the generic wording stays honest. */
    UNKNOWN
}

/** §175.8: typed result of one 1:1 send attempt. */
sealed interface SendOutcome {
    data object Ok : SendOutcome
    data class Failed(val kind: SendFailureKind) : SendOutcome

    val succeeded: Boolean get() = this is Ok
    val failureKind: SendFailureKind?
        get() = (this as? Failed)?.kind
}

/** Pure classification of a send failure; unit-tested. */
object SendFailureLogic {

    private val REJECT_CODES = setOf(
        "42501", // insufficient_privilege (RLS / grants)
        "23514", // check_violation
        "23503", // foreign_key_violation
        "23505", // unique_violation
        "42P01", // undefined_table
        "42883", // undefined_function
        "PGRST204", // column not in schema cache
        "PGRST202" // function not in schema cache
    )

    fun classify(errorCode: String?, errorText: String?, isIoError: Boolean): SendFailureKind {
        val text = errorText.orEmpty().lowercase()
        if (isIoError ||
            text.contains("unable to resolve host") ||
            text.contains("unknownhost") ||
            text.contains("timeout") ||
            text.contains("timed out") ||
            text.contains("connection") ||
            text.contains("network") ||
            text.contains("ssl")
        ) {
            return SendFailureKind.NETWORK
        }
        if (errorCode.orEmpty() in REJECT_CODES) return SendFailureKind.SERVER_REJECTED
        if (text.contains("permission denied") ||
            text.contains("row-level security") ||
            text.contains("violates") ||
            text.contains("check constraint") ||
            text.contains("new row") && text.contains("policy")
        ) {
            return SendFailureKind.SERVER_REJECTED
        }
        return SendFailureKind.UNKNOWN
    }
}
