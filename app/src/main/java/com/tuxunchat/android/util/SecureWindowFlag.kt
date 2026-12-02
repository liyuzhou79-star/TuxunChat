package com.tuxunchat.android.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Single ownership of the window's FLAG_SECURE (§60 F3).
 *
 * Two features want the flag: the user's "hide in recents"
 * privacy switch (a standing preference) and screens that must
 * never be captured while shown (the §59.17 temp room). When
 * both wrote the window flag directly, leaving the temp room
 * cleared the privacy switch's flag, and a recomposition of the
 * root could clear the room's flag mid-visit.
 *
 * Now nobody touches the window but MainActivity: it applies
 * FLAG_SECURE exactly when `hideInRecents || held` is true.
 * Screens only acquire/release a named hold here.
 */
object SecureWindowFlag {

    private val holders = MutableStateFlow<Set<String>>(emptySet())
    private val _held = MutableStateFlow(false)

    /** True while at least one screen holds the flag. */
    val held: StateFlow<Boolean> = _held

    /** Marks [token] as needing FLAG_SECURE (idempotent per token). */
    fun acquire(token: String) {
        val next = holders.value + token
        if (next != holders.value) {
            holders.value = next
            _held.value = next.isNotEmpty()
        }
    }

    /** Drops [token]'s hold; the flag stays while others hold it. */
    fun release(token: String) {
        val next = holders.value - token
        if (next != holders.value) {
            holders.value = next
            _held.value = next.isNotEmpty()
        }
    }
}
