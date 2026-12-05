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
    background = Color(0xFF0F1511),
    onBackground = Color(0xFFE8EDE8),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

/** The watch is always dark: there is no light scheme. */
@Composable
fun WearTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = WearColors, content = content)
}
