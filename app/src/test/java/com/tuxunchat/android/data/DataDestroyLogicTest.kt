package com.tuxunchat.android.data

import com.tuxunchat.android.util.CacheTrimLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §31.4 pure logic: scope selection, the seven-day deadline, the
 * re-export reset, the CSV / file naming the zip is built with —
 * plus the §31.3.4 cache-trim planner.
 */
class DataDestroyLogicTest {

    private fun message(
        id: String,
        sender: String = "peer-a",
        recipient: String = "me",
        createdMs: Long = 1_000L,
        tempId: String? = null
    ) = LocalMessage(
        id = id,
        senderId = sender,
        recipientId = recipient,
        ciphertext = "cipher",
        createdAt = "2026-12-01T00:00:00Z",
        createdMs = createdMs,
        tempId = tempId
    )

    @Test
    fun tempRoomRowsNeverEnterTheExport() {
        // §63 F2: the readable zip must never carry room content,
        // in either scope — same peer, both directions.
        val rows = listOf(
            message("1", createdMs = 1_000L),
            message("2", createdMs = 2_000L, tempId = "room-1"),
            message("3", sender = "me", recipient = "peer-a", createdMs = 3_000L),
            message("4", sender = "me", recipient = "peer-a", createdMs = 4_000L, tempId = "room-1")
        )
        assertEquals(
            listOf("1", "3"),
            DataDestroyLogic.selectMessages(rows, "me", DestroyScope.All).map { it.id }
        )
        assertEquals(
            listOf("1", "3"),
            DataDestroyLogic.selectMessages(rows, "me", DestroyScope.Peer("peer-a")).map { it.id }
        )
    }

    private fun record(
        scopeKey: String = "all",
        peerId: String? = null,
        exportedAtMs: Long = 1_000_000L,
        state: String = DestroyRecord.STATE_PENDING
    ) = DestroyRecord(
        scopeKey = scopeKey,
        peerId = peerId,
        scopeLabel = "label",
        exportedAtMs = exportedAtMs,
        deadlineMs = DataDestroyLogic.deadlineFor(exportedAtMs),
        messageIds = listOf("1"),
        state = state
    )

    @Test
    fun scopeAll_takesEveryLoadedMessageOldestFirst() {
        val rows = listOf(
            message("2", createdMs = 2_000L),
            message("1", createdMs = 1_000L),
            message("3", sender = "peer-b", createdMs = 3_000L)
        )
        val picked = DataDestroyLogic.selectMessages(rows, "me", DestroyScope.All)
        assertEquals(listOf("1", "2", "3"), picked.map { it.id })
    }

    @Test
    fun scopePeer_takesOnlyThatConversationBothDirections() {
        val rows = listOf(
            message("1", sender = "peer-a", recipient = "me"),
            message("2", sender = "me", recipient = "peer-a"),
            message("3", sender = "peer-b", recipient = "me"),
            message("4", sender = "me", recipient = "peer-b")
        )
        val picked = DataDestroyLogic.selectMessages(
            rows, "me", DestroyScope.Peer("peer-a")
        )
        assertEquals(listOf("1", "2"), picked.map { it.id })
    }

    @Test
    fun scopePeer_selfChatTakesOnlySelfConversation() {
        val rows = listOf(
            message("1", sender = "me", recipient = "me"),
            message("2", sender = "peer-a", recipient = "me")
        )
        val picked = DataDestroyLogic.selectMessages(
            rows, "me", DestroyScope.Peer("me")
        )
        assertEquals(listOf("1"), picked.map { it.id })
    }

    @Test
    fun scopeKey_shapes() {
        assertEquals("all", DataDestroyLogic.scopeKey(DestroyScope.All))
        assertEquals(
            "peer:peer-a",
            DataDestroyLogic.scopeKey(DestroyScope.Peer("peer-a"))
        )
    }

    @Test
    fun deadline_isExactlySevenDaysAfterExport() {
        val exportedAt = 1_700_000_000_000L
        assertEquals(
            exportedAt + 7L * 24 * 60 * 60 * 1000,
            DataDestroyLogic.deadlineFor(exportedAt)
        )
        assertEquals(7L * 24 * 60 * 60 * 1000, DataDestroyLogic.SEVEN_DAYS_MS)
    }

