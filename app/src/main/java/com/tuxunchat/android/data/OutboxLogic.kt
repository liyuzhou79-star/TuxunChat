package com.tuxunchat.android.data

/**
 * Pure rules for the reconnect supervisor and the send-outbox
 * flush (design card §23.2): the backoff ladder and which failed
 * rows may be re-sent, in which order.
 *
 * The queue is deliberately NOT a separate file: a waiting row is
 * a `failed` row already persisted in the per-account stores
 * (chat_store_<uid>.json / group_store_<uid>.json), ciphertext
 * sealed at first-send time. That keeps the queue per-account by
 * construction, durable across restarts, and deleted with the
 * message itself. This object only decides; the repositories act.
 */
object OutboxLogic {

    /** Rows one flush round may re-send per store. */
    const val MAX_PER_ROUND = 50

    /** Pause between two re-sends inside one round. */
    const val BETWEEN_SENDS_MS = 300L

    /** A row waiting in the outbox, reduced to what the rules need. */
    data class Entry(val id: String, val senderId: String, val createdMs: Long)

    private val BACKOFF_STEPS_MS =
        longArrayOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L)

    /**
     * Exponential backoff for realtime reconnects: 1s doubling to
     * a 30s cap, where [attempt] counts consecutive failures from
     * 0; past the ladder the delay stays at the cap.
     */
    fun backoffMs(attempt: Int): Long =
        BACKOFF_STEPS_MS[attempt.coerceIn(0, BACKOFF_STEPS_MS.lastIndex)]

    /**
     * The rows to re-send this round: only rows I sent myself —
     * audit D1 showed foreign rows can leak into a store, and a
     * leaked row must never be sent on this account's behalf —
     * oldest first so a conversation keeps its order, capped at
     * [MAX_PER_ROUND].
     */
    fun pickRetryable(entries: List<Entry>, myId: String): List<Entry> =
        entries.filter { it.senderId == myId }
            .sortedWith(compareBy<Entry> { it.createdMs }.thenBy { it.id })
            .take(MAX_PER_ROUND)

    /**
     * Whether a flush round may move past a row that just failed
     * (§62 F7). Only a permanent server rejection qualifies: the
     * row can never land as-is (its temp room was cleaned up, its
     * recipient's account is gone, a policy refuses it), so
     * stopping the round on it — the rule for every other failure
     * kind — would starve every later waiting row forever. The
     * row itself stays failed and is attempted once per round
     * like any other, so a rejection that later heals (room
     * restored, friend re-added) still self-recovers.
     */
    fun maySkipFailedRow(kind: SendFailureKind?): Boolean =
        kind == SendFailureKind.SERVER_REJECTED ||
            kind == SendFailureKind.ATTACHMENT_UNAVAILABLE
}
