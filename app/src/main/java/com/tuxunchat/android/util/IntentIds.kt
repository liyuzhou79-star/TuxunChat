package com.tuxunchat.android.util

/**
 * Shape check for ids that arrive through intent extras (§52 F2).
 *
 * MainActivity is exported (launcher + shortcuts), so any app can
 * fire an explicit intent carrying the notification extras. Their
 * values used to flow straight into navigation routes; a crafted
 * value with route separators could break navigation or land on an
 * unintended in-session destination. Real peer and group ids are
 * server-issued UUIDs, so a conservative charset check costs the
 * legitimate flows nothing and drops malformed input silently.
 * Pure and unit-tested.
 */
object IntentIds {

    private const val MAX_LENGTH = 64

    fun isPlausibleId(value: String?): Boolean {
        if (value.isNullOrEmpty() || value.length > MAX_LENGTH) return false
        // ASCII only on purpose: Char.isLetterOrDigit() also admits
        // CJK and other scripts, which no server-issued id contains.
        return value.all {
            it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' ||
                it == '-' || it == '_'
        }
    }
}