    @Test
    fun due_startsAtDeadlineNotBefore() {
        val record = record()
        assertFalse(DataDestroyLogic.isDue(record, record.deadlineMs - 1))
        assertTrue(DataDestroyLogic.isDue(record, record.deadlineMs))
        assertTrue(DataDestroyLogic.isDue(record, record.deadlineMs + 5_000L))
    }

    @Test
    fun remainingDays_roundsUpSoLastDayShowsOne() {
        val record = record(exportedAtMs = 0L)
        assertEquals(7, DataDestroyLogic.remainingDays(record, 0L))
        // One minute before the deadline still shows 1, never 0.
        assertEquals(
            1, DataDestroyLogic.remainingDays(record, record.deadlineMs - 60_000L)
        )
        assertEquals(0, DataDestroyLogic.remainingDays(record, record.deadlineMs))
        assertEquals(0, DataDestroyLogic.remainingDays(record, record.deadlineMs + 1))
    }

    @Test
    fun reExport_sameScopeReplacesAndResets_otherScopeKept() {
        val first = record(scopeKey = "peer:peer-a", peerId = "peer-a")
        val other = record(scopeKey = "peer:peer-b", peerId = "peer-b")
        val again = record(
            scopeKey = "peer:peer-a", peerId = "peer-a", exportedAtMs = 5_000L
        ).copy(messageIds = listOf("3", "4"))
        val merged = DataDestroyLogic.upsert(listOf(first, other), again)
        assertEquals(2, merged.size)
        val replaced = merged.first { it.scopeKey == "peer:peer-a" }
        assertEquals(5_000L, replaced.exportedAtMs)
        assertEquals(listOf("3", "4"), replaced.messageIds)
        assertTrue(merged.contains(other))
    }

    @Test
    fun executedRecord_isNeverDueAgain() {
        val record = record(state = DestroyRecord.STATE_EXECUTED)
        assertFalse(record.isPending)
        assertFalse(DataDestroyLogic.isDue(record, record.deadlineMs + 1_000_000L))
    }

    @Test
    fun csvEscapesQuotesCommasAndNewlines() {
        assertEquals("plain", DataDestroyLogic.csvEscape("plain"))
        assertEquals("\"a,b\"", DataDestroyLogic.csvEscape("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", DataDestroyLogic.csvEscape("say \"hi\""))
        assertEquals("\"line1\nline2\"", DataDestroyLogic.csvEscape("line1\nline2"))
        assertEquals(
            "2026-12-01 10:00:00,好友,收到,文字,你好,,0",
            DataDestroyLogic.csvRow(
                listOf("2026-12-01 10:00:00", "好友", "收到", "文字", "你好", "", "0")
            )
        )
    }

    @Test
    fun mediaFileName_keepsTimeOrderAndExt() {
        val name = DataDestroyLogic.mediaFileName(
            createdMs = 1_700_000_000_000L, seq = 3, extension = "jpg"
        )
        assertTrue(name.matches(Regex("\\d{8}-\\d{6}-3\\.jpg")))
        assertEquals(
            "peer-a_b",
            DataDestroyLogic.peerSegment(" peer-a/b ", "peer-a")
        )
        assertEquals(
            "peerxyz1",
            DataDestroyLogic.peerSegment("///", "peerxyz123")
        )
    }

    @Test
    fun cacheTrim_oldestFirstUntilUnderLimit() {
        val entries = listOf(
            CacheTrimLogic.Entry("new", 400L, 300L),
            CacheTrimLogic.Entry("old", 400L, 100L),
            CacheTrimLogic.Entry("mid", 400L, 200L)
        )
        // 1200 bytes total, 500 limit -> drop old then mid, keep newest.
        assertEquals(
            listOf("old", "mid"),
            CacheTrimLogic.planDeletions(entries, limitBytes = 500L)
        )
        // Already inside the limit: nothing goes.
        assertEquals(
            emptyList<String>(),
            CacheTrimLogic.planDeletions(entries, limitBytes = 2_000L)
        )
    }

    @Test
    fun cacheTrim_zeroLimitMeansNoAutomaticTrim() {
        val entries = listOf(CacheTrimLogic.Entry("a", 10_000_000L, 1L))
        assertEquals(
            emptyList<String>(),
            CacheTrimLogic.planDeletions(entries, limitBytes = 0L)
        )
    }
}
