package com.tuxunchat.android.data

/**
 * The key-change authorization gate's pure cadence rules
 * (design card §75.6).
 *
 * When a friend shows up under a public key this device has never
 * seen, their messages are held (rendered undecryptable) until
 * the account owner authorizes the new key in that conversation.
 * The authorization card appears in the timeline the moment the
 * gate triggers, and re-appears every time five MORE of their
 * messages have been held since the card last showed — insistent
 * enough not to be missed, never a per-message nag.
 */
object KeyGateLogic {

    /** Held messages between two showings of the card. */
    const val REPROMPT_EVERY = 5

    /**
     * True when a card should be stamped now: the gate just
     * triggered (no card yet), or the held count has crossed the
     * next multiple of [REPROMPT_EVERY] beyond the count the last
     * card was stamped at.
     */
    fun shouldStampCard(heldCount: Int, heldAtLastCard: Int, hasCard: Boolean): Boolean {
        if (!hasCard) return heldCount >= 0
        if (heldCount <= heldAtLastCard) return false
        val nextThreshold = heldAtLastCard + REPROMPT_EVERY
        return heldCount >= nextThreshold
    }
}
