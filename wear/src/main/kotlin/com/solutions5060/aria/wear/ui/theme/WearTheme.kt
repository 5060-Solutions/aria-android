package com.solutions5060.aria.wear.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme

// The phone's dark-scheme tokens (app/.../ui/theme/Color.kt, DarkColors), copied value
// for value. Wear Material 3 has fewer roles than phone Material 3, so:
//   primaryDim/secondaryDim/tertiaryDim <- the phone's matching *Container colors (the phone has
//                            no "dim" roles; the container is its darker shade).
//   surfaceContainerLow/surfaceContainer/surfaceContainerHigh <- the same phone roles.
//   onSurface, onSurfaceVariant, outline, outlineVariant, background, onBackground and the
//   error roles: same names, same values.
// Roles the phone has but Wear M3 lacks (inverse*, surfaceTint, surfaceBright/Dim, scrim,
// surfaceContainerLowest/Highest, surfaceVariant) are not representable and are dropped.
private val WearColors = ColorScheme(
    primary = Color(0xFF7DDCB0),
    primaryDim = Color(0xFF005138),
    onPrimary = Color(0xFF003826),
    primaryContainer = Color(0xFF005138),
    onPrimaryContainer = Color(0xFFA8F0CF),
    secondary = Color(0xFFB3CCB8),
    secondaryDim = Color(0xFF3B4F40),
    onSecondary = Color(0xFF1F3527),
    secondaryContainer = Color(0xFF3B4F40),
    onSecondaryContainer = Color(0xFFCFE8D4),
    tertiary = Color(0xFFA5B4FC),
    tertiaryDim = Color(0xFF3A3A9E),
    onTertiary = Color(0xFF1E1B6B),
    tertiaryContainer = Color(0xFF3A3A9E),
    onTertiaryContainer = Color(0xFFE0E0FF),
    surfaceContainerLow = Color(0xFF171D19),
    surfaceContainer = Color(0xFF1B211D),
    surfaceContainerHigh = Color(0xFF252B27),
    onSurface = Color(0xFFE8EDE8),
    onSurfaceVariant = Color(0xFFC8D2C9),
    outline = Color(0xFF8A938C),
    outlineVariant = Color(0xFF404943),
    background = Color(0xFF000000),
    onBackground = Color(0xFFE8EDE8),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

/** Watch-only tokens that Wear Material 3 has no role for. */
object AriaWearColors {
    /** Call red: End and Decline only. White on it is about 3.9:1, so it carries icons, never text. */
    val CallRed = Color(0xFFE5484D)
    val OnCallRed = Color.White

    /** A missed call's title on a list row: a light red, 4.5:1 or better on the row surface (#1B211D). */
    val MissedText = Color(0xFFFF8A8F)
}

/** WCAG 2.x contrast ratio between two colors, 1.0 (identical) to 21.0 (black on white). */
object Contrast {
    private fun channel(c: Float): Double =
        if (c <= 0.03928f) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)

    private fun luminance(c: Color): Double =
        0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)

    fun ratio(fg: Color, bg: Color): Double {
        val a = luminance(fg)
        val b = luminance(bg)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }
}

/** The watch is always dark: there is no light scheme. */
@Composable
fun WearTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = WearColors, content = content)
}
