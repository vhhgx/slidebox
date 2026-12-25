@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.local.slidebox.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.albumKey
import com.local.slidebox.data.mediaDestinationPath
import com.local.slidebox.data.duplicateAlbumLabels
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.ui.component.*
import com.local.slidebox.ui.component.LinearColors as Ink
import com.local.slidebox.viewmodel.AlbumSyncBadgeInfo
import com.local.slidebox.viewmodel.AlbumUiState

private enum class Filter { ALL, SYNC, UNSET, RESIDENT }

@Composable
fun AlbumScreen(
    active: Boolean,
    state: AlbumUiState,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    onRefresh: () -> Unit,
    onOpenAlbum: (AlbumItem) -> Unit,
    onOpenSync: (AlbumItem?) -> Unit,
    onToggleResident: (AlbumItem) -> Unit,
    onTogglePin: (AlbumItem) -> Unit,
    onSort: (AlbumItem) -> Unit
) {
    var grid by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf(false) }
    var keyword by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(Filter.ALL) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val labels = remember(state.albums) { state.albums.duplicateAlbumLabels() }
    val visible = remember(state.albums, state.albumSyncInfo, keyword, selected) {
        val term = keyword.trim()
        state.albums.filter { album ->
            val matches = term.isEmpty() || album.name.contains(term, true) || album.relativePath.contains(term, true)
            matches && when (selected) {
                Filter.ALL -> true
                Filter.SYNC -> album.relativePath.albumKey() in state.albumSyncInfo
                Filter.UNSET -> album.relativePath.albumKey() !in state.albumSyncInfo
                Filter.RESIDENT -> album.resident
            }
        }
    }
    val syncCount = remember(state.albums, state.albumSyncInfo) {
        state.albums.count { it.relativePath.albumKey() in state.albumSyncInfo }
    }
    val editing = editingId?.let { id -> state.albums.firstOrNull { it.id == id } }
    fun closeSearch() {
        search = false
        keyword = ""
        if (selected == Filter.RESIDENT) selected = Filter.ALL
    }
    fun open(album: AlbumItem) {
        if (album.photoCount == 0) editingId = album.id else onOpenAlbum(album)
    }
    BackHandler(active && search, ::closeSearch)
    if (active && editing != null) {
        AlbumActions(editing, onClose = { editingId = null },
            onPin = { onTogglePin(editing) }, onResident = { onToggleResident(editing) },
            onSync = { editingId = null; onOpenSync(editing) }, onSort = { editingId = null; onSort(editing) })
    }
    Column(Modifier.fillMaxSize()) {
        SlideHeader("本地图库", "相册", formatCount(state.albums.size)) {
            SlideAction(if (search) SlideIcons.X else SlideIcons.Search, if (search) "关闭搜索" else "搜索相册") {
                if (search) closeSearch() else search = true
            }
            SlideAction(if (grid) SlideIcons.List else SlideIcons.Grid, if (grid) "切换列表视图" else "切换网格视图") {
                grid = !grid
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            if (search) {
                val focus = remember { FocusRequester() }
                SlideField(keyword, "搜索相册名称或目录", Modifier.padding(top = 6.dp).focusRequester(focus)) { keyword = it }
                LaunchedEffect(active) { if (active) focus.requestFocus() }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                val compact = search || LocalConfiguration.current.screenWidthDp < 70 + 230 * LocalDensity.current.fontScale
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                    SlidePill("全部", selected == Filter.ALL, compact) { selected = Filter.ALL }
                    if (search) SlidePill("常驻", selected == Filter.RESIDENT, compact) { selected = Filter.RESIDENT }
                    SlidePill("已同步 · $syncCount", selected == Filter.SYNC, compact) { selected = Filter.SYNC }
                    SlidePill("未配置", selected == Filter.UNSET, compact) { selected = Filter.UNSET }
                }
                SlideText("配置同步 ›", 12, 600, Ink.AccentText,
                    Modifier.clickable(role = Role.Button) { onOpenSync(null) }.padding(end = 2.dp, top = 6.dp, bottom = 6.dp))
            }
            state.error?.let {
                SlideNotice(it, danger = true)
                SlideButton("重新加载", onClick = onRefresh)
            }
            if (!hasPermission) SlideRow("照片权限", "允许访问所有照片后查看完整相册", SlideIcons.Gallery, onClick = onRequestPermission)
        }
        when {
            state.isLoading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator(color = Ink.Accent)
            }
            visible.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                SlideText(if (keyword.isNotBlank() || selected != Filter.ALL) "没有匹配的相册" else "暂无相册", color = Ink.TextMuted)
            }
            grid -> LazyVerticalGrid(
                columns = GridCells.Fixed(6), state = gridState, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(18.dp, 0.dp, 18.dp, 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                itemsIndexed(visible, key = { _, album -> album.id },
                    contentType = { i, _ -> i < 2 }, span = { i, _ -> GridItemSpan(if (i < 2) 3 else 2) }
                ) { index, album ->
                    val badge = state.albumSyncInfo[album.relativePath.albumKey()]
                    val tap = Modifier.combinedClickable(onClickLabel = "打开相册", onLongClickLabel = "相册选项",
                        onLongClick = { editingId = album.id }, onClick = { open(album) })
                    val label = labels[album.id] ?: album.name
                    if (index < 2) FeaturedAlbum(album, label, badge, tap) { onOpenSync(album) }
                    else GridAlbum(album, label, tap)
                }
            }
            else -> LazyColumn(
                Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(18.dp, 0.dp, 18.dp, 8.dp)
            ) {
                itemsIndexed(visible, key = { _, a -> a.id }, contentType = { _, _ -> "album" }) { index, album ->
                    GalleryRow(album, state.albumSyncInfo[album.relativePath.albumKey()], index < visible.lastIndex,
                        onClick = { open(album) }, onHold = { editingId = album.id }, onSync = { onOpenSync(album) })
                }
            }
        }
    }
}

