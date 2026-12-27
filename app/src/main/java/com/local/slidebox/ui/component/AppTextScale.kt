package com.local.slidebox.ui.component

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

internal val LocalTextSize = staticCompositionLocalOf { mutableIntStateOf(1) }

@Composable
internal fun AppTextScale(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("appearance", 0) }
    val choice = remember { mutableIntStateOf(prefs.getInt("type", 1).coerceIn(0, 3)) }
    val density = LocalDensity.current
    val factor = listOf(1f, 1.22f, 1.36f, 1.52f)[choice.intValue]
    val adjusted = remember(density, factor) { Density(density.density, density.fontScale * factor) }
    LaunchedEffect(choice.intValue) { prefs.edit().putInt("type", choice.intValue).apply() }
    CompositionLocalProvider(LocalDensity provides adjusted, LocalTextSize provides choice, content = content)
}
