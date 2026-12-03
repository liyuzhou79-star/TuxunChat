package com.tuxunchat.android.data

/**
 * Session permanence logic (§59.21): the pure decisions behind
 * "a sign-in stays valid until the server itself refuses it".
 *
 * Two questions live here:
 *  1. Snapshot throttling — after the SDK rotates a refresh
 *     token, the registry snapshot must follow; but writing the
 *     registry file on every auth event is waste, so a write
 *     only happens when the refresh token actually changed.
 *  2. Failure classification — a failed session import may only
 *     be called "expired" when the SERVER refused the refresh
 *     token. A network failure proves nothing about the token,
 *     and calling it expired used to lock healthy accounts out
 *     (and re-using a rotated token can trip GoTrue's reuse
 *     detection and revoke every session of the user).
 *  3. Snapshot ownership (§118.7) — a snapshot is written for
 *     the account the LIVE session belongs to, not for whichever
 *     account the device happens to be bound to at that moment:
 *     the session is authoritative, the binding is a copy of the
 *     same fact, and a null binding must never drop a live
 *     rotation (that gap is how a snapshot went stale and the
 *     next cold start imported a dead token).
 *
 * The classification reads machine signals only: the IO/network
 * shape via [NetErrorLogic], the RestException's machine error
 * code (a stable API contract, not localized text), its
 * description, and the HTTP status. Both entry points take raw
 * values so unit tests need no SDK exception objects.
 */
object SessionHealthLogic {

    enum class FailureKind { NETWORK, REJECTED, UNKNOWN }

    /**
     * True when the stored snapshot should be rewritten: the
     * refresh token changed, or either side is missing/unreadable
     * (a snapshot we cannot read must not block the fresh one).
     */
    fun shouldPersistSnapshot(storedRefreshToken: String?, newRefreshToken: String?): Boolean {
        if (newRefreshToken.isNullOrBlank()) return false
        if (storedRefreshToken.isNullOrBlank()) return true
        return storedRefreshToken != newRefreshToken
    }

    /**
     * Which account a live session's snapshot belongs to (§118.7):
     * the session's own user id, full stop. The device binding is
     * the same fact copied elsewhere — it must never gate the
     * write, and a session with no user id has no owner: falling
     * back to the binding would write one account's token under
     * another account's row. [boundUid] is taken only so the call
     * site reads the precedence aloud (session wins over binding).
     */
    fun snapshotUid(sessionUserId: String?, boundUid: String?): String? =
        sessionUserId?.takeIf { it.isNotBlank() }

    /** GoTrue machine codes / description fragments that mean "this refresh token is dead". */
    private val REJECTION_MARKERS = listOf(
        "refresh_token_not_found",
        "refresh_token_already_used",
        "invalid_refresh_token",
        "refresh token",
        "invalid_grant",
        "session_not_found",
        "session from session_id",
        "revoked"
    )

    /**
     * Classifies a session-import / refresh failure from its raw
     * signals. [isNetwork] is NetErrorLogic's verdict; [errorCode]
     * is the server's machine code (RestException.error or the
     * AuthErrorCode name); [description] the server's description
     * text (matched case-insensitively, markers are API strings,
     * not UI copy); [statusCode] the HTTP status when known.
     */
    fun classifyFailure(
        isNetwork: Boolean,
        errorCode: String?,
        description: String?,
        statusCode: Int?
    ): FailureKind {
        if (isNetwork) return FailureKind.NETWORK
        val code = (errorCode ?: "").lowercase()
        val desc = (description ?: "").lowercase()
        if (REJECTION_MARKERS.any { it in code || it in desc }) {
            return FailureKind.REJECTED
        }
        // In the refresh-token context a bare 400 from GoTrue is
        // the invalid-grant family (validation of the token
        // itself); a 5xx says nothing about the token.
        if (statusCode == 400) return FailureKind.REJECTED
        return FailureKind.UNKNOWN
    }

    /** Throwable adapter: extracts the raw signals and classifies. */
    fun classifyFailure(e: Throwable): FailureKind {
        val rest = e as? io.github.jan.supabase.exceptions.RestException
        val authRest = e as? io.github.jan.supabase.auth.exception.AuthRestException
        return classifyFailure(
            isNetwork = NetErrorLogic.isNetworkError(e),
            errorCode = authRest?.errorCode?.name ?: rest?.error,
            description = rest?.description ?: e.message,
            // The HTTP status is not read off the exception here:
            // GoTrue rejections always carry a machine code or a
            // marker description, which the rules above catch.
            statusCode = null
        )
    }
}

/**
 * Registration identity derivation (§59.22): the user-facing
 * "username" is gone — registration collects a nickname and a
 * TChatID, and the internal username key (which the synthetic
 * mailbox and the login resolver both hang off) is DERIVED from
 * the TChatID, character for character. Keeping the derived key
 * identical to the TChatID means the login resolver's fallback
 * (treat the typed text as the username when the RPC is
 * unavailable) keeps working for new accounts, and a collision
 * with an existing login identity surfaces as the plain
 * "this TChatID is taken" answer — the login-ID space is shared,
 * so taken is taken.
 */
object RegistrationIdentity {

    fun deriveUsername(tchatId: String): String = tchatId.trim()
}

/**
 * The auth landing view machine (§59.21, task B): the login page
 * is no longer a dead end for an expired saved account. Views:
 * FORM (the login/register form) and ACCOUNTS (the saved-account
 * list). Pure transitions, unit-tested; the composable only
 * renders what this logic decides.
 */
object AuthLandingLogic {

    enum class View { FORM, ACCOUNTS }

    enum class BackAction { SHOW_ACCOUNTS, SHOW_FORM, SYSTEM }

    /** Arrival: always the form first (the §28.5 prefill lands ready to type). */
    fun initialView(): View = View.FORM

    /** Whether the "saved accounts" entry belongs on the form at all. */
    fun accountsEntryVisible(accountCount: Int): Boolean = accountCount > 0

    /**
     * System back on the auth page:
     *  - in ACCOUNTS → back to the form;
     *  - in FORM carrying an expired-account prefill, with other
     *    accounts to go to → the accounts list (never straight
     *    out of the app from a state the user was pushed into);
     *  - otherwise the system default (plain login root).
     */
    fun onBack(view: View, prefillActive: Boolean, accountCount: Int): BackAction =
        when {
            view == View.ACCOUNTS -> BackAction.SHOW_FORM
            prefillActive && accountCount > 0 -> BackAction.SHOW_ACCOUNTS
            else -> BackAction.SYSTEM
        }
}
