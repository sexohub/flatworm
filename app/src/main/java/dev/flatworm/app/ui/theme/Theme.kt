package dev.flatworm.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Ink-world ramp after the unslop pass: chrome stays a quiet cool graphite and
// terminal green is only an accent (selection, live status, primary key).
val ConsoleBg = Color(0xFF0B0D14)   // page background
val Surface1 = Color(0xFF11141C)    // cards
val Surface2 = Color(0xFF1A1E28)    // raised: inputs, active rows, chips, keycaps
val Border = Color(0x14EEF0F5)      // hairline = 8% of primary text
val BorderBright = Color(0x2EEEF0F5)
val Ink = Color(0xFFEEF0F5)         // primary text
val Secondary = Color(0xFFA3A9B8)   // secondary text
val Muted = Color(0xFF8A91A2)       // muted meta and icons
val Phosphor = Color(0xFF5BC98C)    // restrained terminal green (accent)
val PhosphorDim = Color(0xFF3E8F63)
val Amber = Color(0xFFD8A84A)       // semantic warning, toned down
val Danger = Color(0xFFE5484D)      // semantic error, toned down
val Info = Color(0xFF7DA7D9)

private val FlatwormColors = darkColorScheme(
    primary = Phosphor,
    onPrimary = Color(0xFF07130B),
    primaryContainer = Surface2,
    onPrimaryContainer = Ink,
    secondary = Secondary,
    onSecondary = ConsoleBg,
    secondaryContainer = Surface2,
    onSecondaryContainer = Ink,
    tertiary = Info,
    onTertiary = Color(0xFF08131F),
    background = ConsoleBg,
    onBackground = Ink,
    surface = ConsoleBg,
    onSurface = Ink,
    surfaceVariant = Surface1,
    onSurfaceVariant = Secondary,
    surfaceContainer = Surface1,
    surfaceContainerHigh = Surface2,
    surfaceContainerHighest = Surface2,
    outline = BorderBright,
    outlineVariant = Border,
    error = Danger,
    onError = Color(0xFF1A0505),
    errorContainer = Surface1,
    onErrorContainer = Danger,
    inverseSurface = Ink,
    inverseOnSurface = ConsoleBg,
    scrim = Color(0xCC000000),
)

@Composable
fun FlatwormTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = FlatwormColors, content = content)
}
