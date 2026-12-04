package com.tuxunchat.android.util

/**
 * The order-code payment payload (§167.3): `tuxunchat://pay?code=<32 hex>`.
 * Pure logic, unit-tested; the QR is printed by the merchant app
 * (TuxunDL), this side only reads it.
 *
 * The code carries only the order pointer — no amount, no merchant
 * name. Everything the confirm page shows (merchant name, item,
 * locked amount, expiry) comes from the server's tcpay_order_detail,
 * never from this payload. A bare 32-char code is accepted too, for
 * the manual-entry card on the scan page.
 *
 * The code is the server's `encode(gen_random_bytes(16), 'hex')`:
 * exactly 32 lowercase hex chars. Uppercase hex is NOT accepted —
 * the server never prints it, so uppercase here means a copying
 * mistake, and the page says so instead of guessing.
 *
 * Mutual exclusion (§75.2, §85.4): this parser accepts only its
 * own path — `pay?code=` — so a scanner can never mistake an
 * order code for a person, a key, a login code, a receive code,
 * a group invite or an appreciation code.
 */
object OrderCodeContent {

    const val PREFIX = "tuxunchat://pay?code="

    fun build(code: String): String = PREFIX + code.trim()

    /** True when [code] is exactly 32 lowercase hex chars. */
    fun isValidCode(code: String): Boolean {
        if (code.length != 32) return false
        return code.all { it in '0'..'9' || it in 'a'..'f' }
    }

    /**
     * Returns the order code when [content] is one of ours (the
     * full `tuxunchat://pay?code=…` link or a bare 32-char code),
     * null for anything else (foreign QR codes included).
     */
    fun parseCode(content: String): String? {
        val text = content.trim()
        if (text.startsWith(PREFIX)) {
            val code = text.removePrefix(PREFIX).trim()
            return if (isValidCode(code)) code else null
        }
        return if (isValidCode(text)) text else null
    }

    fun isOurs(content: String): Boolean = parseCode(content) != null
}
