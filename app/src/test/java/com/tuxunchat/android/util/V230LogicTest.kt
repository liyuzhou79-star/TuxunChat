package com.tuxunchat.android.util

import com.tuxunchat.android.data.MediaQuotaLogic
import com.tuxunchat.android.data.MomentsRangeLogic
import com.tuxunchat.android.data.RecallNoteLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-logic coverage for the v2.3.0 feature set (§59): byte-level
 * EXIF stripping, animated-image detection, the media quota state
 * machine, the moments range cutoffs, the recall-note template
 * rules, spoiler-range trim shifting, and pinyin matching through
 * a fake provider (the platform ICU provider is device-only).
 */
class V230LogicTest {

    // ---- ExifStrip ----

    private fun jpegWithApp1(): ByteArray {
        // SOI, APP1 (len 6: "Exif"), APP0 (len 4), SOS + payload.
        val bytes = mutableListOf<Byte>()
        bytes += 0xFF.toByte(); bytes += 0xD8.toByte()
        bytes += 0xFF.toByte(); bytes += 0xE1.toByte()
        bytes += 0x00.toByte(); bytes += 0x06.toByte()
        bytes += "Exif".map { it.code.toByte() }
        bytes += 0xFF.toByte(); bytes += 0xE0.toByte()
        bytes += 0x00.toByte(); bytes += 0x04.toByte()
        bytes += 0xAA.toByte(); bytes += 0xBB.toByte()
        bytes += 0xFF.toByte(); bytes += 0xDA.toByte()
        bytes += 0x11.toByte(); bytes += 0x22.toByte()
        return bytes.toByteArray()
    }

    @Test
    fun exifStrip_jpegDropsApp1KeepsRest() {
        val stripped = ExifStrip.strip(jpegWithApp1())
        val asText = String(stripped, Charsets.ISO_8859_1)
        assertFalse(asText.contains("Exif"))
        // APP0 and SOS payload survive.
        assertTrue(stripped.contains(0xAA.toByte()))
        assertTrue(stripped.contains(0x11.toByte()))
        assertEquals(0xFF.toByte(), stripped[0])
        assertEquals(0xD8.toByte(), stripped[1])
    }

    @Test
    fun exifStrip_pngDropsTextChunks() {
        // PNG signature + tEXt chunk + IDAT chunk (fake CRCs are
        // fine — the stripper is structural, not validating).
        val out = java.io.ByteArrayOutputStream()
        out.write(
            byteArrayOf(
                0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(),
                'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A
            )
        )
        fun chunk(type: String, data: ByteArray) {
            out.write(
                byteArrayOf(
                    0, 0, 0, data.size.toByte()
                )
            )
            out.write(type.toByteArray(Charsets.US_ASCII))
            out.write(data)
            out.write(byteArrayOf(0, 0, 0, 0))
        }
        chunk("tEXt", "Comment\u0000hello".toByteArray(Charsets.ISO_8859_1))
        chunk("IDAT", byteArrayOf(1, 2, 3))
        chunk("IEND", ByteArray(0))
        val stripped = ExifStrip.strip(out.toByteArray())
        val asText = String(stripped, Charsets.ISO_8859_1)
        assertFalse(asText.contains("hello"))
        assertTrue(asText.contains("IDAT"))
        assertTrue(asText.contains("IEND"))
    }

    @Test
    fun exifStrip_unknownPassesThrough() {
        val raw = byteArrayOf(1, 2, 3, 4, 5)
        assertFalse(ExifStrip.supported(raw))
        assertTrue(ExifStrip.strip(raw).contentEquals(raw))
    }

    // ---- AnimDetect ----

    @Test
    fun animDetect_gifAndAnimatedWebp() {
        val gif = "GIF89a".toByteArray(Charsets.US_ASCII) +
            ByteArray(16)
        assertTrue(AnimDetect.isAnimated(gif))
        val webp = java.io.ByteArrayOutputStream()
        webp.write("RIFF".toByteArray(Charsets.US_ASCII))
        webp.write(byteArrayOf(0, 0, 0, 0))
        webp.write("WEBP".toByteArray(Charsets.US_ASCII))
        webp.write("ANIM".toByteArray(Charsets.US_ASCII))
        webp.write(ByteArray(8))
        assertTrue(AnimDetect.isAnimated(webp.toByteArray()))
    }

