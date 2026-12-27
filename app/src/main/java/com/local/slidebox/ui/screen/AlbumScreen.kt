@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.local.slidebox.ui.screen

import com.local.slidebox.data.model.PhotoSourceType
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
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

private enum class Filter(val title: String) {
    ALL("全部相册"), SYNC("已配置同步"), UNSET("未配置同步"), RESIDENT("常驻相册")
}

// Bound the number of live covers and text layouts, even when the user has hundreds of albums.
internal const val MAX_EAGER_ALBUMS = 30

internal fun albumDragSlop(systemPx: Float, minimumPx: Float): Float =
    minOf(systemPx, maxOf(systemPx * 0.75f, minimumPx))

internal fun albumColumns(widthDp: Float, fontScale: Float): Int {
    val minCell = maxOf(92f, 72f * fontScale)
    return ((widthDp + 16f) / (minCell + 16f)).toInt().coerceIn(2, 3)
}

@Composable
fun AlbumScreen(
    active: Boolean,
    state: AlbumUiState,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    onRefresh: () -> Unit,
    onOpenAlbum: (AlbumItem) -> Unit,
    onOpenSync: (AlbumItem?) -> Unit,
    onCollection: (PhotoSourceType, String) -> Unit,
    onCreate: (String) -> Unit,
    onToggleResident: (AlbumItem) -> Unit,
    onTogglePin: (AlbumItem) -> Unit,
    onSort: (AlbumItem) -> Unit
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    if (creating) CreateAlbumDialog(state.albums, { creating = false }, onCreate)
    var grid by rememberSaveable { mutableStateOf(true) }
    var search by rememberSaveable { mutableStateOf(false) }
    var keyword by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(Filter.ALL) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var filtering by rememberSaveable { mutableStateOf(false) }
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
    if (filtering) {
        SlideSheet("筛选相册", { filtering = false }) {
            SlideGroup {
                Filter.entries.forEach { filter ->
                    val count = when (filter) {
                        Filter.ALL -> state.albums.size
                        Filter.SYNC -> syncCount
                        Filter.UNSET -> state.albums.size - syncCount
                        Filter.RESIDENT -> state.albums.count { it.resident }
                    }
                    SlideRow("${filter.title} · $count", checked = selected == filter) {
                        selected = filter
                        filtering = false
                    }
                }
            }
            SlideRow("配置同步", icon = SlideIcons.Sync) { filtering = false; onOpenSync(null) }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(22.dp, 10.dp, 22.dp, 12.dp),
            Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 44.dp)
                .clickable(role = Role.Button, onClickLabel = "筛选相册") { filtering = true },
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                SlideText(if (selected == Filter.ALL) "相册" else selected.title,
                    if (selected == Filter.ALL) 22 else 16, 700, modifier = Modifier.weight(1f, false))
                SlideText(formatCount(visible.size), 12, 500, Ink.TextMuted)
                Icon(SlideIcons.Chevron, "筛选相册", Modifier.size(16.dp).rotate(90f), Ink.TextMuted)
            }
            SlideAction(if (search) SlideIcons.X else SlideIcons.Search, if (search) "关闭搜索" else "搜索相册") {
                if (search) closeSearch() else search = true
            }
            SlideAction(if (grid) SlideIcons.List else SlideIcons.Grid, if (grid) "切换列表视图" else "切换网格视图") {
                grid = !grid
            }
            if (hasPermission) SlideAction(SlideIcons.Plus, "新建相册", true) { creating = true }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) {
            if (search) {
                val focus = remember { FocusRequester() }
                SlideField(keyword, "搜索相册名称或目录", Modifier.padding(bottom = 10.dp).focusRequester(focus)) { keyword = it }
                LaunchedEffect(active) { if (active) focus.requestFocus() }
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
                if (selected != Filter.ALL) TextLink("没有匹配的相册 · 查看全部") { selected = Filter.ALL }
                else SlideText(if (keyword.isNotBlank()) "没有匹配的相册" else "暂无相册", color = Ink.TextMuted)
            }
            else -> key(selected, keyword, search) {
                AlbumRows(visible, labels, state.albumSyncInfo, grid, ::open, { editingId = it.id }, onOpenSync,
                    shortcuts = if (search || !hasPermission || selected != Filter.ALL) null else ({
                        AlbumShortcuts(state.albums, onCollection, ::open)
                    }))
            }
        }
    }
}

