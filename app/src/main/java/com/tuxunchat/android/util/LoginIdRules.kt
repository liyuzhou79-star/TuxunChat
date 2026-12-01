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

    /** Trims and case-folds a typed login identifier. */
    fun normalize(raw: String): String = raw.trim().lowercase()
}
