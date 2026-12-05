package de.feineflammen.mic.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Ink = Color(0xFF0D0E12)
val Panel = Color(0xFF171920)
val Panel2 = Color(0xFF22252E)
val Line = Color(0xFF353A46)
val Coral = Color(0xFFFF5A5F)
val WaveBlue = Color(0xFF8AD4FF)
val Mint = Color(0xFF5BE3B0)
val Amber = Color(0xFFFFC857)
val ClipRed = Color(0xFFFF3B3B)
val TextHi = Color(0xFFF2F3F5)
val TextLo = Color(0xFF9AA0AD)

private val scheme = darkColorScheme(
    primary = Coral,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3A1D22),
    onPrimaryContainer = Color(0xFFFFD9DB),
    secondary = WaveBlue,
    onSecondary = Ink,
    secondaryContainer = Color(0xFF1C3442),
    onSecondaryContainer = WaveBlue,
    tertiary = Mint,
    onTertiary = Ink,
    background = Ink,
    onBackground = TextHi,
    surface = Panel,
    onSurface = TextHi,
    surfaceVariant = Panel2,
    onSurfaceVariant = TextLo,
    surfaceContainerLowest = Ink,
    surfaceContainerLow = Panel,
    surfaceContainer = Panel,
    surfaceContainerHigh = Panel2,
    surfaceContainerHighest = Panel2,
    outline = Line,
    outlineVariant = Line,
    error = ClipRed,
)

@Composable
fun MicTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
}
