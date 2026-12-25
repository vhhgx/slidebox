@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.local.slidebox.ui.component

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.local.slidebox.ui.component.LinearColors as Ink

internal val Line = Color(0x12171717)
internal val MutedTile = Color(0xFFF4F4F5)
internal val ErrorInk = Color(0xFFDC2626)

internal fun Modifier.warmSurface(radius: Dp = 18.dp, error: Boolean = false, elevation: Dp = 0.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    val edge = if (error) Color(0x38DC2626) else Ink.AccentBorder
    val end = if (error) Color(0xFFFFF5F5) else Color(0xFFFFF5EB)
    return shadow(elevation, shape, ambientColor = edge, spotColor = edge).clip(shape)
        .background(Brush.linearGradient(listOf(Color.White, end))).border(1.dp, edge, shape)
}

@Composable
internal fun OptionWrap(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
internal fun OptionChip(text: String, on: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    SlideText(text, if (compact) 11 else 12, if (on) 650 else 550,
        if (on) Ink.AccentText else Color(0xFF52525B),
        Modifier.slideSurface(99.dp, if (on) Color(0xFFFFF2E7) else MutedTile,
            if (on) Ink.AccentBorder else Color.Transparent)
            .semantics { selected = on }.clickable(role = Role.Button, onClick = onClick)
            .padding(if (compact) 7.dp else 13.dp, if (compact) 5.dp else 8.dp))
}

@Composable
internal fun AddOption(label: String, pill: Boolean = true, onClick: () -> Unit) {
    val radius = if (pill) 99.dp else 10.dp
    val shape = RoundedCornerShape(radius)
    Row(Modifier.clip(shape).drawWithCache {
        val width = 1.dp.toPx()
        val corner = CornerRadius((radius.toPx().coerceAtMost(size.height / 2) - width / 2).coerceAtLeast(0f))
        val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))
        val stroke = Stroke(width, pathEffect = dash)
        onDrawBehind {
            drawRoundRect(Ink.AccentBorder, Offset(width / 2, width / 2),
                Size((size.width - width).coerceAtLeast(0f), (size.height - width).coerceAtLeast(0f)),
                corner, style = stroke)
        }
    }.clickable(role = Role.Button, onClick = onClick)
        .padding(if (pill) 13.dp else 12.dp, if (pill) 8.dp else 7.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Icon(SlideIcons.Plus, null, Modifier.size(if (pill) 11.dp else 14.dp), Ink.AccentText)
        SlideText(label, 12, if (pill) 550 else 600, Ink.AccentText)
    }
}

@Composable
internal fun OptionsGrid(count: Int, gap: Dp = 9.dp, columns: Int = 2, content: @Composable (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.spacedBy(gap)) {
        for (first in 0 until count step columns) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(gap)) {
                repeat(columns) { offset ->
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        if (first + offset < count) content(first + offset)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ConfigTile(
    title: String, value: String, icon: ImageVector? = null, on: Boolean = false, onClick: () -> Unit
) {
    val surface = if (on) Modifier.warmSurface(16.dp) else Modifier.slideSurface(16.dp)
    Column(Modifier.fillMaxSize().heightIn(min = if (icon == null) 74.dp else 92.dp)
        .then(surface).clickable(role = Role.Button, onClick = onClick).padding(14.dp, 14.dp, 14.dp, 13.dp),
        Arrangement.spacedBy(if (icon == null) 4.dp else 10.dp)) {
        if (icon != null) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                IconTile(icon, warm = on, size = 30.dp, iconSize = 14.dp, radius = 9.dp)
                Icon(SlideIcons.Right, null, Modifier.size(14.dp), Color(0xFFB4B4BA))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SlideText(title, 13, 650, height = 16.25, lines = 2)
            SlideText(value, 11.5, if (on) 500 else 400, if (on) Ink.AccentText else Ink.TextMuted, lines = 2, height = 15.5)
        }
    }
}

@Composable
internal fun IconTile(
    icon: ImageVector, warm: Boolean = false, size: Dp = 36.dp, iconSize: Dp = 20.dp, radius: Dp = 11.dp
) {
    Box(Modifier.size(size).background(if (warm) Color(0xFFFFF2E7) else MutedTile, RoundedCornerShape(radius)),
        Alignment.Center) {
        Icon(icon, null, Modifier.size(iconSize), if (warm) Ink.AccentText else Ink.SoftInk)
    }
}

@Composable
internal fun ConditionTile(title: String, subtitle: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().fillMaxHeight()
        .slideSurface(14.dp, if (checked) Color(0xFFFFF4EA) else Ink.Background, if (checked) Color(0x52F97316) else Line)
        .toggleable(checked, role = Role.Switch, onValueChange = onToggle).padding(13.dp, 12.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
            SlideText(title, 12.5, 600, Color(0xFF27272A), lines = 3)
            SlideText(subtitle, 10.5, color = Ink.TextPlaceholder, lines = 5)
        }
        Box(Modifier.size(16.dp).background(if (checked) Ink.Accent else Color.Transparent, CircleShape)
            .border(1.5.dp, if (checked) Ink.Accent else Color(0xFFD4D4D8), CircleShape), Alignment.Center) {
            if (checked) Icon(SlideIcons.Check, null, Modifier.size(12.dp), Color.White)
        }
    }
}

@Composable
internal fun TextLink(text: String, icon: ImageVector? = null, danger: Boolean = false, onClick: () -> Unit) {
    val color = if (danger) ErrorInk else Ink.AccentText
    Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 3.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.size(14.dp), color)
        SlideText(text, 12.5, 600, color)
    }
}

@Composable
internal fun Hint(text: String) = SlideText(text, 11.5, color = Ink.TextMuted,
    modifier = Modifier.padding(2.dp, 4.dp, 2.dp, 10.dp), lines = Int.MAX_VALUE, height = 17.8)

