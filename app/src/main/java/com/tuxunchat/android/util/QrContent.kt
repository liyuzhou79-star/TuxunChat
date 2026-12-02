package com.tuxunchat.android.util

/**
 * The add-friend QR payload: `tuxunchat://user/<identifier>`.
 * Pure logic, unit-tested; bitmap encoding lives in QrBitmap.
 *
 * Identifier generations (§59.11 addendum, cross-project with
 * TuxunQR): codes printed before v2.3.0 carry the account's
 * internal username; codes from v2.3.0 on carry the TChatID —
 * the identifier users actually know (§59.22 removed the
 * username from every user-facing surface, the code follows).
 * The scheme and shape do NOT change in this step: an https
 * form with App Link routing waits for the owner's landing
 * page to exist (a code must never point at a page that is not
 * there), and is recorded as the next phase in the design card.
 *
 * Parsing therefore accepts BOTH identifier shapes — a legacy
 * username (3–20 chars, letters/digits/underscore) or a TChatID
 * (1–16 chars, letters/digits; legacy values like "_0001" pass
 * through the username shape) — and the scan flow resolves the
 * identifier username-first, the same priority resolve_login_id
 * uses server-side, then via the TChatID resolver.
 */
object QrContent {

    const val PREFIX = "tuxunchat://user/"

    fun build(identifier: String): String = PREFIX + identifier.trim()

    /**
     * The identifier a NEW code for an account carries: its
     * TChatID when one is set, the username otherwise (accounts
     * that never set an ID still get a working code — it resolves
     * through the username door exactly like a legacy code).
     */
    fun friendCodeId(tchatId: String?, username: String): String =
        tchatId?.trim()?.takeIf { it.isNotEmpty() } ?: username.trim()

    /**
     * Returns the identifier when [content] is one of our
     * add-friend codes (either generation), null for anything
     * else (foreign QR codes included).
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
