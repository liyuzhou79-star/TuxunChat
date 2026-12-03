package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Poll tally and chain aggregation rules (§76.3/§76.4): the card
 * every member sees is computed locally from the same rows, so
 * these rules ARE the feature's consistency guarantee.
 */
class GroupFunLogicTest {

    private fun poll(
        options: List<String> = listOf("A", "B", "C"),
        multi: Boolean = false,
        expiresMs: Long = 0L,
        pollId: String = "p1"
    ) = TextEnvelope.Decoded(
        body = "吃啥？",
        kind = TextEnvelope.KIND_POLL,
        pollId = pollId,
        pollOptions = options,
        pollMulti = multi,
        pollExpiresMs = expiresMs
    )

    private fun vote(pollId: String = "p1", vararg selections: Int) =
        TextEnvelope.Decoded(
            body = "",
            kind = TextEnvelope.KIND_POLL_VOTE,
            pollId = pollId,
            voteSelections = selections.toList()
        )

    private fun close(pollId: String = "p1") = TextEnvelope.Decoded(
        body = "",
        kind = TextEnvelope.KIND_POLL_CLOSE,
        pollId = pollId
    )

    private fun row(
        id: String,
        sender: String,
        ms: Long,
        decoded: TextEnvelope.Decoded
    ) = GroupFunLogic.FunRow(id, sender, ms, decoded)

    @Test
    fun singleChoice_countsAndChangeOfMind() {
        val header = poll()
        val rows = listOf(
            row("m1", "alice", 100, vote(selections = intArrayOf(0))),
            row("m2", "bob", 110, vote(selections = intArrayOf(0))),
            row("m3", "carol", 120, vote(selections = intArrayOf(1))),
            // Alice changes her mind: her LAST ballot is the ballot.
            row("m4", "alice", 130, vote(selections = intArrayOf(2)))
        )
        val tally = GroupFunLogic.tallyPoll(header, "owner", rows, "alice", 1_000)
        assertEquals(listOf(1, 1, 1), tally.counts)
        assertEquals(3, tally.totalVoters)
        assertEquals(listOf(2), tally.mySelections)
        assertFalse(tally.closed)
    }

    @Test
    fun multiChoice_countsEverySelection() {
        val header = poll(multi = true)
        val rows = listOf(
            row("m1", "alice", 100, vote(selections = intArrayOf(0, 2))),
            row("m2", "bob", 110, vote(selections = intArrayOf(2)))
        )
        val tally = GroupFunLogic.tallyPoll(header, "owner", rows, "me", 1_000)
        assertEquals(listOf(1, 0, 2), tally.counts)
        assertEquals(2, tally.totalVoters)
    }

    @Test
    fun invalidBallots_countForNothing_andNewerBadReplacesGood() {
        val header = poll()
        val rows = listOf(
            // Out of range.
            row("m1", "alice", 100, vote(selections = intArrayOf(7))),
            // Two picks on a single-choice poll.
            row("m2", "bob", 110, vote(selections = intArrayOf(0, 1))),
            // Carol voted well, then sent a malformed ballot: the
            // latest intent wins, so she counts for nothing.
            row("m3", "carol", 120, vote(selections = intArrayOf(1))),
            row("m4", "carol", 130, vote(selections = intArrayOf(1, 1)))
        )
        val tally = GroupFunLogic.tallyPoll(header, "owner", rows, "me", 1_000)
        assertEquals(listOf(0, 0, 0), tally.counts)
        assertEquals(0, tally.totalVoters)
    }

    @Test
    fun deadline_excludesLateBallots_andCloses() {
        val header = poll(expiresMs = 500)
        val rows = listOf(
            row("m1", "alice", 400, vote(selections = intArrayOf(0))),
            row("m2", "bob", 600, vote(selections = intArrayOf(1)))
        )
        val open = GroupFunLogic.tallyPoll(header, "owner", rows, "me", 450)
        assertFalse(open.closed)
        val after = GroupFunLogic.tallyPoll(header, "owner", rows, "me", 900)
        assertTrue(after.closed)
        assertEquals(500L, after.closedMs)
        assertEquals(listOf(1, 0, 0), after.counts)
        assertEquals(1, after.totalVoters)
    }

