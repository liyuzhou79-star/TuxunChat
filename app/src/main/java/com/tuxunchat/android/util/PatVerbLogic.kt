package com.tuxunchat.android.util

/**
 * The double-tap-avatar action verbs (§76.5). The verb is the
 * *target's* setting — the person being patted decides how the line
 * reads — snapshotted into the pat envelope by the sender, exactly
 * like the pat suffix (§29.3). Keys are stable wire values; the
 * display strings live in resources and resolve at render time.
 *
 * Anything unknown (older builds, a hand-edited profile, a future
 * verb this build predates) normalizes to [DEFAULT] so a pat line
 * always renders whole — never blank, never garbled.
 */
object PatVerbLogic {

    const val DEFAULT = "pat"

    /** The five templates the settings page offers, in display order. */
    val KEYS: List<String> = listOf("pat", "hug", "poke", "pinch", "look")

    /** The key a profile/envelope value resolves to; never null. */
    fun normalize(raw: String?): String =
        raw?.trim()?.lowercase()?.takeIf { it in KEYS } ?: DEFAULT

    /** True when [raw] names a verb this build knows (no fallback applied). */
    fun isKnown(raw: String?): Boolean =
        raw?.trim()?.lowercase() in KEYS
}
