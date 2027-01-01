package com.tarjem.xbox.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val XboxGreen = Color(0xFF107C10)
val XboxGreenLight = Color(0xFF22C55E)
val AccentCyan = Color(0xFF38BDF8)
val BgDeep = Color(0xFF0B1215)
val BgSurface = Color(0xFF131E24)
val BgCard = Color(0xFF19262E)
val TextPrimary = Color(0xFFF1F5F9)
val TextMuted = Color(0xFF94A3B8)
val DangerRed = Color(0xFFEF4444)

private val TarjemColorScheme = darkColorScheme(
    primary = XboxGreenLight,
    onPrimary = Color(0xFF041406),
    secondary = AccentCyan,
    onSecondary = Color(0xFF041824),
    background = BgDeep,
    onBackground = TextPrimary,
    surface = BgSurface,
    onSurface = TextPrimary,
    surfaceVariant = BgCard,
    onSurfaceVariant = TextMuted,
    error = DangerRed
)

@Composable
fun TarjemXboxTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TarjemColorScheme,
        content = content
    )
}