    @Test
    fun earlyClose_onlyTheInitiator_andBallotAtCloseMsCounts() {
        val header = poll()
        val rows = listOf(
            row("m1", "alice", 100, vote(selections = intArrayOf(0))),
            // A non-initiator's close row is ignored entirely.
            row("m2", "mallory", 200, close()),
            row("m3", "bob", 300, vote(selections = intArrayOf(1))),
            // The initiator closes at 400.
            row("m4", "owner", 400, close()),
            // A ballot at exactly the close still counts…
            row("m5", "carol", 400, vote(selections = intArrayOf(1))),
            // …one after it does not.
            row("m6", "dave", 401, vote(selections = intArrayOf(0)))
        )
        val tally = GroupFunLogic.tallyPoll(header, "owner", rows, "me", 1_000)
        assertTrue(tally.closed)
        assertEquals(400L, tally.closedMs)
        assertEquals(listOf(1, 2, 0), tally.counts)
        assertEquals(3, tally.totalVoters)
    }

    @Test
    fun otherPollsRows_areIgnored() {
        val header = poll()
        val rows = listOf(
            row("m1", "alice", 100, vote(pollId = "p2", selections = intArrayOf(0))),
            row("m2", "alice", 110, vote(selections = intArrayOf(1)))
        )
        val tally = GroupFunLogic.tallyPoll(header, "owner", rows, "me", 1_000)
        assertEquals(listOf(0, 1, 0), tally.counts)
    }

    // ---- chains ----

    private fun join(chainId: String = "c1", text: String) =
        TextEnvelope.Decoded(
            body = text,
            kind = TextEnvelope.KIND_CHAIN_JOIN,
            chainId = chainId
        )

    @Test
    fun chain_orderByFirstJoin_editKeepsSlot() {
        val rows = listOf(
            row("m1", "bob", 200, join(text = "鲍勃 - 2号")),
            row("m2", "alice", 100, join(text = "爱丽丝 - 1号")),
            // Bob edits his line: text updates, slot stays second.
            row("m3", "bob", 300, join(text = "鲍勃 - 改成3号")),
            row("m4", "carol", 250, join(text = "卡罗尔 - 4号"))
        )
        val lines = GroupFunLogic.chainLines("c1", rows)
        assertEquals(listOf("alice", "bob", "carol"), lines.map { it.senderId })
        assertEquals("鲍勃 - 改成3号", lines[1].text)
        assertEquals(200L, lines[1].firstMs)
    }

    @Test
    fun chain_firstMsTie_editNeverMovesSlot() {
        // §77 F3: alice and bob first join in the same millisecond.
        // The slot order breaks the tie on the FIRST row's id
        // ("a1" < "b1"), a value an edit can never change. The old
        // tie-break used the LAST row's id: alice's edit below
        // (last id "z9") would have dropped her behind bob ("b1").
        val rows = listOf(
            row("b1", "bob", 100, join(text = "鲍勃")),
            row("a1", "alice", 100, join(text = "爱丽丝")),
            // Alice edits: her last row id becomes "z9".
            row("z9", "alice", 500, join(text = "爱丽丝改行"))
        )
        val lines = GroupFunLogic.chainLines("c1", rows)
        assertEquals(listOf("alice", "bob"), lines.map { it.senderId })
        assertEquals("爱丽丝改行", lines[0].text)
        // And the same rows in any arrival order agree.
        val shuffled = GroupFunLogic.chainLines("c1", rows.reversed())
        assertEquals(lines.map { it.senderId }, shuffled.map { it.senderId })
    }

    @Test
    fun chain_ignoresOtherChains() {
        val rows = listOf(
            row("m1", "alice", 100, join(chainId = "c2", text = "别家的")),
            row("m2", "alice", 110, join(text = "自家的"))
        )
        val lines = GroupFunLogic.chainLines("c1", rows)
        assertEquals(1, lines.size)
        assertEquals("自家的", lines[0].text)
    }

    // ---- chains: leave / close (§111.1) ----

    private fun leave(chainId: String = "c1") =
        TextEnvelope.Decoded(
            body = "",
            kind = TextEnvelope.KIND_CHAIN_LEAVE,
            chainId = chainId
        )

