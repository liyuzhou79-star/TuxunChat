package com.tuxunchat.android.util

/**
 * The legacy-mailbox retry decision (§59.23): pure logic over
 * the first sign-in failure's raw signals.
 *
 * A retry under the pre-v1.9.1 mailbox domain is ONLY earned by
 * a credentials refusal — the one shape that means "this exact
 * mailbox + password pair is not recognised", which is exactly
 * what knocking on the wrong domain produces. A network failure
 * proves nothing about domains (and a retry would just fail
 * slower); an unconfirmed-email or server answer names its own
 * problem and must surface as-is. When both doors refuse, the
 * caller reports the FIRST failure's message — the second
 * attempt is an implementation detail that must never leak its
 * error shape into what the user reads.
 */
object LoginFallbackLogic {

    /**
     * [rawSignal] is the failure's machine text (description +
     * error code, lowercased — the same composite the repository's
     * error mappers match on).
     */
    fun shouldRetryWithLegacyDomain(isNetwork: Boolean, rawSignal: String?): Boolean {
        if (isNetwork) return false
        val raw = rawSignal?.lowercase().orEmpty()
        return raw.contains("invalid login credentials") ||
            raw.contains("invalid credentials") ||
            raw.contains("invalid_credentials")
    }
}
