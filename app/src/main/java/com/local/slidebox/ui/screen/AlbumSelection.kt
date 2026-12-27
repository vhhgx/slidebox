package com.local.slidebox.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.dp
import com.local.slidebox.ui.component.*
import com.local.slidebox.viewmodel.AlbumViewerViewModel
import kotlinx.coroutines.*

internal fun rangeSelection(original: Set<Long>, ids: List<Long>, start: Int, end: Int): Set<Long> {
    if (start !in ids.indices || end !in ids.indices) return original
    val range = ids.subList(minOf(start, end), maxOf(start, end) + 1)
    return if (ids[start] in original) original - range.toHashSet() else original + range
}

@Composable
internal fun Modifier.dragSelection(grid: LazyGridState, vm: AlbumViewerViewModel): Modifier {
    val haptic = LocalHapticFeedback.current
    return pointerInput(grid, vm.busy) {
        if (vm.busy) return@pointerInput
        coroutineScope {
            var scroller: Job? = null
            var pointer = Offset.Zero
            var start = -1
            var end = -1
            var original = emptySet<Long>()
            var rows = vm.photos
            var ids = emptyList<Long>()
            fun index(point: Offset): Int {
                val inset = 5.dp.toPx()
                val x = point.x.coerceIn(inset, maxOf(inset, size.width - inset))
                val y = point.y.coerceIn(inset, maxOf(inset, size.height - inset))
                return grid.layoutInfo.visibleItemsInfo.firstOrNull {
                    it.index < vm.photos.size && x >= it.offset.x && x < it.offset.x + it.size.width &&
                        y >= it.offset.y && y < it.offset.y + it.size.height
                }?.index ?: -1
            }
            fun update() {
                val next = index(pointer)
                if (next < 0 || next == end || start < 0) return
                if (rows !== vm.photos) { rows = vm.photos; ids = rows.map { it.id } }
                end = next
                vm.selected = rangeSelection(original, ids, start, end)
            }
            val edge = 52.dp.toPx()
            val step = 12.dp.toPx()
            detectDragGesturesAfterLongPress(
                onDragStart = { point ->
                    start = index(point)
                    if (start >= 0) {
                        pointer = point
                        original = vm.selected
                        end = -1
                        rows = vm.photos
                        ids = rows.map { it.id }
                        vm.dragging = true
                        vm.selecting = true
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        update()
                        scroller = launch {
                            while (isActive) {
                                val delta = when {
                                    pointer.y < edge -> (pointer.y - edge) / edge
                                    pointer.y > size.height - edge -> (pointer.y - size.height + edge) / edge
                                    else -> 0f
                                }
                                if (delta != 0f) {
                                    grid.scrollBy(delta.coerceIn(-1f, 1f) * step)
                                    pointer = pointer.copy(y = pointer.y.coerceIn(1f, (size.height - 1).toFloat()))
                                    update()
                                }
                                delay(16)
                            }
                        }
                    }
                },
                onDragEnd = { vm.dragging = false; scroller?.cancel() },
                onDragCancel = { vm.dragging = false; scroller?.cancel() },
                onDrag = { change, _ -> pointer = change.position; update() }
            )
        }
    }
}

@Composable
internal fun SelectionBar(vm: AlbumViewerViewModel, onSort: () -> Unit, sortSelected: () -> Unit, syncSelected: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var sheet by remember { mutableStateOf("") }
    var copy by remember { mutableStateOf(false) }
    BackHandler(vm.selecting || vm.busy) { if (!vm.busy) vm.clearSelection() }
    if (vm.busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        SlideText(vm.progress.ifEmpty { "处理中…" }, modifier = Modifier.padding(16.dp))
    } else if (!vm.selecting) {
        Box(Modifier.padding(12.dp)) {
            SlideButton("滑动整理", Modifier.fillMaxWidth(), enabled = vm.photos.isNotEmpty(), icon = SlideIcons.Albums, onClick = onSort)
        }
    } else {
        Row(Modifier.fillMaxWidth().background(Color.White), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf("分享", "移动", "删除", "更多").forEach { label ->
                TextButton(enabled = vm.selected.isNotEmpty() || label == "更多", onClick = {
                    when (label) {
                        "分享" -> {
                            val uris = ArrayList(vm.photos.filter { it.id in vm.selected }.map { it.uri })
                            val intent = android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).apply {
                                type = "image/*"
                                putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris)
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(android.content.Intent.createChooser(intent, "分享照片")) }
                                .onFailure { vm.message = "无法分享，请减少选择数量后重试" }
                        }
                        "移动" -> { copy = false; vm.loadDestinations(); sheet = "目标" }
                        else -> sheet = label
                    }
                }) { SlideText(label, 14, 600, if (label == "删除") Color(0xffc53030) else LinearColors.AccentText) }
            }
        }
    }
    val close = { sheet = "" }
    when (sheet) {
        "更多" -> SlideSheet("批量操作", close) {
            SlideRow("反选整个相册") { close(); vm.selectAll(invert = true) }
            SlideRow("复制到相册", enabled = vm.selected.isNotEmpty()) { copy = true; vm.loadDestinations(); sheet = "目标" }
            SlideRow("仅同步所选照片", enabled = vm.selected.isNotEmpty()) { close(); syncSelected() }
            SlideRow("滑动整理所选照片", enabled = vm.selected.isNotEmpty()) { close(); sortSelected() }
        }
        "目标" -> AlbumDestinationSheet(vm.destinations, close, onNew = { sheet = "新建" }) { close(); vm.batch(it, copy) }
        "新建" -> CreateAlbumDialog(vm.destinations, close) { vm.newDestination(it, copy) }
        "删除" -> {
            val action = if (android.os.Build.VERSION.SDK_INT >= 30) "移入系统回收站" else "永久删除（无法恢复）"
            SlideSheet("删除所选照片？", close, dock = {
                SlideButton("取消", primary = false, onClick = close)
                SlideButton("确认删除", Modifier.weight(1f), danger = true) { close(); vm.batch(null) }
            }) { SlideNotice("将 ${vm.selected.size} 张照片$action", true) }
        }
    }
}
