package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Message-pin rules (§110.1). */
class PinnedMessagesLogicTest {

    private fun entry(id: String, preview: String = "hi") =
        PinnedEntry(
            messageId = id,
            preview = preview,
            senderName = "A",
            senderId = "u-a",
            pinnedAtMs = 1000L
        )

    @Test
    fun convKey_sameNamespaceAsDrafts() {
        // The conversation key is DraftLogic's peer:/group: shape
        // (§110.1) — pins share the drafts namespace habit.
        assertEquals("peer:u-1", DraftLogic.peerKey("u-1"))
        assertEquals("group:g-1", DraftLogic.groupKey("g-1"))
    }

    @Test
    fun entryOf_takesQuoteSnapshot() {
        val quote = QuoteData(messageId = "m-1", senderName = "B", summary = "hello")
        val got = PinnedMessagesLogic.entryOf("m-1", "u-b", quote, nowMs = 5000L)
        assertEquals("m-1", got.messageId)
        assertEquals("hello", got.preview)
        assertEquals("B", got.senderName)
        assertEquals("u-b", got.senderId)
        assertEquals(5000L, got.pinnedAtMs)
    }

    @Test
    fun pin_newGoesFirst() {
        val first = PinnedMessagesLogic.pin(emptyList(), entry("m-1"))
        assertEquals(listOf("m-1"), first.map { it.messageId })
        val second = PinnedMessagesLogic.pin(first, entry("m-2"))
        assertEquals(listOf("m-2", "m-1"), second.map { it.messageId })
    }

    @Test
    fun pin_duplicateIsNoopSameInstance() {
        val pins = listOf(entry("m-1"), entry("m-2"))
        assertSame(pins, PinnedMessagesLogic.pin(pins, entry("m-1", "changed")))
    }

    @Test
    fun unpin_removesOnlyThatId() {
        val pins = listOf(entry("m-1"), entry("m-2"), entry("m-3"))
        val got = PinnedMessagesLogic.unpin(pins, "m-2")
        assertEquals(listOf("m-1", "m-3"), got.map { it.messageId })
    }

    @Test
    fun unpin_absentChangesNothing() {
        val pins = listOf(entry("m-1"))
        assertEquals(listOf("m-1"), PinnedMessagesLogic.unpin(pins, "m-9").map { it.messageId })
    }

    @Test
    fun pruneRecalled_dropsOnlyRecalled() {
        val pins = listOf(entry("m-1"), entry("m-2"), entry("m-3"))
        val got = PinnedMessagesLogic.pruneRecalled(pins, setOf("m-2"))
        assertEquals(listOf("m-1", "m-3"), got.map { it.messageId })
    }

    @Test
    fun pruneRecalled_keepsPinsAbsentFromTimeline() {
        // An old pinned message may legitimately not be in the
        // loaded timeline (local merge caps at 300 rows) — absence
        // alone must never drop it; only a recall does.
        val pins = listOf(entry("m-old"), entry("m-1"))
        val got = PinnedMessagesLogic.pruneRecalled(pins, emptySet())
        assertEquals(listOf("m-old", "m-1"), got.map { it.messageId })
    }

    @Test
    fun isPinnable_plainMessageAllowed() {
        assertTrue(
            PinnedMessagesLogic.isPinnable(
                pending = false, failed = false, tempRoom = false,
                burnSeconds = null, recalledAt = null
            )
        )
    }

    @Test
    fun isPinnable_pendingOrFailedBlocked() {
        assertFalse(
            PinnedMessagesLogic.isPinnable(
                pending = true, failed = false, tempRoom = false,
                burnSeconds = null, recalledAt = null
            )
        )
        assertFalse(
            PinnedMessagesLogic.isPinnable(
                pending = false, failed = true, tempRoom = false,
                burnSeconds = null, recalledAt = null
            )
        )
    }

    @Test
    fun isPinnable_tempRoomBlocked() {
        assertFalse(
            PinnedMessagesLogic.isPinnable(
                pending = false, failed = false, tempRoom = true,
                burnSeconds = null, recalledAt = null
            )
        )
    }

    @Test
    fun isPinnable_burnMessageBlocked() {
        assertFalse(
            PinnedMessagesLogic.isPinnable(
                pending = false, failed = false, tempRoom = false,
                burnSeconds = 10, recalledAt = null
            )
        )
    }

    @Test
    fun isPinnable_recalledBlocked() {
        assertFalse(
            PinnedMessagesLogic.isPinnable(
                pending = false, failed = false, tempRoom = false,
                burnSeconds = null, recalledAt = "2026-12-03T00:00:00Z"
            )
        )
    }
}
