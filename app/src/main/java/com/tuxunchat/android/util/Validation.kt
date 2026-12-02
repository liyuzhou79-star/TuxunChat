package com.tuxunchat.android.util

import com.tuxunchat.android.R

/**
 * Form validation + account mapping helpers. Pure logic, unit-tested.
 *
 * Error copy comes from string resources (§17.4) via [Str]; the
 * Chinese literal after each lookup is only a fallback for when
 * [Str] has not been initialised (JVM unit tests), where it must
 * match the values/strings.xml text.
 */
object Validation {

    private val USERNAME_RE = Regex("^[A-Za-z0-9_]{3,20}$")

    /** Synthetic mailbox domain used to map usernames onto Supabase Auth. */
    const val AUTH_EMAIL_DOMAIN = "tuxunboke.cc.cd"

    /**
     * The mailbox domain accounts registered BEFORE v1.9.1 carry:
     * the domain was switched to [AUTH_EMAIL_DOMAIN] on 2026-12-01,
     * but an auth account's email never changes afterwards — a
     * pre-switch account (e.g. one registered on 2026-12-01 with
     * an older build) still lives under this domain, and signing
     * in with the new domain knocks on a door that does not exist
     * ("invalid credentials" forever, however correct the
     * password is). Login therefore retries once under this
     * domain when — and only when — the first attempt is refused
     * as a credentials error (§59.23). Registration NEVER uses
     * it: new accounts are born under the current domain.
     */
    const val LEGACY_AUTH_EMAIL_DOMAIN = "tuxunchat.app"

    /** Returns a plain-language error, or null when the username is fine. */
    fun usernameError(username: String): String? = when {
        username.isEmpty() ->
            Str.get(R.string.validation_username_empty).ifEmpty { "先填个用户名吧" }
        username.length < 3 ->
            Str.get(R.string.validation_username_short).ifEmpty { "用户名至少 3 个字符" }
        username.length > 20 ->
            Str.get(R.string.validation_username_long).ifEmpty { "用户名最多 20 个字符" }
        !USERNAME_RE.matches(username) ->
            Str.get(R.string.validation_username_chars).ifEmpty { "只能用字母、数字和下划线" }
        else -> null
    }

    fun isUsernameValid(username: String): Boolean = usernameError(username) == null

    /**
     * Login-form account check (§24.2): the field accepts a username
     * OR a TChatID, and a TChatID can be as short as one character,
     * so the registration username rules (3–20 chars) must NOT be
     * applied here — only "something was typed" is checked locally;
     * everything else is the server resolver's call.
     */
    fun loginAccountError(account: String): String? =
        if (account.isBlank()) {
            Str.get(R.string.validation_username_empty).ifEmpty { "先填个用户名吧" }
        } else {
            null
        }

    fun passwordError(password: String): String? = when {
        password.isEmpty() ->
            Str.get(R.string.validation_password_empty).ifEmpty { "先填个密码吧" }
        password.length < 8 ->
            Str.get(R.string.validation_password_short).ifEmpty { "密码至少 8 位" }
        else -> null
    }

    fun isPasswordValid(password: String): Boolean = passwordError(password) == null

    /** Usernames map onto Auth mailboxes: `name` -> `name@tuxunboke.cc.cd`. */
    fun authEmail(username: String): String =
        "${username.trim().lowercase()}@$AUTH_EMAIL_DOMAIN"

    /** The same mapping under an explicit domain (the legacy-door retry, §59.23). */
    fun authEmail(username: String, domain: String): String =
        "${username.trim().lowercase()}@$domain"

    fun normalizeInviteCode(raw: String): String = raw.trim().uppercase()

    fun inviteCodeError(code: String): String? =
        if (normalizeInviteCode(code).isEmpty()) {
            Str.get(R.string.validation_invite_empty).ifEmpty { "邀请码不能为空" }
        } else {
            null
        }
}
