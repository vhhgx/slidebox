package com.local.slidebox.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.PhotoSourceType
import com.local.slidebox.ui.component.LightSystemBarsEffect
import com.local.slidebox.ui.component.LinearBottomNavBar
import com.local.slidebox.ui.component.LinearBottomNavTab
import com.local.slidebox.ui.component.LinearColors
import com.local.slidebox.ui.component.LinearCountBadge
import com.local.slidebox.ui.component.LinearGlassHeader
import com.local.slidebox.ui.component.LinearGroupedCard
import com.local.slidebox.ui.component.LinearIconButton
import com.local.slidebox.ui.component.LinearSectionHeader
import com.local.slidebox.ui.component.formatCount
import com.local.slidebox.ui.component.linearGridBackground
import com.local.slidebox.viewmodel.HomeUiState

@Composable
fun HomeScreen(
    state: HomeUiState,
    hasPartialPhotoAccess: Boolean,
    onRefresh: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSort: (PhotoSourceType, String?) -> Unit,
    onOpenAlbums: () -> Unit,
    onOpenMore: () -> Unit
) {
    LightSystemBarsEffect()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .linearGridBackground()
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                LinearGlassHeader(title = "整理") {
                    LinearIconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新",
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            },
            bottomBar = {
                LinearBottomNavBar(
                    selectedTab = LinearBottomNavTab.HOME,
                    onSelectHome = {},
                    onSelectAlbums = onOpenAlbums,
                    onSelectMore = onOpenMore
                )
            }
        ) { padding ->
            when {
                !state.hasPermission -> PermissionContent(
                    modifier = Modifier.padding(padding),
                    hasPartialPhotoAccess = hasPartialPhotoAccess,
                    onRequestPermission = onRequestPermission,
                    onOpenSettings = onOpenSettings
                )
                state.isLoading && state.albums.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = LinearColors.Accent)
                    }
                }
                else -> {
                    val cameraAlbum = state.albums.firstOrNull {
                        it.relativePath.equals("DCIM/Camera/", ignoreCase = true)
                    }
                    val otherAlbums = state.albums.filterNot {
                        it.relativePath.equals("DCIM/Camera/", ignoreCase = true)
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item(key = "header_uncategorized") {
                            LinearSectionHeader(title = "未分类区域", meta = "4 BUCKETS")
                        }

                        item(key = "bento_featured") {
                            FeaturedUncategorizedCard(
                                count = state.uncategorizedCount,
                                onClick = { onOpenSort(PhotoSourceType.UNCATEGORIZED, null) }
                            )
                        }

                        item(key = "bento_row") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                BentoMetricCard(
                                    label = "最近的",
                                    count = state.recentCount,
                                    icon = Icons.Rounded.Schedule,
                                    onClick = { onOpenSort(PhotoSourceType.RECENT, null) },
                                    modifier = Modifier.weight(1f)
                                )
                                BentoMetricCard(
                                    label = cameraAlbum?.name ?: "Camera",
                                    count = state.cameraCount,
                                    icon = Icons.Rounded.CameraAlt,
                                    onClick = { onOpenSort(PhotoSourceType.ALBUM, cameraAlbum?.id ?: "DCIM/Camera/") },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        item(key = "bento_all") {
                            AllPhotosRowCard(
                                count = state.allPhotoCount,
                                onClick = { onOpenSort(PhotoSourceType.ALL, null) }
                            )
                        }

                        if (otherAlbums.isNotEmpty()) {
                            item(key = "header_other_albums") {
                                Spacer(Modifier.height(10.dp))
                                LinearSectionHeader(
                                    title = "其他相册",
                                    meta = "${otherAlbums.size} ALBUMS"
                                )
                            }

                            item(key = "grouped_other_albums") {
                                LinearGroupedCard {
                                    otherAlbums.forEachIndexed { index, album ->
                                        HomeAlbumRow(
                                            album = album,
                                            onClick = { onOpenSort(PhotoSourceType.ALBUM, album.id) }
                                        )
                                        if (index < otherAlbums.lastIndex) {
                                            HorizontalDivider(thickness = 1.dp, color = LinearColors.Divider)
                                        }
                                    }
                                }
                            }
                        }

                        if (state.targetAlbums.isNotEmpty()) {
                            val existingPaths = otherAlbums.map { it.relativePath.lowercase() }.toSet()
                            val extraTargets = state.targetAlbums.filterNot {
                                it.relativePath.lowercase() in existingPaths
                            }
                            if (extraTargets.isNotEmpty()) {
                                item(key = "header_target_albums") {
                                    Spacer(Modifier.height(10.dp))
                                    LinearSectionHeader(
                                        title = "目标相册",
                                        meta = "${extraTargets.size} TARGETS"
                                    )
                                }

                                item(key = "grouped_target_albums") {
                                    LinearGroupedCard {
                                        extraTargets.forEachIndexed { index, album ->
                                            HomeAlbumRow(
                                                album = album,
                                                onClick = { onOpenSort(PhotoSourceType.ALBUM, album.id) }
                                            )
                                            if (index < extraTargets.lastIndex) {
                                                HorizontalDivider(thickness = 1.dp, color = LinearColors.Divider)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item(key = "bottom_spacer") {
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeaturedUncategorizedCard(
    count: Int,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 10.dp,
                shape = shape,
                ambientColor = LinearColors.Accent.copy(alpha = 0.20f),
                spotColor = LinearColors.Accent.copy(alpha = 0.22f)
            )
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.94f),
                        LinearColors.AccentSurfaceEnd
                    )
                )
            )
            .clickable(onClick = onClick)
    ) {
        Surface(
            color = Color.Transparent,
            shape = shape,
            border = BorderStroke(1.dp, LinearColors.AccentBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(LinearColors.AccentLight)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(LinearColors.Accent)
                        )
                        Text(
                            text = "待整理队列",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = LinearColors.Accent
                        )
                    }
                    Spacer(Modifier.height(7.dp))
                    Text(
                        text = "所有未分类",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LinearColors.TextMain
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "点击直接进入滑动整理",
                        fontSize = 11.sp,
                        color = LinearColors.TextMuted
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatCount(count),
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = (-0.6).sp,
                        color = LinearColors.Accent,
                        lineHeight = 30.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "开始清理 →",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                        color = LinearColors.Accent
                    )
                }
            }
        }
    }
}

@Composable
private fun BentoMetricCard(
    label: String,
    count: Int,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .shadow(
                elevation = 6.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.04f),
                spotColor = Color.Black.copy(alpha = 0.05f)
            )
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = LinearColors.CardBg,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 15.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = LinearColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(LinearColors.IconTileBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = LinearColors.TextMuted
                    )
                }
            }
            Text(
                text = formatCount(count),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = (-0.5).sp,
                color = LinearColors.TextMain,
                lineHeight = 26.sp
            )
        }
    }
}

