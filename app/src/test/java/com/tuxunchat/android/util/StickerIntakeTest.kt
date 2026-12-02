package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §54 F1: the sticker intake decision — which picked pictures keep
 * their original bytes (transparency / animation survive) and which
 * fall back to the photo JPEG pipeline.
 */
class StickerIntakeTest {

    private fun bytes(vararg values: Int): ByteArray =
        ByteArray(values.size) { values[it].toByte() }

    @Test
    fun sniffRecognisesTheFourFormats() {
        assertEquals(
            StickerIntake.Format.JPEG,
            StickerIntake.sniffFormat(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10))
        )
        assertEquals(
            StickerIntake.Format.PNG,
            StickerIntake.sniffFormat(
                bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
            )
        )
        assertEquals(
            StickerIntake.Format.GIF,
            StickerIntake.sniffFormat("GIF89a".toByteArray(Charsets.US_ASCII))
        )
        val webp = "RIFF".toByteArray(Charsets.US_ASCII) +
            bytes(0x24, 0x00, 0x00, 0x00) +
            "WEBP".toByteArray(Charsets.US_ASCII)
        assertEquals(StickerIntake.Format.WEBP, StickerIntake.sniffFormat(webp))
    }

    @Test
    fun sniffRejectsNearMisses() {
        // RIFF container but WAVE audio, not WebP.
        val wave = "RIFF".toByteArray(Charsets.US_ASCII) +
            bytes(0x24, 0x00, 0x00, 0x00) +
            "WAVE".toByteArray(Charsets.US_ASCII)
        assertEquals(StickerIntake.Format.UNKNOWN, StickerIntake.sniffFormat(wave))
        // Truncated PNG signature.
        assertEquals(
            StickerIntake.Format.UNKNOWN,
            StickerIntake.sniffFormat(bytes(0x89, 0x50, 0x4E))
        )
        assertEquals(
            StickerIntake.Format.UNKNOWN,
            StickerIntake.sniffFormat(ByteArray(0))
        )
        assertEquals(
            StickerIntake.Format.UNKNOWN,
            StickerIntake.sniffFormat(bytes(0x25, 0x50, 0x44, 0x46)) // "%PDF"
        )
    }

    @Test
    fun preserveDecisionTable() {
        val cap = StickerIntake.MAX_PRESERVED_BYTES
        val edge = StickerIntake.MAX_PRESERVED_EDGE
        // The happy paths: transparent PNG, animated GIF/WebP, within caps, no GPS.
        assertTrue(StickerIntake.shouldPreserve(StickerIntake.Format.PNG, 40_000, 480, false))
        assertTrue(StickerIntake.shouldPreserve(StickerIntake.Format.GIF, cap, edge, false))
        assertTrue(StickerIntake.shouldPreserve(StickerIntake.Format.WEBP, 1, 1, false))
        // GPS on board: never preserved (the JPEG pipeline strips it instead).
        assertFalse(StickerIntake.shouldPreserve(StickerIntake.Format.PNG, 40_000, 480, true))
        // Over either cap: fall back.
        assertFalse(StickerIntake.shouldPreserve(StickerIntake.Format.GIF, cap + 1, 480, false))
        assertFalse(StickerIntake.shouldPreserve(StickerIntake.Format.PNG, 40_000, edge + 1, false))
        // Undecodable bounds (edge 0 / negative) never preserve.
        assertFalse(StickerIntake.shouldPreserve(StickerIntake.Format.PNG, 40_000, 0, false))
        // Photos and unknown formats always take the photo pipeline.
        assertFalse(StickerIntake.shouldPreserve(StickerIntake.Format.JPEG, 40_000, 480, false))
        assertFalse(StickerIntake.shouldPreserve(StickerIntake.Format.UNKNOWN, 40_000, 480, false))
    }
}