    private fun closeChain(chainId: String = "c1") =
        TextEnvelope.Decoded(
            body = "",
            kind = TextEnvelope.KIND_CHAIN_CLOSE,
            chainId = chainId
        )

    @Test
    fun chain_leave_removesMyLine() {
        val rows = listOf(
            row("m1", "alice", 100, join(text = "爱丽丝")),
            row("m2", "bob", 200, join(text = "鲍勃")),
            row("m3", "alice", 300, leave())
        )
        val lines = GroupFunLogic.chainLines("c1", rows)
        assertEquals(listOf("bob"), lines.map { it.senderId })
    }

    @Test
    fun chain_leaveThenRejoin_takesNewSlot() {
        // Alice leaves and rejoins: her slot restarts at the
        // rejoin, so she lands behind Bob (not in her old slot).
        val rows = listOf(
            row("m1", "alice", 100, join(text = "爱丽丝")),
            row("m2", "bob", 200, join(text = "鲍勃")),
            row("m3", "alice", 300, leave()),
            row("m4", "alice", 400, join(text = "爱丽丝又来了"))
        )
        val lines = GroupFunLogic.chainLines("c1", rows)
        assertEquals(listOf("bob", "alice"), lines.map { it.senderId })
        assertEquals(400L, lines[1].firstMs)
    }

    @Test
    fun chain_closeByNonInitiator_isIgnored() {
        val rows = listOf(
            row("m1", "alice", 100, join(text = "爱丽丝")),
            // Bob is not the initiator: his close row counts for nothing.
            row("m2", "bob", 200, closeChain()),
            row("m3", "carol", 300, join(text = "卡罗尔"))
        )
        val state = GroupFunLogic.chainState("c1", "alice", rows)
        assertFalse(state.closed)
        assertEquals(listOf("alice", "carol"), state.lines.map { it.senderId })
    }

    @Test
    fun chain_closeAfterwards_joinsDoNotCount() {
        val rows = listOf(
            row("m1", "alice", 100, join(text = "爱丽丝")),
            row("m2", "alice", 200, closeChain()),
            row("m3", "bob", 300, join(text = "鲍勃来晚了"))
        )
        val state = GroupFunLogic.chainState("c1", "alice", rows)
        assertTrue(state.closed)
        assertEquals(200L, state.closedMs)
        assertEquals(listOf("alice"), state.lines.map { it.senderId })
    }

    @Test
    fun chain_joinAtCloseMs_counts() {
        // A join landing in the exact close millisecond counts —
        // same benefit-of-the-doubt as poll ballots (§76.3).
        val rows = listOf(
            row("m1", "alice", 100, join(text = "爱丽丝")),
            row("m2", "bob", 200, join(text = "鲍勃")),
            row("m3", "alice", 200, closeChain())
        )
        val state = GroupFunLogic.chainState("c1", "alice", rows)
        assertTrue(state.closed)
        assertEquals(listOf("alice", "bob"), state.lines.map { it.senderId })
    }

    @Test
    fun chain_emptyLineJoin_countsAsJoin() {
        // An empty line means "just my name" (§111.1): it still
        // puts the member on the roster.
        val rows = listOf(
            row("m1", "alice", 100, join(text = ""))
        )
        val lines = GroupFunLogic.chainLines("c1", rows)
        assertEquals(1, lines.size)
        assertEquals("alice", lines[0].senderId)
        assertEquals("", lines[0].text)
    }

    @Test
    fun chain_leaveLeavesOthersAlone() {
        val rows = listOf(
            row("m1", "alice", 100, join(text = "爱丽丝")),
            row("m2", "bob", 200, join(text = "鲍勃")),
            row("m3", "carol", 250, join(text = "卡罗尔")),
            row("m4", "bob", 300, leave())
        )
        val lines = GroupFunLogic.chainLines("c1", rows)
        assertEquals(listOf("alice", "carol"), lines.map { it.senderId })
    }

    @Test
    fun chainState_openChain_reportsOpen() {
        val rows = listOf(
            row("m1", "alice", 100, join(text = "爱丽丝"))
        )
        val state = GroupFunLogic.chainState("c1", "alice", rows)
        assertFalse(state.closed)
        assertEquals(0L, state.closedMs)
        assertEquals(1, state.lines.size)
    }
}
