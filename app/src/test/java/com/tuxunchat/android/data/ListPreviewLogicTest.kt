package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Tail-scan tests for the conversation-list preview (design card
 * §146 F2). The scan walks the conversation's rows newest-first
 * and returns the last row a human can actually see, folding in
 * the newest edit to it. Rows arrive in store order (ascending
 * by createdMs, then id); the scan reverses them internally.
 *
 * The fakes implement [ListPreviewLogic.RowView] directly so the
 * tests never touch crypto; the real PeerRow/GroupRow adapters
 * get their own tests below, against real row objects and real
 * Decoded values.
 */
class ListPreviewLogicTest {

    /** A row the test controls end to end. */
    private class FakeRow(
        override val id: String,
        override val createdMs: Long,
        override val isRealPlaintext: Boolean = false,
        private val decoded: TextEnvelope.Decoded? = null,
        /** dataTarget answer: null = real text row, "" = other data row, an id = edit row for that id. */
        private val target: String? = null
    ) : ListPreviewLogic.RowView {
        var decryptCalls = 0
        override fun decrypt(): TextEnvelope.Decoded? {
            decryptCalls++
            return decoded
        }

        override fun dataTarget(decoded: TextEnvelope.Decoded): String? = target
    }

    private fun text(id: String, atMs: Long, body: String) =
        FakeRow(id, atMs, decoded = TextEnvelope.Decoded(body))

    private fun edit(id: String, atMs: Long, targetId: String, newBody: String) =
        FakeRow(
            id, atMs,
            decoded = TextEnvelope.Decoded(
                newBody,
                kind = TextEnvelope.KIND_MSG_EDIT,
                editTargetId = targetId
            ),
            target = targetId
        )

    /** A group data row with no display body (ballot / close / join / leave). */
    private fun groupData(id: String, atMs: Long) =
        FakeRow(id, atMs, decoded = TextEnvelope.Decoded(""), target = "")

    @Test
    fun editOfLastMessageFoldsNewText() {
        val rows = listOf(
            text("m1", 1000L, "old text"),
            edit("e1", 2000L, "m1", "new text")
        )
        val resolved = ListPreviewLogic.resolve(rows)
        assertEquals("m1", resolved?.sourceId)
        assertEquals("new text", resolved?.decoded?.body)
    }

    @Test
    fun editOfOldMessageDoesNotHijackPreview() {
        val rows = listOf(
            text("m0", 1000L, "week old"),
            edit("e0", 4000L, "m0", "week old, fixed"),
            text("m1", 2000L, "see you tomorrow")
        )
        val resolved = ListPreviewLogic.resolve(rows)
        assertEquals("m1", resolved?.sourceId)
        assertEquals("see you tomorrow", resolved?.decoded?.body)
    }

    @Test
    fun groupBallotRowIsSkipped() {
        val rows = listOf(
            text("m1", 1000L, "shall we meet at six"),
            groupData("v1", 2000L)
        )
        val resolved = ListPreviewLogic.resolve(rows)
        assertEquals("m1", resolved?.sourceId)
        assertEquals("shall we meet at six", resolved?.decoded?.body)
    }

    @Test
    fun groupChainJoinRowIsSkipped() {
        val rows = listOf(
            text("m1", 1000L, "dinner poll"),
            groupData("j1", 3000L)
        )
        val resolved = ListPreviewLogic.resolve(rows)
        assertEquals("m1", resolved?.sourceId)
        assertEquals("dinner poll", resolved?.decoded?.body)
    }

    @Test
    fun editThenRecallResolvesToRecalledRow() {
        val recalled = FakeRow(
            "m1", 1000L, isRealPlaintext = true,
            decoded = TextEnvelope.Decoded("whatever it said")
        )
        val rows = listOf(
            recalled,
            edit("e1", 2000L, "m1", "edited before recall")
        )
        val resolved = ListPreviewLogic.resolve(rows)
        // The source is the recalled row; decoded stays null so the
        // row's recalled flag (not the edited body) wins the preview.
        assertEquals("m1", resolved?.sourceId)
        assertNull(resolved?.decoded)
    }

    @Test
    fun undecryptableSourceResolvesWithNullDecoded() {
        val rows = listOf(FakeRow("m1", 1000L, decoded = null))
        val resolved = ListPreviewLogic.resolve(rows)
        assertEquals("m1", resolved?.sourceId)
        assertNull(resolved?.decoded)
    }

    @Test
    fun emptyRowsResolveToNull() {
        assertNull(ListPreviewLogic.resolve(emptyList()))
    }

    @Test
    fun twoEditsToSameTargetTakeNewest() {
        val rows = listOf(
            text("m1", 1000L, "v1"),
            edit("e1", 2000L, "m1", "v2"),
            edit("e2", 3000L, "m1", "v3")
        )
        val resolved = ListPreviewLogic.resolve(rows)
        assertEquals("m1", resolved?.sourceId)
        assertEquals("v3", resolved?.decoded?.body)
    }