    @Test
    fun animDetect_staticIsFalse() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) +
            ByteArray(16)
        assertFalse(AnimDetect.isAnimated(jpeg))
        val png = byteArrayOf(0x89.toByte()) +
            "PNG".toByteArray(Charsets.US_ASCII) + ByteArray(16)
        assertFalse(AnimDetect.isAnimated(png))
        assertFalse(AnimDetect.isAnimated(ByteArray(4)))
    }

    // ---- MediaQuotaLogic ----

    @Test
    fun quota_stateMachine() {
        val warn = 100L
        val limit = 200L
        val now = 1_000_000_000L
        val day = 24L * 60 * 60 * 1000
        assertEquals(
            MediaQuotaLogic.State.NORMAL,
            MediaQuotaLogic.state(50, warn, limit, 0, false, now)
        )
        assertEquals(
            MediaQuotaLogic.State.WARN,
            MediaQuotaLogic.state(100, warn, limit, 0, false, now)
        )
        assertEquals(
            MediaQuotaLogic.State.WARN,
            MediaQuotaLogic.state(199, warn, limit, 0, false, now)
        )
        // Over the line, unstamped or inside grace.
        assertEquals(
            MediaQuotaLogic.State.OVER_GRACE,
            MediaQuotaLogic.state(200, warn, limit, 0, false, now)
        )
        assertEquals(
            MediaQuotaLogic.State.OVER_GRACE,
            MediaQuotaLogic.state(300, warn, limit, now - 29 * day, false, now)
        )
        // Grace expired, no clean yet.
        assertEquals(
            MediaQuotaLogic.State.AUTO_CLEAN_DUE,
            MediaQuotaLogic.state(300, warn, limit, now - 31 * day, false, now)
        )
        // Cleaned once and STILL over: blocked.
        assertEquals(
            MediaQuotaLogic.State.BLOCKED,
            MediaQuotaLogic.state(300, warn, limit, now - 31 * day, true, now)
        )
        assertFalse(
            MediaQuotaLogic.mediaSendAllowed(MediaQuotaLogic.State.BLOCKED)
        )
        assertTrue(
            MediaQuotaLogic.mediaSendAllowed(MediaQuotaLogic.State.OVER_GRACE)
        )
    }

    @Test
    fun quota_autoCleanVictimsOldestFirst() {
        val victims = MediaQuotaLogic.pickAutoCleanVictims(
            listOf("a" to 50L, "b" to 80L, "c" to 90L),
            usageBytes = 220,
            limitBytes = 200
        )
        assertEquals(listOf("a"), victims)
        val more = MediaQuotaLogic.pickAutoCleanVictims(
            listOf("a" to 50L, "b" to 80L, "c" to 90L),
            usageBytes = 280,
            limitBytes = 200
        )
        assertEquals(listOf("a", "b"), more)
    }

    // ---- MomentsRangeLogic ----

    @Test
    fun momentsRange_cutoffs() {
        val now = 100L * 24 * 60 * 60 * 1000
        val day = 24L * 60 * 60 * 1000
        assertTrue(MomentsRangeLogic.visible(now - 2 * day, "3d", now))
        assertFalse(MomentsRangeLogic.visible(now - 4 * day, "3d", now))
        assertTrue(MomentsRangeLogic.visible(now - 29 * day, "1m", now))
        assertFalse(MomentsRangeLogic.visible(now - 31 * day, "1m", now))
        assertTrue(MomentsRangeLogic.visible(now - 179 * day, "6m", now))
        assertFalse(MomentsRangeLogic.visible(now - 183 * day, "6m", now))
        assertTrue(MomentsRangeLogic.visible(1, "all", now))
        assertTrue(MomentsRangeLogic.visible(1, null, now))
        assertTrue(MomentsRangeLogic.visible(1, "bogus", now))
    }

    // ---- RecallNoteLogic ----

    @Test
    fun recallNote_composeSplitRender() {
        val stored = RecallNoteLogic.composeStored("嗖——", "，就当无事发生")
        val parts = RecallNoteLogic.splitStored(stored)
        assertEquals("嗖——", parts!!.first)
        assertEquals("，就当无事发生", parts.second)
        val rendered = RecallNoteLogic.render(parts.first, "撤回了一条消息", parts.second)
        assertEquals("嗖—— 撤回了一条消息 ，就当无事发生", rendered)
        // A legacy full-text note has no separator and splits to null.
        assertEquals(null, RecallNoteLogic.splitStored("普通的一句话"))
    }

    @Test
    fun recallNote_segmentValidation() {
        assertTrue(RecallNoteLogic.templateValid("", ""))
        assertTrue(RecallNoteLogic.templateValid("嗖——", ""))
        assertTrue(RecallNoteLogic.templateValid("", "✨"))
        assertTrue(RecallNoteLogic.templateValid("魔法时刻：", "✨"))
        // The abuse cases: lone punctuation / spaces cannot save.
        assertFalse(RecallNoteLogic.templateValid(".", ""))
        assertFalse(RecallNoteLogic.templateValid("", " "))
        assertFalse(RecallNoteLogic.templateValid("。", ""))
        assertFalse(RecallNoteLogic.templateValid("", "…"))
    }

    // ---- SpoilerRanges.shiftForTrimmedText ----

    @Test
    fun spoilerShift_trimsLeadingWhitespace() {
        // raw "  hello world  ", spoiler over "world" at 7..11.
        val shifted = SpoilerRanges.shiftForTrimmedText(
            "  hello world  ", listOf(7..11)
        )
        assertEquals(listOf(5..9), shifted)
        // A range entirely inside the trimmed-away lead drops out.
        assertTrue(
            SpoilerRanges.shiftForTrimmedText("  hi", listOf(0..1)).isEmpty()
        )
        // All-whitespace text: nothing survives.
        assertTrue(
            SpoilerRanges.shiftForTrimmedText("   ", listOf(0..2)).isEmpty()
        )
    }

    // ---- ReminderLogic (§59.10) ----

    @Test
    fun reminderLogic_timesAndDue() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val now = java.time.LocalDateTime.of(2026, 12, 2, 15, 30)
            .atZone(zone).toInstant().toEpochMilli()
        val tomorrow = com.tuxunchat.android.data.ReminderLogic.tomorrowMs(now, zone)
        assertEquals(now + 24L * 60 * 60 * 1000, tomorrow)
        assertEquals(
            60L * 60 * 1000,
            com.tuxunchat.android.data.ReminderLogic.ONE_HOUR_MS
        )
        fun reminder(id: String, fireAt: Long) =
            com.tuxunchat.android.data.MessageReminder(
                id = id, peerId = "peer", groupId = null,
                messageId = "msg-$id", senderName = "n",
                fireAtMs = fireAt, createdMs = 0
            )
        val list = listOf(reminder("a", 100), reminder("b", 200))
        assertEquals(
            listOf("a"),
            com.tuxunchat.android.data.ReminderLogic.due(list, 150).map { it.id }
        )
        // Request codes are stable per id and stay in their segment.
        val code = com.tuxunchat.android.data.ReminderLogic.requestCode("a")
        assertEquals(code, com.tuxunchat.android.data.ReminderLogic.requestCode("a"))
    }

    // ---- Pinyin with a fake provider ----

    @Test
    fun pinyin_matchesFullInitialsAndPlain() {
        Pinyin.providerOverride = Pinyin.Provider { name ->
            when (name) {
                "张小明" -> "zhangxiaoming" to "zxm"
                else -> null
            }
        }
        try {
            assertTrue(Pinyin.matches("zhang", "张小明"))
            assertTrue(Pinyin.matches("zxm", "张小明"))
            assertTrue(Pinyin.matches("xiao", "张小明"))
            assertTrue(Pinyin.matches("小明", "张小明"))
            assertFalse(Pinyin.matches("lisi", "张小明"))
            assertTrue(Pinyin.matches("", "张小明"))
            // No provider result for this name: only substring hits.
            assertFalse(Pinyin.matches("wang", "王五"))
            assertTrue(Pinyin.matches("王", "王五"))
        } finally {
            Pinyin.providerOverride = null
        }
    }
}
