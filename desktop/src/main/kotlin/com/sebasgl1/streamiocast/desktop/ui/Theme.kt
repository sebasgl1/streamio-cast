package com.sebasgl1.streamiocast.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFF8A6CFF)
val Good = Color(0xFF5FD68A)
val Warn = Color(0xFFFFC857)

private val colors = darkColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    secondary = Color(0xFFB9A8FF),
    background = Color(0xFF0F0D17),
    surface = Color(0xFF17141F),
    surfaceVariant = Color(0xFF221E2D),
    onSurface = Color(0xFFECE8F6),
    onSurfaceVariant = Color(0xFFA9A3BA),
    secondaryContainer = Color(0xFF34295C),
    onSecondaryContainer = Color.White,
)

@Composable
fun StreamioTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}
