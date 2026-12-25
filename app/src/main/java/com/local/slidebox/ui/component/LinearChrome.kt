package com.local.slidebox.ui.component

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import java.text.NumberFormat
import java.util.Locale

object LinearColors {
    val Background = Color(0xFFFAFAFA)
    val CardBg = Color.White.copy(alpha = 0.78f)
    val CardBorder = Color.Black.copy(alpha = 0.06f)
    val HeaderBg = Color.White
    val BottomBarBg = Color.White
    val Divider = Color.Black.copy(alpha = 0.045f)
    val DropdownBg = Color.Black.copy(alpha = 0.04f)
    val BadgeBg = Color.Black.copy(alpha = 0.04f)
    val IconTileBg = Color.Black.copy(alpha = 0.035f)
    val GridLine = Color(0xFF171717).copy(alpha = 0.027f)
    val TextMain = Color(0xFF171717)
    val TextMuted = Color(0xFF71717A)
    val TextPlaceholder = Color(0xFF8E8E93)
    val AccentText = Color(0xFFC54C08)
    val SuccessText = Color(0xFF047857)
    val SoftInk = Color(0xFF3F3F46)
    val Accent = Color(0xFFF97316)
    val AccentLight = Color(0xFFF97316).copy(alpha = 0.10f)
    val AccentBorder = Color(0xFFF97316).copy(alpha = 0.28f)
    val AccentSurfaceEnd = Color(0xFFFFF7ED).copy(alpha = 0.90f)
    val Success = Color(0xFF10B981)
    val SuccessBg = Color(0xFF10B981).copy(alpha = 0.10f)
    val SuccessBorder = Color(0xFF10B981).copy(alpha = 0.22f)
    val Warning = Color(0xFFF59E0B)
    val WarningBg = Color(0xFFF59E0B).copy(alpha = 0.10f)
    val WarningBorder = Color(0xFFF59E0B).copy(alpha = 0.22f)
    val Danger = Color(0xFFEF4444)
    val DangerBorder = Color(0xFFEF4444).copy(alpha = 0.22f)
}

enum class LinearBottomNavTab { HOME, ALBUMS, SYNC, SETTINGS }

fun Modifier.linearGridBackground(): Modifier = this
    .background(LinearColors.Background)
    .drawWithCache {
        val step = 30.dp.toPx()
        val line = 1.dp.toPx()
        val topRight = Offset(size.width * .78f, -size.height * .04f)
        val topLeft = Offset(size.width * .12f, size.height * .04f)
        val rightRadius = (size.width * .68f).coerceAtLeast(1f)
        val leftRadius = (size.width * .70f * .65f).coerceAtLeast(1f)
        val right = Brush.radialGradient(
            listOf(LinearColors.Accent.copy(alpha = .115f), LinearColors.Accent.copy(alpha = 0f)),
            center = topRight, radius = rightRadius
        )
        val peach = Color(0xFFFB923C)
        val left = Brush.radialGradient(
            listOf(peach.copy(alpha = .055f), peach.copy(alpha = 0f)),
            center = topLeft, radius = leftRadius
        )
        val rightScale = 300.dp.toPx() * .68f / rightRadius
        val leftScale = 220.dp.toPx() * .65f / leftRadius
        onDrawBehind {
            var x = line / 2
            while (x < size.width) {
                drawLine(LinearColors.GridLine, Offset(x, 0f), Offset(x, size.height), line)
                x += step
            }
            var y = line / 2
            while (y < size.height) {
                drawLine(LinearColors.GridLine, Offset(0f, y), Offset(size.width, y), line)
                y += step
            }
            scale(1f, leftScale, topLeft) { drawCircle(left, leftRadius, topLeft) }
            scale(1f, rightScale, topRight) { drawCircle(right, rightRadius, topRight) }
        }
    }

@Composable
fun LightSystemBarsEffect(light: Boolean = true, lightNavigation: Boolean = light) {
    val view = LocalView.current
    DisposableEffect(view, light, lightNavigation) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val previousLightStatusBars = controller?.isAppearanceLightStatusBars
        val previousLightNavBars = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = light
        controller?.isAppearanceLightNavigationBars = lightNavigation
        onDispose {
            if (previousLightStatusBars != null) {
                controller.isAppearanceLightStatusBars = previousLightStatusBars
            }
            if (previousLightNavBars != null) {
                controller.isAppearanceLightNavigationBars = previousLightNavBars
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun LinearIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    enabled: Boolean = true,
    borderColor: Color = LinearColors.CardBorder,
    contentColor: Color = LinearColors.TextMuted,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
        modifier = modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.38f)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
        shape = shape,
        color = LinearColors.CardBg,
        border = BorderStroke(1.dp, borderColor),
        contentColor = contentColor
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
fun LinearGroupedCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 6.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.04f),
                spotColor = Color.Black.copy(alpha = 0.05f)
            ),
        shape = shape,
        color = LinearColors.CardBg,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Column(content = content)
    }
}

@Composable
fun LinearBottomNavBar(
    selectedTab: LinearBottomNavTab,
    onSelect: (LinearBottomNavTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier = modifier.navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp)
            .fillMaxWidth().heightIn(min = 56.dp)
            .shadow(8.dp, shape, ambientColor = Color(0x53171717), spotColor = Color(0x68171717))
            .background(Color.White.copy(alpha = .92f), shape)
            .border(1.dp, Color(0x14171717), shape)
            .padding(horizontal = 6.dp)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LinearBottomNavTab.entries.forEach { tab ->
            val selected = selectedTab == tab
            val (title, icon) = when (tab) {
                LinearBottomNavTab.HOME -> "整理" to if (selected) SlideIcons.HomeOn else SlideIcons.Home
                LinearBottomNavTab.ALBUMS -> "相册" to if (selected) SlideIcons.AlbumsOn else SlideIcons.Albums
                LinearBottomNavTab.SYNC -> "同步" to SlideIcons.Sync
                LinearBottomNavTab.SETTINGS -> "设置" to if (selected) SlideIcons.SettingsOn else SlideIcons.Settings
            }
            LinearNavItem(title, icon, selected, { if (!selected) onSelect(tab) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun LinearNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val tint = if (selected || pressed) LinearColors.AccentText else LinearColors.TextPlaceholder
    Column(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(16.dp))
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick
            )
            .background(if (pressed || selected) LinearColors.AccentLight else Color.Transparent),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(19.dp), tint = tint)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 10.5.sp, lineHeight = 15.sp,
            fontWeight = if (selected) FontWeight(650) else FontWeight.Medium, color = tint)
    }
}

fun formatCount(count: Int): String =
    if (count in 0..999) count.toString() else NumberFormat.getIntegerInstance(Locale.US).format(count)
