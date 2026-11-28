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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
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
    val HeaderBg = Color(0xFFFAFAFA).copy(alpha = 0.88f)
    val BottomBarBg = Color(0xFFFAFAFA).copy(alpha = 0.92f)
    val Divider = Color.Black.copy(alpha = 0.045f)
    val DropdownBg = Color.Black.copy(alpha = 0.04f)
    val BadgeBg = Color.Black.copy(alpha = 0.04f)
    val IconTileBg = Color.Black.copy(alpha = 0.035f)
    val GridLine = Color.Black.copy(alpha = 0.03f)
    val TextMain = Color(0xFF171717)
    val TextMuted = Color(0xFF737373)
    val TextPlaceholder = Color(0xFFA3A3A3)
    val Accent = Color(0xFFF97316)
    val AccentLight = Color(0xFFF97316).copy(alpha = 0.09f)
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

enum class LinearBottomNavTab { HOME, ALBUMS, MORE }

fun Modifier.linearGridBackground(): Modifier = this
    .background(LinearColors.Background)
    .drawBehind {
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(LinearColors.AccentLight, Color.Transparent),
                center = Offset(size.width * 0.5f, 0f),
                radius = size.width * 0.85f
            )
        )
        val gridSpacingPx = 30.dp.toPx()
        val strokeWidthPx = 1.dp.toPx()
        var x = gridSpacingPx
        while (x < size.width) {
            drawLine(
                color = LinearColors.GridLine,
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = strokeWidthPx
            )
            x += gridSpacingPx
        }
        var y = gridSpacingPx
        while (y < size.height) {
            drawLine(
                color = LinearColors.GridLine,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = strokeWidthPx
            )
            y += gridSpacingPx
        }
    }

@Composable
fun LightSystemBarsEffect() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val previousLightStatusBars = controller?.isAppearanceLightStatusBars
        val previousLightNavBars = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = true
        controller?.isAppearanceLightNavigationBars = true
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
    size: Dp = 34.dp,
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
fun LinearGlassHeader(
    title: String,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(LinearColors.HeaderBg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp,
                color = LinearColors.TextMain
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                content = actions
            )
        }
        HorizontalDivider(thickness = 1.dp, color = LinearColors.CardBorder)
    }
}

@Composable
fun LinearSectionHeader(
    title: String,
    meta: String? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.2.sp,
            color = LinearColors.TextMuted
        )
        if (!meta.isNullOrBlank()) {
            Text(
                text = meta,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                letterSpacing = (-0.2).sp,
                color = LinearColors.TextPlaceholder
            )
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
fun LinearCountBadge(
    count: Int,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .widthIn(min = 42.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(LinearColors.BadgeBg)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = formatCount(count),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            letterSpacing = (-0.2).sp,
            color = LinearColors.TextMuted,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun LinearBottomNavBar(
    selectedTab: LinearBottomNavTab,
    onSelectHome: () -> Unit,
    onSelectAlbums: () -> Unit,
    onSelectMore: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(LinearColors.BottomBarBg)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(thickness = 1.dp, color = LinearColors.CardBorder)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LinearNavItem(
                label = "整理",
                icon = Icons.Rounded.Home,
                selected = selectedTab == LinearBottomNavTab.HOME,
                onClick = onSelectHome,
                modifier = Modifier.weight(1f)
            )
            LinearNavItem(
                label = "相册",
                icon = Icons.Rounded.PhotoLibrary,
                selected = selectedTab == LinearBottomNavTab.ALBUMS,
                onClick = onSelectAlbums,
                modifier = Modifier.weight(1f)
            )
            LinearNavItem(
                label = "更多",
                icon = Icons.Rounded.MoreHoriz,
                selected = selectedTab == LinearBottomNavTab.MORE,
                onClick = onSelectMore,
                modifier = Modifier.weight(1f)
            )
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
    val tint = if (selected) LinearColors.Accent else LinearColors.TextMuted

    Column(
        modifier = modifier
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            modifier = Modifier.size(21.dp),
            tint = tint
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = tint
        )
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .width(16.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (selected) LinearColors.Accent else Color.Transparent)
        )
    }
}

fun formatCount(count: Int): String = NumberFormat.getIntegerInstance(Locale.US).format(count)
