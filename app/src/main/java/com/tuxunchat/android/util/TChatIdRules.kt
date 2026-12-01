package com.tuxunchat.android.util

import com.tuxunchat.android.R

/**
 * TChatID format rules (design card §17.8), mirroring WeChat IDs:
 * starts with a letter, 6–20 characters, letters / digits /
 * underscore / hyphen only. Pure logic, unit-tested; the server
 * enforces the same shape plus global uniqueness and the
 * change-only-once guard (schema-v6).
 *
 * Error copy comes from string resources via [Str]; the Chinese
 * literal after each lookup is only a fallback for when [Str] has
 * not been initialised (JVM unit tests), matching strings_core.xml.
 */
object TChatIdRules {

    private val SHAPE = Regex("^[A-Za-z][A-Za-z0-9_-]{5,19}$")
    private val CHARSET = Regex("^[A-Za-z0-9_-]+$")

    fun normalize(raw: String): String = raw.trim()

    /** Returns a plain-language error, or null when [raw] is a valid TChatID. */
    fun error(raw: String): String? {
        val value = normalize(raw)
        return when {
            value.isEmpty() ->
                Str.get(R.string.tchatid_err_empty).ifEmpty { "先填一个 TChatID 吧" }
            value.length < 6 ->
                Str.get(R.string.tchatid_err_short).ifEmpty { "至少 6 位" }
            value.length > 20 ->
                Str.get(R.string.tchatid_err_long).ifEmpty { "最多 20 位" }
            !value.first().isLetter() ->
                Str.get(R.string.tchatid_err_start).ifEmpty { "要以字母开头" }
            !CHARSET.matches(value) ->
                Str.get(R.string.tchatid_err_chars)
                    .ifEmpty { "只能用字母、数字、下划线和短横线" }
            !SHAPE.matches(value) ->
                Str.get(R.string.tchatid_err_chars)
                    .ifEmpty { "只能用字母、数字、下划线和短横线" }
            else -> null
        }
    }

    fun isValid(raw: String): Boolean = error(raw) == null
}
