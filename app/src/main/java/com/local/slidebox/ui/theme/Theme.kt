package com.local.slidebox.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF4DD2FF),
    onPrimary = Color(0xFF001F2A),
    secondary = Color(0xFFA6E3A1),
    background = Color(0xFF0B0D10),
    surface = Color(0xFF151A20),
    surfaceVariant = Color(0xFF202832),
    onBackground = Color(0xFFE8EEF4),
    onSurface = Color(0xFFE8EEF4),
    error = Color(0xFFFFB4AB)
)

@Composable
fun PhotoSorterTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        content = content
    )
}
