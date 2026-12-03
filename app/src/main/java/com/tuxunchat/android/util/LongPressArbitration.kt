package com.tuxunchat.android.util

/**
 * Long-press arbitration (§118.1): the pure decision behind
 * "bubble menu or text selection — never both".
 *
 * The bubble's long-press and the text field's long-press watch
 * the same down event and fire on the same timeout, so the menu
 * must not open the instant its own detector fires: it waits
 * [MENU_OPEN_ARBITRATION_DELAY_MS] and asks the live supplier
 * whether a selection is active *then*. Press on text selects
 * only; press on bubble padding opens the menu only (after an
 * imperceptible delay — the long-press itself already waited
 * ~400 ms). The existing "a non-collapsed selection closes the
 * menu" stays as belt and braces.
 */
object LongPressArbitration {

    /** The menu waits this long after the long-press before opening. */
    const val MENU_OPEN_ARBITRATION_DELAY_MS = 120L

    /**
     * True when the menu may open: no text selection is active
     * right now. A live supplier — not a snapshot — answers this,
     * because the selection lands between the press and the delay.
     */
    fun shouldOpenMenu(selectionActiveNow: Boolean): Boolean = !selectionActiveNow
}
