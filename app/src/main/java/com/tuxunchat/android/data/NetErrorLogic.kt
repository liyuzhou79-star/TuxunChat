package com.tuxunchat.android.data

import io.github.jan.supabase.exceptions.RestException

/**
 * The one shared answer to "was that a network failure?"
 * (design card §49.1). Until v2.2.18 five repositories each kept a
 * private copy of this check; the copies agreed with each other
 * but had drifted from [SendFailureLogic], missing its "timed out"
 * and "ssl" text patterns.
 *
 * The type check does most of the work: Ktor's timeout exceptions
 * extend [java.io.IOException], and so do the connect/socket
 * failures of the engine. The text patterns are the fallback for
 * exceptions the SDK wraps — KtorSupabaseHttpClient rethrows
 * timeouts untouched but wraps other failures in its own exception
 * type keeping only the message, so the message is all a caller
 * ever sees of e.g. an unresolvable host.
 *
 * §59.23 addendum (login-repair package): the pattern list grew
 * the transport forms the login audit found missing — TLS trust
 * failures whose messages never say "ssl" (a CertPathValidator
 * "trust anchor" line, a bare CertificateException), DNS wordings
 * beyond the one Android string, and handshake/TLS spellings —
 * plus a bounded cause-chain walk, because an engine that wraps
 * an IOException in its own type keeps the cause even when it
 * rewrites the message. A transport failure must never be
 * reportable as "wrong password" anywhere upstream.
 */
object NetErrorLogic {

    private val NETWORK_TEXT_PATTERNS = listOf(
        "unable to resolve host",
        "timeout",
        "timed out",
        "connection",
        "network",
        "ssl",
        // §59.23: TLS / certificate forms without the letters ssl.
        "handshake",
        "tls",
        "certificate",
        "certpathvalidator",
        "trust anchor",
        // §59.23: DNS forms beyond "unable to resolve host".
        "unknownhost",
        "no address associated",
        "name or service not known",
        "temporary failure in name resolution",
        "dns",
        // §59.23: connect-path forms.
        "failed to connect",
        "no route to host"
    )

    /** The message a failure carries, lower-cased for matching. */
    fun rawMessage(e: Throwable): String =
        ((e as? RestException)?.description ?: e.message ?: "").lowercase()

    /** True when [e] means the request never really reached the server. */
    fun isNetworkError(e: Throwable): Boolean {
        // Type first, walking a bounded cause chain: SDK engines
        // wrap the real IOException in their own exception types.
        var current: Throwable? = e
        var depth = 0
        while (current != null && depth < 6) {
            if (current is java.io.IOException) return true
            current = current.cause
            depth++
        }
        val raw = rawMessage(e)
        return NETWORK_TEXT_PATTERNS.any { raw.contains(it) }
    }
}
