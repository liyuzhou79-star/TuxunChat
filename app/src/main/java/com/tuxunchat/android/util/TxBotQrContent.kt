package com.tuxunchat.android.util

/**
 * The TXBot pairing payload (§170.3):
 * `tuxunchat://txbot/pair?v=1&sid=<uuid>&code=<64 hex>`.
 * Pure logic, unit-tested; the QR is printed by the bridge on
 * the owner's AI computer, this side only reads it.
 *
 * The payload carries only a session pointer and a one-time
 * pairing code — no password, no private key, no long-lived
 * token, no bot name, no permission text. Everything the
 * confirm page shows (bot identity, fingerprint, scope,
 * device label, expiry) comes from the server's
 * txbot_pair_preview, never from this payload, so a forged QR
 * cannot dress itself up as somebody else's bot.
 *
 * The code is the server's `encode(gen_random_bytes(32), 'hex')`:
 * exactly 64 lowercase hex chars, single use, 2 minutes. The
 * parameter order is fixed and extra parameters are rejected —
 * the bridge prints exactly this shape, anything else is a
 * copying mistake or a forgery, and the scan page says so
 * instead of guessing.
 *
 * Mutual exclusion (§75.2, §85.4): this parser accepts only its
 * own path — `txbot/pair` — so a scanner can never mistake a
 * pairing code for a person, a key, a login code, a receive
 * code, a group invite, an appreciation code or an order code.
 * [isOurs] is prefix-gated wider than [parse]: anything that
 * merely looks like a TXBot code must land on the invalid-code
 * card, never on the foreign-code card that shows raw content
 * with a copy button (the §150 F1 credential rule).
 */
object TxBotQrContent {

    const val PREFIX = "tuxunchat://txbot/"

    private const val PAIR_PREFIX = "tuxunchat://txbot/pair?v=1&sid="

    /** A parsed pairing payload: session id + one-time code. */
    data class Pair(val sid: String, val code: String)

    fun build(sid: String, code: String): String =
        PAIR_PREFIX + sid.trim() + "&code=" + code.trim()

    /** True when [code] is exactly 64 lowercase hex chars. */
    fun isValidCode(code: String): Boolean {
        if (code.length != 64) return false
        return code.all { it in '0'..'9' || it in 'a'..'f' }
    }

    /** True when [sid] is a canonical lowercase UUID. */
    fun isValidSid(sid: String): Boolean {
        if (sid.length != 36) return false
        for (i in sid.indices) {
            val c = sid[i]
            val ok = if (i == 8 || i == 13 || i == 18 || i == 23) {
                c == '-'
            } else {
                c in '0'..'9' || c in 'a'..'f'
            }
            if (!ok) return false
        }
        return true
    }

    /**
     * Returns the pairing payload when [content] is exactly one
     * of ours, null for anything else (foreign QR codes and
     * malformed TXBot lookalikes included).
     */
    fun parse(content: String): Pair? {
        val text = content.trim()
        if (!text.startsWith(PAIR_PREFIX)) return null
        val rest = text.removePrefix(PAIR_PREFIX)
        val parts = rest.split("&code=")
        if (parts.size != 2) return null
        val sid = parts[0]
        val code = parts[1]
        if (!isValidSid(sid) || !isValidCode(code)) return null
        return Pair(sid, code)
    }

    /**
     * True when [content] merely wears the TXBot prefix — valid
     * or not. The scan page checks this before the friend-code
     * parser so a malformed pairing code gets the invalid-code
     * card and its raw text is never displayed.
     */
    fun isOurs(content: String): Boolean =
        content.trim().startsWith(PREFIX)
}
