package com.tuxunchat.android.data

/**
 * Invite-code redemption helpers (design card §34.1). The rate
 * limiter lives server-side (schema-v14): after too many failed
 * attempts the redeem RPC raises an exception whose message
 * carries [RATE_LIMITED_MARKER]. That marker string is the single
 * contract between the SQL function and the app — the SQL side
 * must never reword it, and the app matches it here, purely, so
 * the classification is unit-tested instead of buried in a catch
 * block. On a server without schema-v14 the marker never appears
 * and redemption behaves exactly as before (fail-soft).
 */
object RedeemLogic {

    /** Marker raised by redeem_invite_code while an account is locked out. */
    const val RATE_LIMITED_MARKER = "redeem rate limited"

    /** True when a raw RPC error text carries the rate-limit marker. */
    fun isRateLimited(raw: String?): Boolean =
        raw?.lowercase()?.contains(RATE_LIMITED_MARKER) == true

    /** What the redeem RPC call itself reported (design card §75.13). */
    enum class CallResult { ACTIVATED, REFUSED, LIMITED, UNKNOWN }

    /** What the activation page does with a submit (design card §75.13). */
    enum class Verdict { PASS, BAD_CODE, LIMITED, RETRY }

    /**
     * The activation verdict (§75.13, the yz case): the server's
     * activated flag is the ONLY authority. A call that reported
     * ACTIVATED passes; ANY call result passes when the re-read
     * says the account is activated — including a REFUSED re-tap
     * of a code the user's own earlier tap already consumed, and
     * an UNKNOWN result whose response was lost after the server
     * committed. Only a not-activated re-read may show an error:
     * LIMITED says wait, UNKNOWN says tap again (the re-read on
     * the next tap settles it), REFUSED is the genuine bad code.
     */
    fun verdict(call: CallResult, serverActivated: Boolean): Verdict = when {
        serverActivated || call == CallResult.ACTIVATED -> Verdict.PASS
        call == CallResult.LIMITED -> Verdict.LIMITED
        call == CallResult.UNKNOWN -> Verdict.RETRY
        else -> Verdict.BAD_CODE
    }
}
