package dev.flatworm.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Flatworm palette: near-black console, phosphor green accents, amber warnings.
val ConsoleBg = Color(0xFF070B09)
val Surface1 = Color(0xFF0E1512)
val Surface2 = Color(0xFF141E19)
val Border = Color(0xFF1F2E26)
val BorderBright = Color(0xFF2C4438)
val Phosphor = Color(0xFF56F28D)
val PhosphorDim = Color(0xFF2BB865)
val Ink = Color(0xFFE6F2EB)
val Muted = Color(0xFF84988C)
val Amber = Color(0xFFF5B84B)
val Danger = Color(0xFFFF6E6E)
val Info = Color(0xFF6EC8FF)

private val FlatwormColors = darkColorScheme(
    primary = Phosphor,
    onPrimary = Color(0xFF03140A),
    primaryContainer = Color(0xFF10351F),
    onPrimaryContainer = Phosphor,
    secondary = PhosphorDim,
    onSecondary = Color(0xFF03140A),
    secondaryContainer = Surface2,
    onSecondaryContainer = Ink,
    tertiary = Info,
    onTertiary = Color(0xFF041520),
    background = ConsoleBg,
    onBackground = Ink,
    surface = ConsoleBg,
    onSurface = Ink,
    surfaceVariant = Surface2,
    onSurfaceVariant = Muted,
    surfaceContainer = Surface1,
    surfaceContainerHigh = Surface2,
    surfaceContainerHighest = Surface2,
    outline = Border,
    outlineVariant = Border,
    error = Danger,
    onError = Color(0xFF2A0606),
    errorContainer = Color(0xFF3A1212),
    onErrorContainer = Color(0xFFFFD9D9),
    inverseSurface = Ink,
    inverseOnSurface = ConsoleBg,
    scrim = Color(0xCC000000),
)

@Composable
fun FlatwormTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = FlatwormColors, content = content)
}
