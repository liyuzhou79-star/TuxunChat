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
 */
object NetErrorLogic {

    private val NETWORK_TEXT_PATTERNS = listOf(
        "unable to resolve host",
        "timeout",
        "timed out",
        "connection",
        "network",
        "ssl"
    )

    /** The message a failure carries, lower-cased for matching. */
    fun rawMessage(e: Throwable): String =
        ((e as? RestException)?.description ?: e.message ?: "").lowercase()

    /** True when [e] means the request never really reached the server. */
    fun isNetworkError(e: Throwable): Boolean {
        if (e is java.io.IOException) return true
        val raw = rawMessage(e)
        return NETWORK_TEXT_PATTERNS.any { raw.contains(it) }
    }
}
