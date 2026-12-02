package com.tuxunchat.android.util

/**
 * The login chain's failure classifier (§59.23 addendum).
 *
 * The rule the classmate's case taught: "wrong password" may ONLY
 * ever be shown when the server explicitly refused the
 * credentials. Every transport form (DNS, connect, timeout, TLS),
 * every rate limit and every 5xx gets its own honest wording —
 * before this classifier existed, the login error mapping had no
 * rate-limit and no server-error branch at all, and the shared
 * network check missed the TLS trust-anchor and several DNS
 * wordings, so those failures fell through to a vague "sign-in
 * failed" that users read as a password problem.
 *
 * Pure and sample-tested: callers pass the already-computed
 * network verdict, the lower-cased raw error text (description +
 * error code, the repositories' rawMessage shape) and the HTTP
 * status when the exception carries one (-1 when unknown).
 * First match wins; the order is part of the contract:
 * an explicit credentials refusal is never masked by a later
 * branch, and a 429 is a server answer, not a transport failure.
 */
object LoginErrorLogic {

    enum class Kind {
        /** The server explicitly refused these credentials. */
        CREDENTIALS,
        NOT_CONFIRMED,
        GRANT_MISSING,
        RATE_LIMITED,
        NETWORK,
        SERVER,
        UNKNOWN
    }

    fun classify(isNetwork: Boolean, raw: String, statusCode: Int): Kind {
        val text = raw.lowercase()
        return when {
            text.contains("invalid login credentials") ||
                text.contains("invalid credentials") ||
                text.contains("invalid_credentials") -> Kind.CREDENTIALS
            text.contains("email not confirmed") -> Kind.NOT_CONFIRMED
            text.contains("42501") || text.contains("permission denied") ->
                Kind.GRANT_MISSING
            statusCode == 429 ||
                text.contains("over_request_rate_limit") ||
                text.contains("over_email_send_rate_limit") ||
                text.contains("rate limit") ||
                text.contains("too many requests") -> Kind.RATE_LIMITED
            isNetwork -> Kind.NETWORK
            statusCode in 500..599 ||
                text.contains("internal server error") ||
                text.contains("server error") ||
                text.contains("bad gateway") ||
                text.contains("service unavailable") ||
                text.contains("gateway timeout") ||
                text.contains("database error") -> Kind.SERVER
            else -> Kind.UNKNOWN
        }
    }
}
