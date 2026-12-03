package com.tuxunchat.android.util

/**
 * FCM registration-token shape rules (§119): a token is only worth
 * uploading when it looks like a real Firebase token. The check is
 * deliberately loose — Firebase rotates the exact format — but it
 * still rejects the empty / blank / obviously-truncated values a
 * failed registration hands back, so a bad token never overwrites
 * the good one in push_tokens.
 * Pure JVM, unit-tested.
 */
object FcmTokenLogic {

    /** Shortest plausible Firebase token (real ones are ~140+ chars). */
    const val MIN_TOKEN_LENGTH = 32

    /** True when [token] is worth storing and uploading. */
    fun isUsable(token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        val cleaned = token.trim()
        if (cleaned.length < MIN_TOKEN_LENGTH) return false
        // A token is one opaque string — whitespace inside means it
        // was cut or pasted wrong, never a real registration.
        if (cleaned.any { it.isWhitespace() }) return false
        return true
    }

    /** The token as it should be stored (trimmed), or null when unusable. */
    fun cleaned(token: String?): String? =
        token?.trim()?.takeIf { isUsable(it) }
}
