package com.local.slidebox.ui.screen

import android.app.Activity
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.local.slidebox.LocalAppContainer
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.data.sync.formatBytes
import com.local.slidebox.ui.component.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import com.local.slidebox.viewmodel.AlbumViewerViewModel
import com.local.slidebox.util.PermissionHelper
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumViewerScreen(albumId: String, title: String, onBack: () -> Unit, onSort: () -> Unit, onSortSelection: (List<PhotoItem>) -> Unit,
                      onSyncSelection: (List<PhotoItem>) -> Unit) {
    val app = LocalAppContainer.current
    val vm = androidx.lifecycle.viewmodel.compose.viewModel {
        AlbumViewerViewModel(albumId, app.mediaRepository, app.albumRepository)
    }
    val grid = rememberLazyGridState()
    var index by rememberSaveable { mutableIntStateOf(-1) }
    val snackbar = remember { SnackbarHostState() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.permissionResult(it.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(vm.pendingIntent) {
        val request = vm.pendingIntent ?: return@LaunchedEffect
        vm.requestLaunched()
        try {
            launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
        } catch (_: Exception) {
            vm.permissionResult(false)
        }
    }
    LaunchedEffect(Unit) { if (index < 0 || vm.photos.isEmpty()) vm.refresh() }
    LaunchedEffect(vm.message) {
        val text = vm.message ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        vm.message = null
    }
    // Observe the paging boundary instead of restarting the effect for every new row.
    val nearEnd by remember(grid, vm) {
        derivedStateOf {
            val count = vm.photos.size
            count > 0 && !vm.endReached && vm.loadError == null &&
                maxOf(index, grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= count - 16
        }
    }
    LaunchedEffect(nearEnd, vm.photos.size, vm.busy) {
        if (nearEnd && !vm.busy) vm.loadMore()
    }
    LaunchedEffect(vm.photos.size) { if (vm.photos.isEmpty()) index = -1 }
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().linearGridBackground().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(18.dp, 8.dp, 18.dp, 14.dp),
                Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (vm.selecting) {
                    TextButton(enabled = !vm.busy, onClick = vm::clearSelection) { SlideText("取消") }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        SlideText("已选择 ${vm.selected.size} 张", 14, 650)
                        val bytes = remember(vm.selected, vm.photos) { vm.photos.sumOf { if (it.id in vm.selected) it.size else 0L } }
                        SlideText(bytesLabel(bytes), 11, color = LinearColors.TextMuted)
                    }
                    val all = vm.endReached && vm.selected.size == vm.photos.size
                    TextButton(enabled = !vm.busy, onClick = { if (all) vm.selected = emptySet() else vm.selectAll() }) {
                        SlideText(if (all) "全不选" else "全选")
                    }
                } else {
                    SlideAction(SlideIcons.Back, "返回") { if (!vm.busy) onBack() }
                    SlideText(title, 17, 650, modifier = Modifier.weight(1f))
                    TextButton(enabled = !vm.busy && vm.photos.isNotEmpty(), onClick = { vm.selecting = true }) { SlideText("选择") }
                }
            }
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f).dragSelection(grid, vm), state = grid,
                contentPadding = PaddingValues(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(vm.photos, key = { _, photo -> photo.id }) { i, photo ->
                    val checked = photo.id in vm.selected
                    Box(Modifier.aspectRatio(1f).clickable(enabled = !vm.busy) {
                        if (!vm.dragging) { if (vm.selecting) vm.toggle(photo.id) else index = i }
                    }) {
                        PhotoThumbnail(photo.uri, photo.displayName, Modifier.fillMaxSize().padding(if (checked) 5.dp else 0.dp)
                            .clip(RoundedCornerShape(5.dp)).background(LinearColors.Divider), 480, photo.dateModified)
                        if (vm.selecting) {
                            Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(23.dp)
                                .background(if (checked) LinearColors.Accent else Color.Black.copy(alpha = .25f), CircleShape)
                                .then(Modifier.border(1.5.dp, Color.White, CircleShape)), contentAlignment = Alignment.Center) {
                                if (checked) Icon(SlideIcons.Check, "已选中", Modifier.size(16.dp), Color.White)
                            }
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        when {
                            vm.loading -> CircularProgressIndicator()
                            vm.loadError != null -> TextButton(onClick = { vm.loadMore() }) { Text("${vm.loadError}，重试") }
                            vm.photos.isEmpty() -> Text("这个相册还没有照片", color = LinearColors.TextMuted)
                            vm.endReached -> Text("${vm.photos.size} 张照片", color = LinearColors.TextMuted)
                        }
                    }
                }
            }
            SelectionBar(vm, onSort, sortSelected = {
                val choice = vm.photos.filter { it.id in vm.selected }
                vm.clearSelection()
                onSortSelection(choice)
            }, syncSelected = {
                val choice = vm.photos.filter { it.id in vm.selected }
                if (choice.map { it.relativePath }.distinct().size != 1 || choice.firstOrNull()?.relativePath == null) {
                    vm.message = "请先选择同一个相册中的照片"
                } else onSyncSelection(choice)
            })
        }
        if (index >= 0 && vm.photos.isNotEmpty()) {
            val close = {
                val position = index.coerceIn(0, vm.photos.lastIndex)
                index = -1
                scope.launch { if (grid.layoutInfo.visibleItemsInfo.none { it.index == position }) grid.scrollToItem(position) }
                Unit
            }
            BackHandler { if (!vm.busy) close() }
            PhotoPagerScreen(vm, index.coerceAtMost(vm.photos.lastIndex), { index = it }, close)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhotoPagerScreen(vm: AlbumViewerViewModel, initial: Int, onPage: (Int) -> Unit, close: () -> Unit) {
    val pager = rememberPagerState(initialPage = initial) { vm.photos.size }
    val photo = vm.photos.getOrNull(pager.currentPage) ?: vm.photos.last()
    val context = LocalContext.current
    var chrome by remember { mutableStateOf(true) }
    var detail by rememberSaveable { mutableStateOf(false) }
    var move by remember(photo.id) { mutableStateOf(false) }
    var deleting by remember(photo.id) { mutableStateOf(false) }
    LaunchedEffect(pager.currentPage) { onPage(pager.currentPage) }
    LightSystemBarsEffect(light = false, lightNavigation = detail)
    BackHandler(detail) { detail = false }
    Column(Modifier.fillMaxSize().background(Color(0xFF0A0A0C))) {
        if (chrome || detail) {
            Row(Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color(0xB8000000), Color.Transparent)))
                .statusBarsPadding().padding(16.dp, 8.dp, 16.dp, if (detail) 24.dp else 10.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon(SlideIcons.BackPhoto, "返回", Modifier.size(20.dp).clickable(enabled = !vm.busy) {
                    if (detail) detail = false else close()
                }, tint = Color.White)
                SlideText(photo.displayName, 14, 600, Color.White, Modifier.weight(1f))
                SlideText("${pager.currentPage + 1} / ${maxOf(vm.totalCount, vm.photos.size)}",
                    12, 500, Color.White.copy(alpha = .76f))
            }
        }
        HorizontalPager(state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth().then(if (detail)
                Modifier.padding(24.dp, 12.dp, 24.dp, 18.dp).clip(RoundedCornerShape(16.dp)) else Modifier),
            key = { vm.photos[it].id }, userScrollEnabled = !vm.busy) { page ->
            ZoomablePhoto(vm.photos[page], page == pager.currentPage, detail,
                onTap = { if (detail) detail = false else chrome = !chrome },
                onUp = { detail = true; chrome = true }, onDown = { if (detail) detail = false else if (!vm.busy) close() })
        }
        if (detail) {
            PhotoInformation(photo) { detail = false }
        } else if (chrome) {
            Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.66f))
                .navigationBarsPadding().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("上滑查看详情 · 下滑返回", fontSize = 12.sp, color = Color.LightGray)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = context.contentResolver.getType(photo.uri) ?: "image/*"
                            putExtra(Intent.EXTRA_STREAM, photo.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { context.startActivity(Intent.createChooser(intent, "分享照片")) }
                            .onFailure { vm.message = "无法分享照片" }
                    }) { Icon(Icons.Rounded.Share, "分享照片", tint = Color.White) }
                    IconButton(onClick = { detail = true }) { Icon(Icons.Rounded.Info, "照片详细信息", tint = Color.White) }
                    IconButton(enabled = !vm.busy, onClick = { vm.loadDestinations(); move = true }) {
                        Icon(Icons.AutoMirrored.Rounded.DriveFileMove, "移到其他相册", tint = Color.White)
                    }
                    IconButton(enabled = !vm.busy, onClick = {
                        if (PermissionHelper.confirmTrashInApp(context)) deleting = true
                        else vm.trash(photo)
                    }) {
                        Icon(Icons.Rounded.Delete, "删除照片", tint = Color.White)
                    }
                }
            }
        }
    }
    if (move) AlbumDestinationSheet(vm.destinations, { move = false }) {
        move = false
        vm.move(photo, it)
    }
    if (deleting) {
        val action = if (Build.VERSION.SDK_INT >= 30) "移入回收站" else "永久删除"
        SlideSheet(if (Build.VERSION.SDK_INT >= 30) "移入回收站？" else "永久删除照片？", { deleting = false }, dock = {
            SlideButton("取消", primary = false) { deleting = false }
            SlideButton(action, Modifier.weight(1f), danger = true) { deleting = false; vm.trash(photo) }
        }) {
            SlideNotice("将「${photo.displayName}」$action。", danger = true)
            Hint(if (Build.VERSION.SDK_INT >= 30) "可在系统相册的回收站中恢复。" else "删除后无法恢复。")
        }
    }
}