@Composable
private fun AlbumRows(
    albums: List<AlbumItem>, labels: Map<String, String>, badges: Map<String, AlbumSyncBadgeInfo>,
    grid: Boolean, open: (AlbumItem) -> Unit, hold: (AlbumItem) -> Unit, sync: (AlbumItem) -> Unit,
    shortcuts: (@Composable () -> Unit)?
) {
    val gridScroll = rememberScrollState()
    val listScroll = rememberScrollState()
    val lazyGrid = rememberLazyListState()
    val lazyList = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val gutter = 22.dp
        val contentWidth = maxWidth - gutter * 2
        val columns = if (grid) albumColumns(contentWidth.value, density.fontScale) else 1
        val coverWidth = if (grid) (contentWidth - 16.dp * (columns - 1)) / columns else 54.dp
        val pixels = with(density) { coverWidth.roundToPx() }.coerceIn(96, 480)
        val rows = remember(albums, columns) { albums.chunked(columns) }
        val rowContent: @Composable (List<AlbumItem>) -> Unit = { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = if (grid) 24.dp else 3.dp),
                Arrangement.spacedBy(16.dp)) {
                for (album in row) key(album.id) {
                    val badge = badges[album.relativePath.albumKey()]
                    if (grid) {
                        GridAlbum(album, labels[album.id] ?: album.name, badge, pixels,
                            Modifier.weight(1f).combinedClickable(onClickLabel = "打开相册", onLongClickLabel = "相册选项",
                                onLongClick = { hold(album) }, onClick = { open(album) })) { sync(album) }
                    } else {
                        GalleryRow(album, badge, album != albums.last(), pixels,
                            onClick = { open(album) }, onHold = { hold(album) }, onSync = { sync(album) })
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        // Scope the drag threshold to album browsing. Keep the platform's long-press timing.
        val system = LocalViewConfiguration.current
        val slop = with(density) { albumDragSlop(system.touchSlop, 6.dp.toPx()) }
        val browsing = remember(system, slop) {
            object : ViewConfiguration by system { override val touchSlop = slop }
        }
        CompositionLocalProvider(LocalViewConfiguration provides browsing) {
            // Insets belong inside the scrolling surface so a drag can start in either gutter.
            if (albums.size <= MAX_EAGER_ALBUMS) {
                Column(Modifier.fillMaxSize().verticalScroll(if (grid) gridScroll else listScroll)
                    .padding(horizontal = gutter)) {
                    shortcuts?.invoke()
                    rows.forEach { rowContent(it) }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = if (grid) lazyGrid else lazyList,
                    contentPadding = PaddingValues(horizontal = gutter)) {
                    if (shortcuts != null) item(key = "shortcuts", contentType = "shortcuts") { shortcuts() }
                    itemsIndexed(rows, key = { _, row -> "row:${row.first().id}" },
                        contentType = { _, _ -> columns }) { _, row -> rowContent(row) }
                }
            }
        }
    }
}

@Composable
private fun AlbumShortcuts(
    albums: List<AlbumItem>, onCollection: (PhotoSourceType, String) -> Unit, open: (AlbumItem) -> Unit
) {
    val camera = remember(albums) { albums.firstOrNull { it.relativePath.equals("DCIM/Camera/", true) } }
    val shots = remember(albums) { albums.firstOrNull {
        com.local.slidebox.data.screenshots.ScreenshotPolicy.isScreenshotFolder(it.relativePath)
    } }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 20.dp)) {
        val count = 3 + listOfNotNull(camera, shots).size
        val minWidth = (55f * LocalDensity.current.fontScale).dp
        val overflow = minWidth * count > maxWidth
        val width = if (overflow) minWidth else maxWidth / count
        Row(if (overflow) Modifier.horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()) {
            AlbumShortcut("全部照片", SlideIcons.Grid, Modifier.width(width)) { onCollection(PhotoSourceType.ALL, "全部照片") }
            AlbumShortcut("待整理", SlideIcons.Albums, Modifier.width(width)) { onCollection(PhotoSourceType.UNCATEGORIZED, "待整理") }
            AlbumShortcut("最近添加", SlideIcons.Time, Modifier.width(width)) { onCollection(PhotoSourceType.RECENT, "最近添加") }
            camera?.let { AlbumShortcut("相机", SlideIcons.Camera, Modifier.width(width)) { open(it) } }
            shots?.let { AlbumShortcut("截图", SlideIcons.Image, Modifier.width(width)) { open(it) } }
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
    album: AlbumItem, badge: AlbumSyncBadgeInfo?, divider: Boolean, pixels: Int,
    onClick: () -> Unit, onHold: () -> Unit, onSync: () -> Unit
) {
    Box(Modifier.fillMaxWidth().combinedClickable(onLongClickLabel = "相册选项", onLongClick = onHold, onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
            AlbumThumbnail(album, Modifier.size(54.dp), 13.dp, pixels = pixels)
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
private fun GridAlbum(
    album: AlbumItem, label: String, badge: AlbumSyncBadgeInfo?, pixels: Int,
    modifier: Modifier, onSync: () -> Unit
) {
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            AlbumThumbnail(album, Modifier.fillMaxSize(), 13.dp, pixels = pixels)
            if (badge != null) Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                StatusBadge(badge, true, onSync)
            }
        }
        SlideText(label, 12.5, 600, modifier = Modifier.padding(top = 8.dp))
        SlideText("${formatCount(album.photoCount)} 张", 11, color = Ink.TextMuted, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun AlbumShortcut(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
                          modifier: Modifier, open: () -> Unit) {
    Column(modifier.clickable(onClick = open).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(22.dp), Ink.AccentText)
        SlideText(title, 12, 550, modifier = Modifier.padding(top = 6.dp))
    }
}
