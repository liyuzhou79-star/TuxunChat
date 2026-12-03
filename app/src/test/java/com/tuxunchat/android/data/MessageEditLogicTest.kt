package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Message editing (§113.1): the 5-minute menu gate and the
 * receiver-side fold. The fold is pure — it never touches the
 * network or the store — so every rule is pinned here: who may
 * edit, what may be edited, which edit wins, and what is dropped.
 */
class MessageEditLogicTest {

    private val now = 1_700_000_000_000L
    private val me = "me-id"
    private val peer = "peer-id"

    private fun plainText() = TextEnvelope.Decoded(body = "你好")

    private fun target(
        id: String = "t-1",
        senderId: String = me,
        createdMs: Long = now - 60_000,
        isText: Boolean = true,
        burnSeconds: Int? = null,
        // The real Target carries the recall stamp as an ISO
        // string (same as the message rows), not millis.
        recalledAt: String? = null
    ) = MessageEditLogic.Target(
        messageId = id,
        senderId = senderId,
        createdMs = createdMs,
        isText = isText,
        burnSeconds = burnSeconds,
        recalledAt = recalledAt
    )

    private fun edit(
        id: String = "e-1",
        senderId: String = me,
        createdMs: Long = now,
        failed: Boolean = false,
        targetId: String = "t-1",
        newBody: String = "改好了"
    ) = MessageEditLogic.EditRow(
        messageId = id,
        senderId = senderId,
        createdMs = createdMs,
        failed = failed,
        targetId = targetId,
        newBody = newBody
    )

    private fun canEdit(
        isMine: Boolean = true,
        isText: Boolean = true,
        decoded: TextEnvelope.Decoded? = plainText(),
        createdMs: Long = now - 60_000,
        recalledAt: String? = null,
        burnSeconds: Int? = null,
        tempRoom: Boolean = false,
        pending: Boolean = false,
        failed: Boolean = false,
        nowMs: Long = now
    ) = MessageEditLogic.canEdit(
        isMine = isMine,
        isText = isText,
        decoded = decoded,
        createdMs = createdMs,
        recalledAt = recalledAt,
        burnSeconds = burnSeconds,
        tempRoom = tempRoom,
        pending = pending,
        failed = failed,
        nowMs = nowMs
    )

    // ---- the menu gate ----

    @Test
    fun ownPlainText_insideWindow_canEdit() {
        assertTrue(canEdit())
    }

    @Test
    fun othersMessage_cannotEdit() {
        assertFalse(canEdit(isMine = false))
    }

    @Test
    fun pastFiveMinutes_cannotEdit() {
        assertFalse(canEdit(createdMs = now - 300_001))
    }

    @Test
    fun justInsideFiveMinutes_canEdit() {
        assertTrue(canEdit(createdMs = now - 299_999))
    }

    @Test
    fun imageVoiceVideoCard_cannotEdit() {
        assertFalse(canEdit(isText = false))
    }

    @Test
    fun spoiler_cannotEdit() {
        val decoded = TextEnvelope.Decoded(
            body = "秘密",
            spoilerRanges = listOf(0..1)
        )
        assertFalse(canEdit(decoded = decoded))
    }

    @Test
    fun packetOrTransfer_cannotEdit() {
        val packet = TextEnvelope.Decoded(
            body = "",
            kind = TextEnvelope.KIND_PACKET,
            packetId = "p-1"
        )
        assertFalse(canEdit(decoded = packet))
        val transfer = TextEnvelope.Decoded(
            body = "",
            kind = TextEnvelope.KIND_TRANSFER,
            transferId = "t-1"
        )
        assertFalse(canEdit(decoded = transfer))
    }

    @Test
    fun recalled_cannotEdit() {
        assertFalse(canEdit(recalledAt = "2026-12-03T08:00:00Z"))
    }

    @Test
    fun burn_cannotEdit() {
        assertFalse(canEdit(burnSeconds = 60))
    }

    @Test
    fun tempRoom_cannotEdit() {
        assertFalse(canEdit(tempRoom = true))
    }

