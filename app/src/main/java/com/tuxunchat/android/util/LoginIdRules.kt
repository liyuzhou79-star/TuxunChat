package com.tuxunchat.android.util

/**
 * Login identifier rules (design card §24.2): the login form takes
 * a username OR a TChatID in one field. Before the value goes to
 * the server-side resolver (schema-v9 `resolve_login_id`, matched
 * with lower() on both columns) it is normalised the same way the
 * resolver compares: surrounding whitespace goes away and case is
 * folded. Kotlin's no-arg lowercase() is locale-independent, so
 * the fold is stable on every device.
 *
 * Pure logic, unit-tested. Resolution itself happens live on every
 * login — nothing about the mapping is ever cached on the device,
 * so an ID changed a second ago signs in with the new value.
 */
object LoginIdRules {

    /**
     * Trims and case-folds a typed login identifier.
     *
     * §59.23 addendum: zero-width characters (U+200B–U+200D,
     * U+FEFF) are stripped first — some IMEs/autofill paths pad a
     * typed ID with invisible characters the user cannot see or
     * remove, and an ID's legal charset (letters, digits,
     * underscore) never contains them, so stripping can only ever
     * remove contamination, never content. (The password field is
     * deliberately NOT treated this way — its semantics stay the
     * user's own.)
     */
    fun normalize(raw: String): String = raw
        .replace("\u200B", "")
        .replace("\u200C", "")
        .replace("\u200D", "")
        .replace("\uFEFF", "")
        .trim()
        .lowercase()
}
