package com.tuxunchat.android.data

/**
 * Which messages are worth decrypt-probing to decide whether the
 * cached peer key is stale (design card §46 F2, audit C2's probe).
 *
 * The old probe scanned EVERY incoming text row oldest-first and
 * refreshed only when none of them opened. When a peer rotates
 * keys mid-conversation that test can never fire: the old rows
 * still open with the old (cached) key, so the scan reports
 * "fine" while every new row stays undecryptable. And in a long
 * conversation the failing case made the probe decrypt the whole
 * history on the main thread.
 *
 * The signal lives at the newest end: the peer's most recent rows
 * are necessarily sealed to their current key, so if the cached
 * key opens none of the newest few, it is stale. Probing is
 * therefore bounded to the newest [MAX_PROBE] incoming text rows.
 */
object KeyProbeLogic {

    const val MAX_PROBE = 10

    /**
     * The probe set for [peerId] out of one conversation's rows
     * (any order; the newest by conversation order win). Empty
     * when the peer has sent no text rows — the caller must not
     * refresh on an empty probe.
     */
    fun probeSlice(messages: List<LocalMessage>, peerId: String): List<LocalMessage> =
        messages
            .filter { it.senderId == peerId && it.msgType == MessageRow.TYPE_TEXT }
            .takeLast(MAX_PROBE)
}
