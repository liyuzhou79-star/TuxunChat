package com.tuxunchat.android.util

/**
 * The TCPay receive-code QR payload: `tuxunchat://tcpay/<identifier>`.
 * Pure logic, unit-tested; bitmap encoding lives in QrBitmap.
 *
 * The identifier is the same dual-generation handle as the friend
 * code ([QrContent.friendCodeId]: the TChatID when one is set, the
 * username otherwise) and resolves through the very same doors —
 * username first, then the TChatID resolver — so a code printed
 * before a TChatID change keeps working exactly like a friend code.
 *
 * Mutual exclusion (§75.2, §85.4): the four parsers accept only
 * their own path — `user/`, `key/`, `login/`, `tcpay/` — so a
 * scanner can never mistake a receive code for a person, a key
 * or a login code.
 */
object TcpayQrContent {

    const val PREFIX = "tuxunchat://tcpay/"

    fun build(identifier: String): String = PREFIX + identifier.trim()

    /**
     * Returns the identifier when [content] is one of our receive
     * codes (either generation), null for anything else (foreign
     * QR codes included).
     */
    fun parseIdentifier(content: String): String? {
        val text = content.trim()
        if (!text.startsWith(PREFIX)) return null
        val identifier = text.removePrefix(PREFIX).trim()
        if (identifier.isEmpty() || identifier.contains('/') ||
            identifier.contains(' ')
        ) {
            return null
        }
        return if (Validation.isUsernameValid(identifier) ||
            TChatIdRules.isValid(identifier)
        ) {
            identifier
        } else {
            null
        }
    }

    fun isOurs(content: String): Boolean = parseIdentifier(content) != null
}
