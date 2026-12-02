package com.tuxunchat.android.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tuxunchat.android.util.UiPrefs

// Expressive purple family around the Material baseline #6750A4.
private val LightColors = lightColorScheme(
    primary = Color(0xFF6750A4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    secondary = Color(0xFF625B71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8DEF8),
    onSecondaryContainer = Color(0xFF1D192B),
    tertiary = Color(0xFF7D5260),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD8E4),
    onTertiaryContainer = Color(0xFF31111D),
    // §28.2: the page ground (background) is a tinted step below the
    // bars (surface), and cards (surfaceContainerLow) are pure white —
    // three visibly separate layers. Before this, background == surface
    // and the card tone sat a hair away, so grouped cards vanished.
    background = Color(0xFFF3EDF7),
    onBackground = Color(0xFF1D1B20),
    surface = Color(0xFFFEF7FF),
    onSurface = Color(0xFF1D1B20),
    surfaceVariant = Color(0xFFE7E0EC),
    onSurfaceVariant = Color(0xFF49454F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF3EDF7),
    surfaceContainerHigh = Color(0xFFECE6F0),
    surfaceContainerHighest = Color(0xFFE6E0E9),
    outline = Color(0xFF79747E),
    outlineVariant = Color(0xFFCAC4D0),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFCCC2DC),
    onSecondary = Color(0xFF332D41),
    secondaryContainer = Color(0xFF4A4458),
    onSecondaryContainer = Color(0xFFE8DEF8),
    tertiary = Color(0xFFEFB8C8),
    onTertiary = Color(0xFF633B48),
    tertiaryContainer = Color(0xFF7D5260),
    onTertiaryContainer = Color(0xFFFFD8E4),
    // §28.2: page ground drops one step deeper than the bars
    // (surface 141218) so cards (surfaceContainerLow 1D1B20) read
    // as a layer above it in dark mode too.
    background = Color(0xFF0F0D13),
    onBackground = Color(0xFFE6E0E9),
    surface = Color(0xFF141218),
    onSurface = Color(0xFFE6E0E9),
    surfaceVariant = Color(0xFF49454F),
    onSurfaceVariant = Color(0xFFCAC4D0),
    surfaceContainerLowest = Color(0xFF0F0D13),
    surfaceContainerLow = Color(0xFF1D1B20),
    surfaceContainer = Color(0xFF211F26),
    surfaceContainerHigh = Color(0xFF2B2930),
    surfaceContainerHighest = Color(0xFF36343B),
    outline = Color(0xFF938F99),
    outlineVariant = Color(0xFF49454F),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC)
)

private val baseTypography = Typography()
private val AppTypography = Typography(
    headlineLarge = baseTypography.headlineLarge.copy(fontWeight = FontWeight.Bold),
    headlineMedium = baseTypography.headlineMedium.copy(fontWeight = FontWeight.Bold),
    headlineSmall = baseTypography.headlineSmall.copy(fontWeight = FontWeight.Bold),
    titleLarge = baseTypography.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = baseTypography.titleMedium.copy(fontWeight = FontWeight.Bold),
    titleSmall = baseTypography.titleSmall.copy(fontWeight = FontWeight.Bold),
    bodyLarge = baseTypography.bodyLarge,
    bodyMedium = baseTypography.bodyMedium,
    labelLarge = baseTypography.labelLarge.copy(fontWeight = FontWeight.Bold)
)

// Big expressive corners: cards 24-28dp, fields/buttons fully rounded by component defaults.
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/** Palette for placeholder avatars (container colours, theme aware at call site). */
object AvatarPalette {
    val lightContainers = listOf(
        Color(0xFFEADDFF), Color(0xFFFFD8E4), Color(0xFFE8DEF8),
        Color(0xFFD3E8D2), Color(0xFFFFE0B2), Color(0xFFC2E7FF)
    )
    val darkContainers = listOf(
        Color(0xFF4F378B), Color(0xFF7D5260), Color(0xFF4A4458),
        Color(0xFF2E4A2E), Color(0xFF6B4E16), Color(0xFF004B70)
    )
    val lightContent = listOf(
        Color(0xFF21005D), Color(0xFF31111D), Color(0xFF1D192B),
        Color(0xFF0B2B0C), Color(0xFF4A2800), Color(0xFF00344F)
    )
    val darkContent = listOf(
        Color(0xFFEADDFF), Color(0xFFFFD8E4), Color(0xFFE8DEF8),
        Color(0xFFB9DFBA), Color(0xFFFFD9A0), Color(0xFF9ED3F5)
    )
}

@Composable
fun TuxunChatTheme(
    dynamicColorEnabled: Boolean = false,
    darkMode: String = UiPrefs.DARK_SYSTEM,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val dark = when (darkMode) {
        UiPrefs.DARK_LIGHT -> false
        UiPrefs.DARK_DARK -> true
        else -> isSystemInDarkTheme()
    }
    val colors = when {
        dynamicColorEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    // §74: the resolved darkness, for the rare surface that must
    // pick between a light-mode and a dark-mode variant of a
    // user-chosen colour (own-bubble paint) — isSystemInDarkTheme
    // alone would lie whenever the user forces the opposite.
    androidx.compose.runtime.CompositionLocalProvider(LocalDarkTheme provides dark) {
        MaterialTheme(
            colorScheme = colors,
            typography = AppTypography,
            shapes = AppShapes,
            content = content
        )
    }
}

/** Whether the theme currently in force is dark (§74). */
val LocalDarkTheme = androidx.compose.runtime.compositionLocalOf { false }

/** Big display style used on the auth screen title. */
val AuthTitleStyle = TextStyle(
    fontSize = 34.sp,
    lineHeight = 40.sp,
    fontWeight = FontWeight.ExtraBold
)
