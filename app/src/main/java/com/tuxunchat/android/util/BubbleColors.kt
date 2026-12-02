package com.tuxunchat.android.util

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.tuxunchat.android.ui.theme.LocalDarkTheme

/**
 * Own-bubble colour choices (§74.7).
 *
 * The owner asked for his own bubbles to be colourable — deep
 * blue and green first — while the peer's side keeps the theme's
 * light tone. Each preset is a saturated deep colour with white
 * content in BOTH modes; the dark-mode variant is lifted a step
 * so it keeps its presence on a dark ground. Readability is not
 * eyeballed: [contrastRatio] is the WCAG formula and a unit test
 * pins every preset in both modes at >= 4.5 against its content
 * colour.
 *
 * "theme" is the default and means exactly the pre-§74 look
 * (primaryContainer / onPrimaryContainer from the colour scheme).
 */
object OwnBubbleColors {

    const val THEME_ID = "theme"

    /** One resolved paint: bubble background + the colour content sits in. */
    data class Paint(val background: Color, val content: Color)

    /** A preset: an id plus its light-mode and dark-mode backgrounds. */
    data class Preset(
        val id: String,
        val lightBackground: Color,
        val darkBackground: Color,
        val content: Color = Color.White
    )

    val PRESETS: List<Preset> = listOf(
        // Deep blue — the owner's first pick.
        Preset("blue", Color(0xFF1565C0), Color(0xFF1E6FD9)),
        // Green — the owner's second pick (WeChat-adjacent, deeper).
        // The dark variant stays at the same depth: the lifted
        // #388E3C measured only ~4.1 against white.
        Preset("green", Color(0xFF2E7D32), Color(0xFF2E7D32)),
        // Teal (dark variant #00796B: #00897B measured ~4.3).
        Preset("teal", Color(0xFF00695C), Color(0xFF00796B)),
        // Violet.
        Preset("violet", Color(0xFF6A1B9A), Color(0xFF7B1FA2)),
        // Magenta-rose.
        Preset("rose", Color(0xFFAD1457), Color(0xFFC2185B)),
        // Deep orange (burnt, not bright — white stays readable;
        // the lifted #D84315 measured ~4.4, so both modes share
        // the deeper tone).
        Preset("orange", Color(0xFFBF360C), Color(0xFFBF360C)),
        // Slate.
        Preset("slate", Color(0xFF37474F), Color(0xFF546E7A))
    )

    fun preset(id: String?): Preset? = PRESETS.firstOrNull { it.id == id }

    /** The paint for [id] in the given mode, or null for "follow the theme". */
    fun paint(id: String?, dark: Boolean): Paint? {
        val found = preset(id) ?: return null
        return Paint(
            background = if (dark) found.darkBackground else found.lightBackground,
            content = found.content
        )
    }

    /** WCAG relative luminance of an opaque colour. */
    fun luminance(color: Color): Double {
        fun channel(value: Float): Double {
            val c = value.toDouble()
            return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(color.red) +
            0.7152 * channel(color.green) +
            0.0722 * channel(color.blue)
    }

    /** WCAG contrast ratio between two opaque colours, in [1, 21]. */
    fun contrastRatio(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        val lighter = maxOf(la, lb)
        val darker = minOf(la, lb)
        return (lighter + 0.05) / (darker + 0.05)
    }
}

/** The own-bubble paint for the stored choice under the theme in force (§74.7). */
@Composable
fun rememberOwnBubblePaint(presetId: String?): OwnBubbleColors.Paint? =
    OwnBubbleColors.paint(presetId, LocalDarkTheme.current)
