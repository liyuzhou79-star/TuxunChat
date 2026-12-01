package com.tuxunchat.android.util

/**
 * The add-friend QR payload: `tuxunchat://user/<username>`.
 * Pure logic, unit-tested; bitmap encoding lives in QrBitmap.
 */
object QrContent {

    const val PREFIX = "tuxunchat://user/"

    fun build(username: String): String = PREFIX + username.trim()

    /**
     * Returns the username when [content] is one of our add-friend
     * codes, null for anything else (foreign QR codes included).
     */
    fun parseUsername(content: String): String? {
        val text = content.trim()
        if (!text.startsWith(PREFIX)) return null
        val username = text.removePrefix(PREFIX).trim()
        if (username.isEmpty() || username.contains('/') || username.contains(' ')) return null
        return if (Validation.isUsernameValid(username)) username else null
    }

    fun isOurs(content: String): Boolean = parseUsername(content) != null
}
