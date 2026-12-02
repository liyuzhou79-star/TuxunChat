package com.tuxunchat.android.data

/**
 * Pure tally/aggregation for group polls and sign-up chains
 * (§76.3/§76.4). Polls and chains ride the group envelope as a
 * header row plus data rows (ballots, closes, joins); every client
 * computes the same result locally from the rows it holds, so the
 * whole group sees one consistent card with zero backend schema.
 *
 * Time is each row's server timestamp ([FunRow.createdMs]); ties
 * break on the row id so every client orders identically.
 */
object GroupFunLogic {

    /** One decoded group row, reduced to what the tally needs. */
    data class FunRow(
        val messageId: String,
        val senderId: String,
        val createdMs: Long,
        val decoded: TextEnvelope.Decoded
    )

    data class PollTally(
        /** Voters with a valid ballot, per option. */
        val counts: List<Int>,
        /** Total members holding a valid ballot. */
        val totalVoters: Int,
        /** My current valid selections (empty = not voted / ballot invalid). */
        val mySelections: List<Int>,
        /** Closed by deadline or by the initiator's close row. */
        val closed: Boolean,
        /** When the poll closed/closes (deadline or close-row time); 0 = open-ended and open. */
        val closedMs: Long
    )

    /**
     * Tallies [poll] (the decoded header) against every row in
     * [rows]. Rules (design card §76.3):
     * - Only the initiator's pollclose row closes early; anyone
     *   else's close row is ignored (the envelope is forgeable
     *   in-group, so authority comes from the sender match).
     * - The effective close is the earlier of the deadline and the
     *   initiator's close row. A ballot counts only when it arrived
     *   no later than the close (a ballot at the exact close ms
     *   still counts — arrival order at equal timestamps is not
     *   knowable, so the benefit goes to the voter).
     * - Each member's LAST ballot is their ballot; if it is
     *   malformed (empty, out-of-range or duplicated indexes, or
     *   more than one selection on a single-choice poll) it counts
     *   for nothing — a newer bad ballot replaces a good one,
     *   because the sender's latest intent is what they sent last.
     */
    fun tallyPoll(
        poll: TextEnvelope.Decoded,
        initiatorId: String,
        rows: List<FunRow>,
        myId: String,
        nowMs: Long
    ): PollTally {
        val optionCount = poll.pollOptions.size
        val pollId = poll.pollId
        val closeByRow = rows
            .filter {
                it.decoded.isPollClose && it.decoded.pollId == pollId &&
                    it.senderId == initiatorId
            }
            .minOfOrNull { it.createdMs }
        val deadline = poll.pollExpiresMs.takeIf { it > 0L }
        val closedMs = listOfNotNull(deadline, closeByRow).minOrNull() ?: 0L
        val closed = closedMs > 0L && (closeByRow != null || nowMs >= (deadline ?: Long.MAX_VALUE))

        val ballots = rows
            .filter { it.decoded.isPollVote && it.decoded.pollId == pollId }
            .filter { closedMs == 0L || it.createdMs <= closedMs }
            .groupBy { it.senderId }
            .mapValues { (_, mine) ->
                mine.maxWithOrNull(compareBy<FunRow> { it.createdMs }.thenBy { it.messageId })
            }

        val counts = MutableList(optionCount) { 0 }
        var total = 0
        var mySelections: List<Int> = emptyList()
        for ((sender, row) in ballots) {
            val ballot = row ?: continue
            val selections = ballot.decoded.voteSelections
            if (!isValidBallot(selections, optionCount, poll.pollMulti)) continue
            total++
            for (index in selections) counts[index]++
            if (sender == myId) mySelections = selections
        }
        return PollTally(
            counts = counts,
            totalVoters = total,
            mySelections = mySelections,
            closed = closed,
            closedMs = closedMs
        )
    }

    /** A ballot's shape, judged on its own (§76.3). */
    fun isValidBallot(selections: List<Int>, optionCount: Int, multi: Boolean): Boolean {
        if (selections.isEmpty()) return false
        if (selections.size != selections.distinct().size) return false
        if (selections.any { it < 0 || it >= optionCount }) return false
        if (!multi && selections.size != 1) return false
        return true
    }

    data class ChainLine(
        val senderId: String,
        /** The member's current line text (their latest join). */
        val text: String,
        /** When the member first joined (their slot in the order). */
        val firstMs: Long,
        /** The join row carrying the current text. */
        val messageId: String
    )

    /**
     * Aggregates a chain's lines (§76.4): one line per member —
     * the text of their LAST join — ordered by when each member
     * FIRST joined, so editing your line never moves your slot.
     */
    fun chainLines(chainId: String, rows: List<FunRow>): List<ChainLine> {
        val joins = rows.filter { it.decoded.isChainJoin && it.decoded.chainId == chainId }
        return joins.groupBy { it.senderId }
            .map { (sender, mine) ->
                val first = mine.minWithOrNull(
                    compareBy<FunRow> { it.createdMs }.thenBy { it.messageId }
                )!!
                val last = mine.maxWithOrNull(
                    compareBy<FunRow> { it.createdMs }.thenBy { it.messageId }
                )!!
                ChainLine(
                    senderId = sender,
                    text = last.decoded.body,
                    firstMs = first.createdMs,
                    messageId = last.messageId
                ) to first
            }
            // §77 F3: the slot order's tie-break is the FIRST
            // join's row id — a value that never changes. (It used
            // to be the last join's id, so on a firstMs tie an edit
            // could move the editor's slot.)
            .sortedWith(
                compareBy<Pair<ChainLine, FunRow>> { it.first.createdMs }
                    .thenBy { it.first.messageId }
            )
            .map { it.first }
    }
}
