package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Re-editing after a recall (§116.1): the capture gate (what
 * may be snapshotted at recall time), the show gate (when the
 * recall line may offer "Edit again"), and the store's pure
 * put/drop rules. The gates are pure — they never touch the
 * network or the store — so every rule is pinned here.
 */
class RecalledTextsLogicTest {

    private fun plainText(body: String = "你好") =
        TextEnvelope.Decoded(body = body)

    private fun canCapture(
        isText: Boolean = true,
        decoded: TextEnvelope.Decoded? = plainText(),
        burnSeconds: Int? = null,
        tempRoom: Boolean = false
    ) = RecalledTextsLogic.canCapture(isText, decoded, burnSeconds, tempRoom)

    private fun canShowReedit(
        isMine: Boolean = true,
        isText: Boolean = true,
        recalledAt: String? = "2026-12-03T00:00:00Z",
        burnSeconds: Int? = null,
        tempRoom: Boolean = false,
        storedText: String? = "你好"
    ) = RecalledTextsLogic.canShowReedit(
        isMine, isText, recalledAt, burnSeconds, tempRoom, storedText
    )

    // ---- capture gate ----

    @Test
    fun plainText_captures() {
        assertTrue(canCapture())
    }

    @Test
    fun nonText_doesNotCapture() {
        assertFalse(canCapture(isText = false))
    }

    @Test
    fun undecryptable_doesNotCapture() {
        assertFalse(canCapture(decoded = null))
    }

    @Test
    fun cardKind_doesNotCapture() {
        val packet = TextEnvelope.Decoded(
            body = "",
            kind = TextEnvelope.KIND_PACKET,
            packetId = "p-1"
        )
        assertFalse(canCapture(decoded = packet))
    }

    @Test
    fun spoiler_doesNotCapture() {
        val decoded = TextEnvelope.Decoded(
            body = "秘密",
            spoilerRanges = listOf(0..1)
        )
        assertFalse(canCapture(decoded = decoded))
    }

    @Test
    fun blankBody_doesNotCapture() {
        assertFalse(canCapture(decoded = plainText("   ")))
    }

    @Test
    fun burn_doesNotCapture() {
        assertFalse(canCapture(burnSeconds = 60))
    }

    @Test
    fun tempRoom_doesNotCapture() {
        assertFalse(canCapture(tempRoom = true))
    }

    // ---- show gate ----

    @Test
    fun mineRecalledWithSnapshot_shows() {
        assertTrue(canShowReedit())
    }

    @Test
    fun peerRecall_doesNotShow() {
        assertFalse(canShowReedit(isMine = false))
    }

    @Test
    fun noSnapshot_doesNotShow() {
        assertFalse(canShowReedit(storedText = null))
        assertFalse(canShowReedit(storedText = "   "))
    }

    @Test
    fun notRecalled_doesNotShow() {
        assertFalse(canShowReedit(recalledAt = null))
    }

    @Test
    fun burn_doesNotShow() {
        assertFalse(canShowReedit(burnSeconds = 60))
    }

    @Test
    fun tempRoom_doesNotShow() {
        assertFalse(canShowReedit(tempRoom = true))
    }

    @Test
    fun nonText_doesNotShow() {
        assertFalse(canShowReedit(isText = false))
    }

    // ---- put / drop ----

    @Test
    fun put_addsSnapshot() {
        val next = RecalledTextsLogic.put(emptyMap(), "m-1", "你好")
        assertEquals(mapOf("m-1" to "你好"), next)
    }

    @Test
    fun put_neverOverwrites() {
        val first = RecalledTextsLogic.put(emptyMap(), "m-1", "第一版")
        val second = RecalledTextsLogic.put(first, "m-1", "第二版")
        assertSame(first, second)
        assertEquals("第一版", second["m-1"])
    }

    @Test
    fun drop_removesSnapshot() {
        val map = RecalledTextsLogic.put(emptyMap(), "m-1", "你好")
        assertEquals(emptyMap<String, String>(), RecalledTextsLogic.drop(map, "m-1"))
    }

    @Test
    fun drop_missingIdIsNoop() {
        val map = RecalledTextsLogic.put(emptyMap(), "m-1", "你好")
        assertSame(map, RecalledTextsLogic.drop(map, "m-2"))
    }
}