@Composable
private fun AlbumActions(
    album: AlbumItem,
    onClose: () -> Unit,
    onPin: () -> Unit,
    onResident: () -> Unit,
    onSync: () -> Unit,
    onSort: () -> Unit
) {
    SlideSheet(album.name, onClose) {
        SlideText(album.relativePath, 12, color = Ink.TextMuted, lines = 5, modifier = Modifier.padding(bottom = 12.dp))
        SlideGroup {
            SlideRow("置顶相册", "优先显示在相册和整理目标中", checked = album.pinned, onClick = onPin)
            if (mediaDestinationPath(album.relativePath) != null) {
                SlideDivider()
                SlideRow("常驻相册", "清空后仍可在整理时选用此目录", checked = album.resident, onClick = onResident)
            }
        }
        SlideGroup {
            if (album.photoCount > 0) {
                SlideRow("整理此相册", icon = SlideIcons.Albums, onClick = onSort)
                SlideDivider()
            }
            SlideRow("配置同步", icon = SlideIcons.Sync, onClick = onSync)
        }
        if (album.photoCount == 0) SlideNotice("相册已清空。在整理时选择「${album.name}」，照片会移入原目录。")
    }
}

@Composable
private fun GalleryRow(
    album: AlbumItem, badge: AlbumSyncBadgeInfo?, divider: Boolean,
    onClick: () -> Unit, onHold: () -> Unit, onSync: () -> Unit
) {
    Box(Modifier.fillMaxWidth().combinedClickable(onLongClickLabel = "相册选项", onLongClick = onHold, onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
            AlbumThumbnail(album, Modifier.size(54.dp), 13.dp, 3.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                SlideText(album.name, 14.5, 600)
                val path = album.relativePath.trimEnd('/').substringBeforeLast('/', "")
                val meta = listOfNotNull("${formatCount(album.photoCount)} 张",
                    "常驻".takeIf { album.resident }, path.ifBlank { null }).joinToString(" · ")
                SlideText(meta, 12, color = Ink.TextPlaceholder)
            }
            StatusBadge(badge, false, onSync)
        }
        if (divider) SlideDivider(Modifier.align(Alignment.BottomEnd).padding(start = 67.dp, bottom = 3.dp))
    }
}

@Composable
private fun StatusBadge(info: AlbumSyncBadgeInfo?, featured: Boolean, onSync: () -> Unit) {
    if (info == null) {
        if (!featured) Box(Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onSync), Alignment.Center) {
            Icon(SlideIcons.Cloud, "配置此相册同步", Modifier.size(18.dp), Color(0xFFA1A1AA))
        }
        return
    }
    val ok = info.hasSynced && info.enabled
    val tone = when { !info.enabled -> Ink.TextMuted; ok -> Ink.SuccessText; else -> Ink.AccentText }
    val fill = when { featured -> Color(0xE6FFFFFF); !info.enabled -> Ink.BadgeBg; ok -> Ink.SuccessBg; else -> Ink.AccentLight }
    Row(Modifier.clip(CircleShape).background(fill).clickable(role = Role.Button, onClick = onSync)
        .padding(if (featured) 7.dp else 9.dp, if (featured) 3.dp else 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Icon(if (ok) SlideIcons.Tick else SlideIcons.Sync, null, Modifier.size(if (featured) 11.dp else 12.dp), tone)
        SlideText(when { !info.enabled -> "已停用"; ok -> "已同步"; else -> "待同步" },
            if (featured) 10 else 11, if (featured) 650 else 600, tone)
    }
}

@Composable
private fun FeaturedAlbum(album: AlbumItem, label: String, info: AlbumSyncBadgeInfo?, modifier: Modifier, onSync: () -> Unit) {
    val mask = remember { Brush.verticalGradient(listOf(Color(0x0F000000), Color(0x85000000))) }
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.fillMaxWidth().height(118.dp).shadow(5.dp, shape,
        ambientColor = Color(0x68171717), spotColor = Color(0x87171717)).then(modifier)) {
        AlbumThumbnail(album, Modifier.fillMaxSize(), 16.dp)
        Box(Modifier.fillMaxSize().background(mask).padding(12.dp, 11.dp)) {
            Box(Modifier.align(Alignment.TopEnd)) { StatusBadge(info, true, onSync) }
            Column(Modifier.align(Alignment.BottomStart), Arrangement.spacedBy(2.dp)) {
                SlideText(label, 14, 650, Color.White, height = 16.8)
                SlideText("${formatCount(album.photoCount)} 张", 11, color = Color(0xDBFFFFFF))
            }
        }
    }
}

@Composable
private fun GridAlbum(album: AlbumItem, label: String, modifier: Modifier) {
    Column(Modifier.fillMaxWidth().then(modifier)) {
        AlbumThumbnail(album, Modifier.fillMaxWidth().aspectRatio(1f), 13.dp, 3.dp)
        SlideText(label, 12.5, 600, modifier = Modifier.padding(top = 6.dp))
        SlideText("${formatCount(album.photoCount)} 张", 11, color = Ink.TextPlaceholder, modifier = Modifier.padding(top = 1.dp))
    }
}
