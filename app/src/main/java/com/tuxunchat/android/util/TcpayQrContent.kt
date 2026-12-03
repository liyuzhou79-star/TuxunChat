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
     * A fixed-amount receive code (§121.8):
     * `tuxunchat://tcpay/<identifier>:<amount>`. The amount rides
     * in the payload so the scanner cannot change it.
     */
    fun buildFixed(identifier: String, amount: Long): String =
        PREFIX + identifier.trim() + ":" + amount

    /**
     * Returns the (identifier, amount) of a fixed-amount code, or
     * null when the content is not one. The amount must be a
     * positive integer in the single-receive range (1–1000).
     */
    fun parseFixed(content: String): Pair<String, Long>? {
        val text = content.trim()
        if (!text.startsWith(PREFIX)) return null
        val rest = text.removePrefix(PREFIX)
        val colon = rest.lastIndexOf(':')
        if (colon <= 0) return null
        val identifier = rest.substring(0, colon).trim()
        val amountText = rest.substring(colon + 1).trim()
        val amount = amountText.toLongOrNull() ?: return null
        if (identifier.isEmpty() || identifier.contains('/') ||
            identifier.contains(' ') || amount !in 1..1000
        ) {
            return null
        }
        if (!Validation.isUsernameValid(identifier) &&
            !TChatIdRules.isValid(identifier)
        ) {
            return null
        }
        return identifier to amount
    }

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
