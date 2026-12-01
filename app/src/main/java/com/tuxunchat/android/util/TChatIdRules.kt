package com.tuxunchat.android.util

import com.tuxunchat.android.R
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * TChatID format and change rules (design card §21, replacing the
 * §17.8 shape): 1–16 characters, letters / digits / underscore /
 * hyphen, may start with a digit — "it is just a username". The
 * server enforces the same shape (schema-v7) plus global
 * uniqueness and the change-once-a-month guard.
 *
 * Error copy comes from string resources via [Str]; the Chinese
 * literal after each lookup is only a fallback for when [Str] has
 * not been initialised (JVM unit tests), matching strings_core.xml.
 */
object TChatIdRules {

    private val SHAPE = Regex("^[A-Za-z0-9_-]{1,16}$")
    private val CHARSET = Regex("^[A-Za-z0-9_-]+$")

    const val MAX_LENGTH = 16

    fun normalize(raw: String): String = raw.trim()

    /** Returns a plain-language error, or null when [raw] is a valid TChatID. */
    fun error(raw: String): String? {
        val value = normalize(raw)
        return when {
            value.isEmpty() ->
                Str.get(R.string.tchatid_err_empty).ifEmpty { "先填一个 TChatID 吧" }
            value.length > MAX_LENGTH ->
                Str.get(R.string.tchatid_err_long).ifEmpty { "最多 16 位" }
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

    /**
     * The TChatID a brand-new account starts with (§21.2): the ID
     * the user typed on the registration form when it is present
     * and valid; otherwise the username when IT fits the shape;
     * otherwise null — the column stays NULL and the profile model
     * treats that as "not set yet". Registration must never write
     * an unvalidated value: the server format constraint is a hard
     * rejection (23514 seen on a real device).
     */
    fun initialTChatId(requested: String?, username: String): String? {
        val asked = requested?.let { normalize(it) }.orEmpty()
        if (asked.isNotEmpty()) {
            return if (isValid(asked)) asked else null
        }
        val name = normalize(username)
        return if (isValid(name)) name else null
    }

    /** Parses a PostgREST timestamptz string; null when unparseable. */
    fun parseInstant(raw: String?): Instant? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        return try {
            Instant.parse(value)
        } catch (e: Exception) {
            try {
                OffsetDateTime.parse(value).toInstant()
            } catch (e2: Exception) {
                null
            }
        }
    }

    /**
     * The first moment a formally-set ID may be changed again:
     * one calendar month after [changedAtIso]. Null when the last
     * change time is unknown (never formally changed) — the ID is
     * changeable in that case.
     */
    fun nextChangeInstant(changedAtIso: String?): Instant? {
        val changed = parseInstant(changedAtIso) ?: return null
        return changed.atZone(ZoneId.systemDefault())
            .plusMonths(1)
            .toInstant()
    }

    /** True when an ID last formally changed at [changedAtIso] may change at [now]. */
    fun canChangeAt(changedAtIso: String?, now: Instant = Instant.now()): Boolean {
        val next = nextChangeInstant(changedAtIso) ?: return true
        return !now.isBefore(next)
    }

    /** Local yyyy-MM-dd of the next allowed change, for display; null when changeable now. */
    fun nextChangeDate(changedAtIso: String?, now: Instant = Instant.now()): String? {
        val next = nextChangeInstant(changedAtIso) ?: return null
        if (!now.isBefore(next)) return null
        val date: LocalDate = next.atZone(ZoneId.systemDefault()).toLocalDate()
        return date.format(DateTimeFormatter.ISO_LOCAL_DATE)
    }
}