@Composable
private fun ZoomablePhoto(photo: PhotoItem, active: Boolean, detail: Boolean, onTap: () -> Unit, onUp: () -> Unit, onDown: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(active) { if (!active) { scale = 1f; offset = Offset.Zero } }
    val tap by rememberUpdatedState(onTap)
    val up by rememberUpdatedState(onUp)
    val down by rememberUpdatedState(onDown)
    PhotoViewer(photo, drawBackground = false, cornerRadius = if (detail) 16.dp else 0.dp, modifier = Modifier.fillMaxSize()
        .pointerInput(photo.id) {
            detectTapGestures(onTap = { tap() }, onDoubleTap = {
                scale = if (scale > 1f) 1f else 2.5f
                offset = Offset.Zero
            })
        }
        .pointerInput(photo.id) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var drag = Offset.Zero
                var transforming = scale > 1f
                var vertical = false
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } > 1) transforming = true
                    val pan = event.calculatePan()
                    drag += pan
                    if (transforming) {
                        scale = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                        val dx = size.width * (scale - 1) / 2
                        val dy = size.height * (scale - 1) / 2
                        offset = Offset((offset.x + pan.x).coerceIn(-dx, dx), (offset.y + pan.y).coerceIn(-dy, dy))
                    } else if (!vertical && drag.getDistance() > viewConfiguration.touchSlop) {
                        if (kotlin.math.abs(drag.x) > kotlin.math.abs(drag.y)) return@awaitEachGesture
                        vertical = true
                    }
                    if (vertical || transforming && (drag.getDistance() > viewConfiguration.touchSlop || event.changes.size > 1)) {
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
                if (vertical && !transforming) {
                    if (drag.y > 80.dp.toPx()) down()
                    if (drag.y < -80.dp.toPx()) up()
                }
            }
        }
        .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y })
}
