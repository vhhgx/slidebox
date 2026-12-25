package com.local.slidebox.ui.screen

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.local.slidebox.data.duplicateAlbumLabels
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.PhotoSourceType
import com.local.slidebox.ui.component.*
import com.local.slidebox.viewmodel.HomeUiState

@Composable
fun HomeScreen(
    state: HomeUiState,
    listState: LazyListState,
    hasPartialPhotoAccess: Boolean,
    onRefresh: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSort: (PhotoSourceType, String?) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        SlideHeader("滑动归类", "整理", if (state.hasPermission) "共 ${formatCount(state.allPhotoCount)} 张" else null) {
            SlideAction(SlideIcons.Refresh, "刷新", enabled = !state.isLoading, onClick = onRefresh)
        }
        when {
            !state.hasPermission -> PermissionContent(
                Modifier, hasPartialPhotoAccess, onRequestPermission, onOpenSettings
            )
            state.isLoading && state.albums.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator(color = LinearColors.Accent)
            }
            else -> {
                val camera = remember(state.albums) {
                    state.albums.firstOrNull { it.relativePath.equals("DCIM/Camera/", ignoreCase = true) }
                }
                val sources = remember(state.albums) {
                    state.albums.filter { it != camera && it.photoCount > 0 }
                }
                val labels = remember(sources) { sources.duplicateAlbumLabels() }
                LazyColumn(
                    Modifier.fillMaxSize(), state = listState,
                    contentPadding = PaddingValues(18.dp, 6.dp, 18.dp, 8.dp)
                ) {
                    state.error?.let { item { SlideText(it, color = LinearColors.Danger, lines = 4) } }
                    item("uncategorized") {
                        SortHero(state.uncategorizedCount) { onOpenSort(PhotoSourceType.UNCATEGORIZED, null) }
                    }
                    item("scope") {
                        Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.spacedBy(8.dp)) {
                            SortScope("最新照片", state.recentCount, SlideIcons.Time) { onOpenSort(PhotoSourceType.RECENT, null) }
                            SortScope("全部照片", state.allPhotoCount, SlideIcons.Grid) { onOpenSort(PhotoSourceType.ALL, null) }
                            SortScope("相机", state.cameraCount, SlideIcons.Photo) { onOpenSort(PhotoSourceType.ALBUM, camera?.id) }
                        }
                    }
                    item("albums") {
                        SlideSection("整理指定相册", "${sources.size} 个相册", Modifier.padding(top = 18.dp, bottom = 10.dp))
                    }
                    items(sources, key = { "album:${it.id}" }, contentType = { "source" }) { album ->
                        SourceAlbum(album, labels[album.id] ?: album.name) { onOpenSort(PhotoSourceType.ALBUM, album.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SortHero(count: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    val warm = LinearColors.Accent.copy(alpha = .66f)
    Row(
        Modifier.fillMaxWidth()
            .shadow(10.dp, shape, ambientColor = warm, spotColor = warm)
            .background(Brush.linearGradient(listOf(Color(0xF5FFFFFF), Color(0xF2FFF4E8))))
            .border(1.dp, LinearColors.Accent.copy(alpha = .26f), shape)
            .clickable(enabled = count > 0, role = Role.Button, onClick = onClick)
            .padding(19.dp, 19.dp, 19.dp, 17.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SlideText(formatCount(count), 34, 750, modifier = Modifier.alignByBaseline().weight(1f, false), height = 34, spacing = -1.19)
                SlideText("张未归类", 12, 550, LinearColors.AccentText, Modifier.alignByBaseline())
            }
            SlideText("待整理照片", 14, 600, Color(0xFF27272A), Modifier.padding(top = 6.dp))
            SlideText(if (count == 0) "暂无待整理照片" else "尚未移入新建相册", 11.5, color = LinearColors.TextMuted,
                modifier = Modifier.padding(top = 3.dp), lines = 2)
            Row(
                Modifier.padding(top = 13.dp).alpha(if (count > 0) 1f else .46f)
                    .shadow(5.dp, CircleShape, ambientColor = warm, spotColor = LinearColors.Accent)
                    .background(LinearColors.Accent).padding(horizontal = 14.dp, vertical = 7.dp),
                Arrangement.spacedBy(5.dp), Alignment.CenterVertically
            ) {
                SlideText("开始整理", 12.5, 600, Color.White)
                Icon(SlideIcons.Next, null, Modifier.size(13.dp), Color.White)
            }
        }
        PhotoDeck()
    }
}

@Composable
private fun PhotoDeck() {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val cards = remember(density) {
        with(density) {
            listOf(
                Brush.linearGradient(listOf(Color(0xFFFDE68A), Color(0xFFF97316))),
                Brush.linearGradient(0f to Color(0xFFBAE6FD), .55f to Color(0xFF38BDF8), 1f to Color(0xFF0284C7)),
                Brush.linearGradient(0f to Color(0xFFFED7AA), .45f to Color(0xFFFB923C), 1f to Color(0xFF7C2D12),
                    start = Offset(18.dp.toPx(), 0f), end = Offset(52.dp.toPx(), 86.dp.toPx()))
            )
        }
    }
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.padding(end = 4.dp).size(96.dp, 104.dp)) {
        cards.forEachIndexed { index, brush ->
            val offset = when (index) { 0 -> 4 to 10; 1 -> 16 to 7; else -> 10 to 4 }
            Box(
                Modifier.offset(offset.first.dp, offset.second.dp).size(70.dp, 86.dp)
                    .rotate(when (index) { 0 -> -10f; 1 -> 7f; else -> -2f })
                    .shadow(8.dp, shape).background(brush).border(2.5.dp, Color.White, shape).padding(8.dp)
            ) {
                if (index == 2) Spacer(Modifier.align(Alignment.BottomStart).size(26.dp, 3.dp).background(Color(0xBFFFFFFF), CircleShape))
            }
        }
    }
}

@Composable
private fun RowScope.SortScope(label: String, count: Int, icon: ImageVector, onClick: () -> Unit) {
    val available = count > 0
    val itemWidth = (LocalConfiguration.current.screenWidthDp - 52) / 3
    val labelWidth = with(LocalDensity.current) { 12.sp.toDp().value * 4.1f }
    val compact = itemWidth < labelWidth + 46
    val narrow = itemWidth < labelWidth + 33
    val showIcon = itemWidth >= labelWidth + 27
    Row(
        Modifier.weight(1f).heightIn(min = 54.dp).alpha(if (available) 1f else .5f)
            .slideSurface(14.dp, Color(0xE0FFFFFF)).clickable(enabled = available, role = Role.Button, onClick = onClick)
            .padding(horizontal = when { narrow -> 5.dp; compact -> 6.dp; else -> 11.dp }, vertical = 10.dp),
        Arrangement.spacedBy(when { narrow -> 4.dp; compact -> 5.dp; else -> 8.dp }, Alignment.CenterHorizontally), Alignment.CenterVertically
    ) {
        if (showIcon) Icon(icon, null, Modifier.size(if (narrow) 12.dp else 15.dp), if (available) LinearColors.AccentText else LinearColors.TextPlaceholder)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp),
            horizontalAlignment = if (showIcon) Alignment.Start else Alignment.CenterHorizontally) {
            SlideText(label, 12, 600, height = 14.4, lines = 2)
            SlideText(if (available) "${formatCount(count)} 张" else "暂无", 10.5, color = LinearColors.TextPlaceholder)
        }
    }
}

@Composable
private fun SourceAlbum(album: AlbumItem, title: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).slideSurface(15.dp, Color(0xE0FFFFFF), Color(0x11171717))
            .clickable(role = Role.Button, onClick = onClick).padding(11.dp, 10.dp, 13.dp, 10.dp),
        Arrangement.spacedBy(11.dp), Alignment.CenterVertically
    ) {
        AlbumThumbnail(album, Modifier.size(38.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
            SlideText(title, 13.5, 600, height = 16.9)
            SlideText("${formatCount(album.photoCount)} 张照片", 11.5, color = LinearColors.TextPlaceholder)
        }
        SlideText("整理", 11.5, 600, LinearColors.AccentText,
            Modifier.background(LinearColors.Accent.copy(alpha = .085f), CircleShape).padding(10.dp, 5.dp))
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
