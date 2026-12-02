package com.tuxunchat.android.util

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §74.7: own-bubble colour presets. The readability promise is
 * executable: every preset, in both modes, must hold WCAG
 * contrast >= 4.5 between its background and its (white) content
 * colour — the same bar normal text must clear.
 */
class BubbleColorsTest {

    @Test
    fun everyPreset_clearsContrastBarInBothModes() {
        for (preset in OwnBubbleColors.PRESETS) {
            for (dark in listOf(false, true)) {
                val paint = OwnBubbleColors.paint(preset.id, dark)
                assertTrue(paint != null)
                val ratio = OwnBubbleColors.contrastRatio(
                    paint!!.background, paint.content
                )
                assertTrue(
                    "${preset.id} dark=$dark contrast $ratio must be >= 4.5",
                    ratio >= 4.5
                )
            }
        }
    }

    @Test
    fun ownersFirstTwoPicks_leadTheList() {
        // The owner named deep blue and green first; they lead.
        assertEquals("blue", OwnBubbleColors.PRESETS[0].id)
        assertEquals("green", OwnBubbleColors.PRESETS[1].id)
        assertTrue(OwnBubbleColors.PRESETS.size >= 6)
    }

    @Test
    fun themeAndUnknownIds_meanFollowTheTheme() {
        assertNull(OwnBubbleColors.paint(OwnBubbleColors.THEME_ID, dark = false))
        assertNull(OwnBubbleColors.paint(OwnBubbleColors.THEME_ID, dark = true))
        assertNull(OwnBubbleColors.paint("no-such-colour", dark = false))
        assertNull(OwnBubbleColors.paint(null, dark = false))
    }

    @Test
    fun contrastRatio_sanityAnchors() {
        // Black on white is the maximum, 21; a colour against
        // itself is 1.
        assertEquals(
            21.0,
            OwnBubbleColors.contrastRatio(Color.Black, Color.White),
            0.1
        )
        assertEquals(
            1.0,
            OwnBubbleColors.contrastRatio(Color(0xFF1565C0), Color(0xFF1565C0)),
            0.01
        )
    }
}
