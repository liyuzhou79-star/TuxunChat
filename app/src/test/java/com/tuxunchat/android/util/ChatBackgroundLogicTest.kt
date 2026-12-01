package com.tuxunchat.android.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBackgroundLogicTest {

    @Test
    fun wideImage_cropsSides() {
        // 16:9 landscape into 9:16 portrait: full height, centred width.
        val rect = ChatBackgroundLogic.centerCropRect(1600, 900)
        assertEquals(900, rect.height)
        assertEquals(506, rect.width) // 900 * 9 / 16 = 506.25 -> 506
        assertEquals(547, rect.x) // (1600 - 506) / 2
        assertEquals(0, rect.y)
    }

    @Test
    fun tallImage_cropsTopAndBottom() {
        val rect = ChatBackgroundLogic.centerCropRect(900, 2000)
        assertEquals(900, rect.width)
        assertEquals(1600, rect.height) // 900 * 16 / 9 = 1600
        assertEquals(0, rect.x)
        assertEquals(200, rect.y)
    }

    @Test
    fun squareImage_cropsToPortrait() {
        val rect = ChatBackgroundLogic.centerCropRect(1000, 1000)
        assertEquals(562, rect.width) // 1000 * 9 / 16 = 562.5 -> 562
        assertEquals(1000, rect.height)
        assertEquals(219, rect.x)
    }

    @Test
    fun exactAspect_unchanged() {
        val rect = ChatBackgroundLogic.centerCropRect(900, 1600)
        assertEquals(ChatBackgroundLogic.CropRect(0, 0, 900, 1600), rect)
    }

    @Test
    fun degenerateInput_emptyRect() {
        assertEquals(
            ChatBackgroundLogic.CropRect(0, 0, 0, 0),
            ChatBackgroundLogic.centerCropRect(0, 100)
        )
        assertEquals(
            ChatBackgroundLogic.CropRect(0, 0, 0, 0),
            ChatBackgroundLogic.centerCropRect(-5, -5)
        )
    }

    @Test
    fun scrimAlpha_isReadableButVisible() {
        assertTrue(ChatBackgroundLogic.SCRIM_ALPHA in 0.75f..0.9f)
    }
}
