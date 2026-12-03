package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §109: screen-share rows carry a fallback body (old builds render
 * the envelope as plain text and would otherwise show an empty
 * bubble — the 5453 report), and the translate entry only belongs
 * on plain-text messages (`Decoded.isPlainText` — the 5454 report:
 * a name card offered Translate).
 */
class ShareFallbackTest {

    @Test
    fun shareReqBodyIsALabelNotBlank() {
        val decoded = TextEnvelope.decode(TextEnvelope.encodeShareReq())
        assertTrue(decoded.isShareReq)
        assertEquals("[屏幕共享]", decoded.body)
    }

    @Test
    fun shareOutcomeBodiesAreLabelsNotBlank() {
        assertEquals(
            "[屏幕共享已拒绝]",
            TextEnvelope.decode(TextEnvelope.encodeShareRej("r1")).body
        )
        assertEquals(
            "[屏幕共享开始]",
            TextEnvelope.decode(TextEnvelope.encodeShareBegin("r1")).body
        )
        assertEquals(
            "[屏幕共享结束]",
            TextEnvelope.decode(TextEnvelope.encodeShareEnd("r1")).body
        )
    }

    @Test
    fun plainText_isPlainText() {
        assertTrue(TextEnvelope.decode(TextEnvelope.encode("你好")).isPlainText)
        // A quoted text message is still text (kind stays null).
        val quoted = TextEnvelope.encode(
            "回你一下",
            quote = TextEnvelope.QuoteData("m1", "小明", "原消息")
        )
        assertTrue(TextEnvelope.decode(quoted).isPlainText)
    }

    @Test
    fun specialKinds_areNotPlainText() {
        val card = ContactCard(
            userId = "user-9", name = "阿华",
            username = "ahua", avatarPath = null
        )
        val location = LocationData(lat = 31.2304, lng = 121.4737, address = "上海")
        assertFalse(TextEnvelope.decode(TextEnvelope.encodeCard(card)).isPlainText)
        assertFalse(TextEnvelope.decode(TextEnvelope.encodeLocation(location)).isPlainText)
        assertFalse(TextEnvelope.decode(TextEnvelope.encodePat("小明", "小红", "u2")).isPlainText)
        assertFalse(
            TextEnvelope.decode(
                TextEnvelope.encodePoll("吃什么", "p1", listOf("面", "饭"), false, 0L)
            ).isPlainText
        )
        assertFalse(
            TextEnvelope.decode(
                TextEnvelope.encodeChain("接龙", "c1", null)
            ).isPlainText
        )
        assertFalse(TextEnvelope.decode(TextEnvelope.encodeShareReq()).isPlainText)
        assertFalse(
            TextEnvelope.decode(TextEnvelope.encodeTransfer("t1", 100L, null)).isPlainText
        )
        assertFalse(
            TextEnvelope.decode(
                TextEnvelope.encodePacket("p1", 100L, 2, "normal", null, null)
            ).isPlainText
        )
        assertFalse(TextEnvelope.decode(TextEnvelope.encodeBurnSet("小明", 60)).isPlainText)
        assertFalse(TextEnvelope.decode(TextEnvelope.encodeMuteSet("小红")).isPlainText)
        assertFalse(TextEnvelope.decode(TextEnvelope.encodeTempInvite("room1")).isPlainText)
    }
}
