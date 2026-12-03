package com.tuxunchat.android.util

/**
 * The appreciation QR payload: `tuxunchat://appreciate/<userId>`.
 * Pure logic, unit-tested; bitmap encoding lives in QrBitmap.
 *
 * Mutual exclusion (§75.2, §85.4): the parser accepts only its
 * own path, so a scanner can never mistake an appreciation code
 * for a person, a key, a login code or a receive code.
 */
object AppreciateQrContent {

    const val PREFIX = "tuxunchat://appreciate/"

    fun build(userId: String): String = PREFIX + userId.trim()

    /**
     * Returns the user id when [content] is one of our
     * appreciation codes, null for anything else (foreign QR
     * codes included). The pay page resolves the id to a profile
     * and fails gracefully when it names nobody.
     */
    fun parseUserId(content: String): String? {
        val text = content.trim()
        if (!text.startsWith(PREFIX)) return null
        val id = text.removePrefix(PREFIX).trim()
        if (id.isEmpty() || id.contains('/') || id.contains(' ')) {
            return null
        }
        return id
    }

    fun isOurs(content: String): Boolean = parseUserId(content) != null
}
