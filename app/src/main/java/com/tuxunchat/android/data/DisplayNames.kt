package com.tuxunchat.android.data

import com.tuxunchat.android.R
import com.tuxunchat.android.util.Str

/**
 * The single name-resolution rule of the app (design card §13.2):
 * my local remark for a person wins over their nickname, which wins
 * over their username. Remarks live only on this device — they are
 * my way of naming someone, so every surface (conversation list,
 * contacts, chat header, group bubbles, moments, notifications)
 * resolves through here instead of reading Profile fields directly.
 * Pure logic, unit-tested.
 */
object DisplayNames {

    /** Remarks are single-line labels; longer input is truncated. */
    const val REMARK_MAX = 24

    /**
     * The ONLY permitted stand-in when a person's name cannot be
     * resolved at all (§28.7): a neutral "we don't know", never a
     * generic role word like 好友/群成员 — those read as real names
     * in a list and once shipped as a fake liker in Moments.
     * §35.3: the label itself follows the UI language through
     * resources; this constant is the resource-missing fallback.
     */
    const val UNKNOWN = "未知用户"

    /** The unknown label in the current UI language. */
    private fun unknownLabel(): String =
        Str.get(R.string.chat_peer_fallback).ifEmpty { UNKNOWN }

    /** A resolved name, or the unknown label when there is none to show. */
    fun nameOrUnknown(shownName: String?): String =
        shownName?.takeIf { it.isNotBlank() } ?: unknownLabel()

    /** [resolve] with the unknown-label floor for a missing profile. */
    fun resolveOrUnknown(profile: Profile?, remark: String?): String =
        profile?.let { resolve(it, remark) } ?: unknownLabel()

    /** The name to show for [profile], given my stored [remark] (may be null/blank). */
    fun resolve(profile: Profile, remark: String?): String {
        val cleaned = sanitize(remark)
        return cleaned ?: profile.shownName
    }

    /** Same rule when only the pre-baked display name is at hand. */
    fun resolveName(shownName: String, remark: String?): String {
        val cleaned = sanitize(remark)
        return cleaned ?: shownName
    }

    /** A copy of [profile] whose display name carries the remark, for name-driven UI. */
    fun withRemark(profile: Profile, remark: String?): Profile {
        val cleaned = sanitize(remark) ?: return profile
        return profile.copy(displayName = cleaned)
    }

    /**
     * Cleans a remark for storage: whitespace (incl. newlines) folded,
     * trimmed, capped at [REMARK_MAX] chars. Null when nothing usable
     * remains — an empty remark means "no remark".
     */
    fun sanitize(raw: String?): String? {
        if (raw == null) return null
        val folded = raw.replace(WHITESPACE, " ").trim()
        if (folded.isEmpty()) return null
        return folded.take(REMARK_MAX)
    }

    private val WHITESPACE = Regex("\\s+")
}
