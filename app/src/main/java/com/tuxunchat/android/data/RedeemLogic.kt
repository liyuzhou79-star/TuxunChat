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
}
