package com.tuxunchat.android.data

/**
 * Screen-share request cards (§79): the card's state is a pure
 * function of the conversation's rows — the request row plus any
 * outcome rows (reject / begin / end) that reference it by id —
 * so both timelines derive the same state from the same rows,
 * whatever order they arrived in.
 */
object ShareLogic {

    /** A request with no outcome after this long reads as expired. */
    const val REQUEST_TIMEOUT_MS: Long = 5 * 60_000L

    enum class State { PENDING, REJECTED, EXPIRED, SHARING, ENDED }

    /** The slice of a message row the derivation needs. */
    data class Row(
        val messageId: String,
        val senderId: String,
        val createdMs: Long,
        val decoded: TextEnvelope.Decoded
    )

    /**
     * The state of the request card [request] given every row of
     * its conversation. An end row outranks a begin row (a share
     * that began and ended reads ENDED, not SHARING); expiry only
     * applies while nothing has happened yet.
     */
    fun stateOf(request: Row, rows: List<Row>, nowMs: Long): State {
        val outcomes = rows.filter { it.decoded.shareRef == request.messageId }
        return when {
            outcomes.any { it.decoded.isShareEnd } -> State.ENDED
            outcomes.any { it.decoded.isShareBegin } -> State.SHARING
            outcomes.any { it.decoded.isShareRej } -> State.REJECTED
            nowMs - request.createdMs > REQUEST_TIMEOUT_MS -> State.EXPIRED
            else -> State.PENDING
        }
    }
}
