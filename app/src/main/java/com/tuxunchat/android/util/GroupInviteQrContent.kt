package com.tuxunchat.android.util

/**
 * The group-invite link / QR payload (design card §92.1):
 * `tuxunchat://group/<token>`.
 *
 * The token is a 32-character lowercase hex string minted
 * server-side (schema-v23 `group_invite_link`); it identifies
 * the group and nothing else — no group key, no decryption
 * material ever rides in a link or a code. Scanning one only
 * ever opens an application page; joining still needs an
 * owner/admin to approve (see GroupInviteLogic.canReview…).
 *
 * Mutual exclusion (§75.2, §85.4): this parser accepts only
 * the `group/` path, like the other four accept only theirs —
 * `user/`, `key/`, `login/`, `tcpay/`. A scanner can never
 * mistake a group invite for a person, a key, a login code or
 * a receive code (the login blob's Base64 alphabet contains
 * hex characters, but its prefix differs, so the two shapes
 * never collide).
 */
object GroupInviteQrContent {

    const val PREFIX = "tuxunchat://group/"

    const val TOKEN_LENGTH = 32

    fun build(token: String): String = PREFIX + token.trim()

    fun isValidToken(token: String): Boolean {
        val text = token.trim()
        if (text.length != TOKEN_LENGTH) return false
        return text.all { it in '0'..'9' || it in 'a'..'f' }
    }

    /**
     * Returns the token when [content] is one of our group
     * invite links/codes, null for anything else (foreign QR
     * codes included).
     */
    fun parseToken(content: String): String? {
        val text = content.trim()
        if (!text.startsWith(PREFIX)) return null
        val token = text.removePrefix(PREFIX).trim()
        if (token.contains('/') || token.contains(' ')) return null
        return if (isValidToken(token)) token else null
    }

    fun isOurs(content: String): Boolean = parseToken(content) != null
}