    @Test
    fun pendingOrFailed_cannotEdit() {
        assertFalse(canEdit(pending = true))
        assertFalse(canEdit(failed = true))
    }

    @Test
    fun undecryptable_cannotEdit() {
        assertFalse(canEdit(decoded = null))
    }

    // ---- the fold ----

    @Test
    fun singleEdit_foldsOntoTarget() {
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target()),
            listOf(edit())
        )
        assertEquals("改好了", folded["t-1"]?.body)
        assertEquals(now, folded["t-1"]?.editedAtMs)
    }

    @Test
    fun latestEdit_wins() {
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target()),
            listOf(
                edit(id = "e-1", createdMs = now - 1_000, newBody = "第一版"),
                edit(id = "e-2", createdMs = now, newBody = "第二版")
            )
        )
        assertEquals("第二版", folded["t-1"]?.body)
    }

    @Test
    fun sameTimestamp_higherRowIdWins() {
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target()),
            listOf(
                edit(id = "e-1", createdMs = now, newBody = "第一版"),
                edit(id = "e-2", createdMs = now, newBody = "第二版")
            )
        )
        assertEquals("第二版", folded["t-1"]?.body)
    }

    @Test
    fun repeatedEdit_keepsEditingWithinWindow() {
        // The window is anchored to the TARGET's time, not the
        // last edit's — a second edit 4 minutes after the target
        // still folds; one at 6 minutes does not.
        val within = MessageEditLogic.editsFor(
            mapOf("t-1" to target(createdMs = now - 240_000)),
            listOf(edit(createdMs = now, newBody = "再改一次"))
        )
        assertEquals("再改一次", within["t-1"]?.body)
        val expired = MessageEditLogic.editsFor(
            mapOf("t-1" to target(createdMs = now - 360_000)),
            listOf(edit(createdMs = now, newBody = "太晚了"))
        )
        assertNull(expired["t-1"])
    }

    @Test
    fun nonSenderEdit_isDropped() {
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target()),
            listOf(edit(senderId = peer))
        )
        assertNull(folded["t-1"])
    }

    @Test
    fun editOutsideWindow_isDropped() {
        // Target 400s old, edit stamped now — 400s past the
        // target, well outside the 5-minute window. (An edit
        // exactly 300s after its target is still inside: the
        // window is inclusive, same as canEdit's <=.)
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target(createdMs = now - 400_000)),
            listOf(edit(createdMs = now))
        )
        assertNull(folded["t-1"])
    }

    @Test
    fun editBeforeTargetBeyondSkew_isDropped() {
        // An edit stamped 61s before its target is impossible
        // clock behaviour, not a real edit.
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target(createdMs = now)),
            listOf(edit(createdMs = now - 61_000))
        )
        assertNull(folded["t-1"])
    }

    @Test
    fun editWithinSkew_isKept() {
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target(createdMs = now)),
            listOf(edit(createdMs = now - 30_000))
        )
        assertEquals("改好了", folded["t-1"]?.body)
    }

    @Test
    fun blankNewText_isDropped() {
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target()),
            listOf(edit(newBody = "   "))
        )
        assertNull(folded["t-1"])
    }

    @Test
    fun failedEditRow_isDropped() {
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target()),
            listOf(edit(failed = true))
        )
        assertNull(folded["t-1"])
    }

    @Test
    fun editForMissingTarget_isDropped() {
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target()),
            listOf(edit(targetId = "no-such-message"))
        )
        assertTrue(folded.isEmpty())
    }

    @Test
    fun editForNonTextTarget_isDropped() {
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target(isText = false)),
            listOf(edit())
        )
        assertNull(folded["t-1"])
    }

    @Test
    fun editForBurnTarget_isDropped() {
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target(burnSeconds = 60)),
            listOf(edit())
        )
        assertNull(folded["t-1"])
    }

    @Test
    fun editForRecalledTarget_isDropped() {
        val folded = MessageEditLogic.editsFor(
            mapOf("t-1" to target(recalledAt = "2026-12-03T08:00:00Z")),
            listOf(edit())
        )
        assertNull(folded["t-1"])
    }
}