    @Test
    fun mediaSourceIsNotDecrypted() {
        val media = FakeRow("img1", 1000L, isRealPlaintext = true)
        val rows = listOf(media, groupData("v1", 2000L))
        val resolved = ListPreviewLogic.resolve(rows)
        assertEquals("img1", resolved?.sourceId)
        assertEquals(0, media.decryptCalls)
        assertNull(resolved?.decoded)
    }

    @Test
    fun commonCaseDecryptsOnlyNewestRow() {
        val older = text("m0", 1000L, "older")
        val newest = text("m1", 2000L, "newest")
        val resolved = ListPreviewLogic.resolve(listOf(older, newest))
        assertEquals("m1", resolved?.sourceId)
        assertEquals("newest", resolved?.decoded?.body)
        assertEquals(0, older.decryptCalls)
        assertEquals(1, newest.decryptCalls)
    }

    // ---- Real adapters: PeerRow / GroupRow ----

    private fun peerMessage(
        id: String,
        atMs: Long,
        msgType: String = MessageRow.TYPE_TEXT,
        ciphertext: String = "c",
        recalledAt: String? = null
    ) = LocalMessage(
        id = id,
        senderId = "peer",
        recipientId = "me",
        msgType = msgType,
        ciphertext = ciphertext,
        createdAt = "",
        createdMs = atMs,
        recalledAt = recalledAt
    )

    private fun groupMessage(
        id: String,
        atMs: Long,
        recalledAt: String? = null
    ) = LocalGroupMessage(
        id = id,
        groupId = "g1",
        senderId = "peer",
        ciphertext = "c",
        createdAt = "",
        createdMs = atMs,
        recalledAt = recalledAt
    )

    @Test
    fun peerRowMediaIsRealPlaintext() {
        val row = ListPreviewLogic.PeerRow(
            peerMessage("img1", 1000L, msgType = MessageRow.TYPE_IMAGE, ciphertext = "img1:")
        ) { null }
        assertEquals(true, row.isRealPlaintext)
    }

    @Test
    fun peerRowRecalledIsRealPlaintext() {
        val row = ListPreviewLogic.PeerRow(
            peerMessage("m1", 1000L, recalledAt = "2026-12-04T00:00:00Z")
        ) { null }
        assertEquals(true, row.isRealPlaintext)
    }

    @Test
    fun peerRowFriendNoticeIsRealPlaintext() {
        val row = ListPreviewLogic.PeerRow(
            peerMessage(ChatLogic.FRIEND_NOTICE_ID_PREFIX + "peer", 1000L, ciphertext = "")
        ) { null }
        assertEquals(true, row.isRealPlaintext)
    }

    @Test
    fun peerRowEditDecodedGivesTarget() {
        val row = ListPreviewLogic.PeerRow(peerMessage("e1", 2000L)) { null }
        val decoded = TextEnvelope.Decoded(
            "new text",
            kind = TextEnvelope.KIND_MSG_EDIT,
            editTargetId = "m1"
        )
        assertEquals("m1", row.dataTarget(decoded))
    }

    @Test
    fun peerRowPlainTextDecodedIsReal() {
        val row = ListPreviewLogic.PeerRow(peerMessage("m1", 1000L)) { null }
        assertNull(row.dataTarget(TextEnvelope.Decoded("hello")))
    }

    @Test
    fun groupRowBallotDecodedIsOtherData() {
        val row = ListPreviewLogic.GroupRow(groupMessage("v1", 2000L)) { null }
        val decoded = TextEnvelope.Decoded(
            "",
            kind = TextEnvelope.KIND_POLL_VOTE,
            pollId = "p1"
        )
        assertEquals("", row.dataTarget(decoded))
    }

    @Test
    fun groupRowEditDecodedGivesTarget() {
        val row = ListPreviewLogic.GroupRow(groupMessage("e1", 2000L)) { null }
        val decoded = TextEnvelope.Decoded(
            "new text",
            kind = TextEnvelope.KIND_MSG_EDIT,
            editTargetId = "m1"
        )
        assertEquals("m1", row.dataTarget(decoded))
    }

    @Test
    fun groupRowPlainTextDecodedIsReal() {
        val row = ListPreviewLogic.GroupRow(groupMessage("m1", 1000L)) { null }
        assertNull(row.dataTarget(TextEnvelope.Decoded("hello")))
    }

    @Test
    fun groupRowRecalledIsRealPlaintext() {
        val row = ListPreviewLogic.GroupRow(
            groupMessage("m1", 1000L, recalledAt = "2026-12-04T00:00:00Z")
        ) { null }
        assertEquals(true, row.isRealPlaintext)
    }
}