@Composable
private fun AllPhotosRowCard(
    count: Int,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 6.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.04f),
                spotColor = Color.Black.copy(alpha = 0.05f)
            )
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = LinearColors.CardBg,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 15.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(LinearColors.IconTileBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GridView,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = LinearColors.TextMuted
                    )
                }
                Text(
                    text = "所有照片",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = LinearColors.TextMain
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = formatCount(count),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = (-0.3).sp,
                    color = LinearColors.TextMain
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = LinearColors.TextPlaceholder
                )
            }
        }
    }
}

@Composable
private fun HomeAlbumRow(
    album: AlbumItem,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = album.name,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = LinearColors.TextMain,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LinearCountBadge(count = album.photoCount)
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = LinearColors.TextPlaceholder
            )
        }
    }
}

@Composable
private fun PermissionContent(
    modifier: Modifier,
    hasPartialPhotoAccess: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        LinearGroupedCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (hasPartialPhotoAccess) "需要完整照片权限" else "需要照片访问权限",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LinearColors.TextMain
                )
                Text(
                    text = if (hasPartialPhotoAccess) {
                        "当前只允许访问部分照片。整理和同步完整相册需要允许访问所有照片。"
                    } else {
                        "授权访问本地图片后即可开始快速滑动整理和相册同步。"
                    },
                    fontSize = 13.sp,
                    color = LinearColors.TextMuted,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onRequestPermission,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LinearColors.Accent,
                        contentColor = Color.White
                    )
                ) {
                    Text(if (hasPartialPhotoAccess) "允许访问所有照片" else "授权访问照片")
                }
                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, LinearColors.CardBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = LinearColors.TextMain)
                ) {
                    Text("打开系统设置")
                }
            }
        }
    }
}
