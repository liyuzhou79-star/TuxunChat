package com.tuxunchat.android.util

/** Form validation + account mapping helpers. Pure logic, unit-tested. */
object Validation {

    private val USERNAME_RE = Regex("^[A-Za-z0-9_]{3,20}$")

    /** Synthetic mailbox domain used to map usernames onto Supabase Auth. */
    const val AUTH_EMAIL_DOMAIN = "tuxunboke.cc.cd"

    /** Returns a plain-language error, or null when the username is fine. */
    fun usernameError(username: String): String? = when {
        username.isEmpty() -> "先填个用户名吧"
        username.length < 3 -> "用户名至少 3 个字符"
        username.length > 20 -> "用户名最多 20 个字符"
        !USERNAME_RE.matches(username) -> "只能用字母、数字和下划线"
        else -> null
    }

    fun isUsernameValid(username: String): Boolean = usernameError(username) == null

    fun passwordError(password: String): String? = when {
        password.isEmpty() -> "先填个密码吧"
        password.length < 8 -> "密码至少 8 位"
        else -> null
    }

    fun isPasswordValid(password: String): Boolean = passwordError(password) == null

    /** Usernames map onto Auth mailboxes: `name` -> `name@tuxunboke.cc.cd`. */
    fun authEmail(username: String): String =
        "${username.trim().lowercase()}@$AUTH_EMAIL_DOMAIN"

    fun normalizeInviteCode(raw: String): String = raw.trim().uppercase()

    fun inviteCodeError(code: String): String? =
        if (normalizeInviteCode(code).isEmpty()) "邀请码不能为空" else null
}
