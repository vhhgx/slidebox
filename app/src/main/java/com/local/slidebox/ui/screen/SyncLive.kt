package com.local.slidebox.ui.screen

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.sync.*
import com.local.slidebox.ui.component.*
import com.local.slidebox.ui.component.LinearColors as Ink
import com.local.slidebox.viewmodel.SyncSettingsViewModel
import androidx.compose.animation.core.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import java.util.Locale

internal fun fileIcon(file: String) = when (FileKind.of(file)) {
    FileKind.IMAGE -> SlideIcons.Image
    FileKind.VIDEO -> SlideIcons.Video
    FileKind.DOCUMENT -> SlideIcons.Doc
    FileKind.OTHER -> SlideIcons.File
}

internal fun bytesLabel(bytes: Long) = when {
    bytes < 0 -> "—"
    bytes < 1024 -> "$bytes B"
    bytes < 1_048_576 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
    bytes < 1_073_741_824 -> String.format(Locale.ROOT, "%.1f MB", bytes / 1_048_576.0)
    else -> String.format(Locale.ROOT, "%.2f GB", bytes / 1_073_741_824.0)
}

@Composable
private fun MonitorTrack(percent: Int, large: Boolean = false) {
    val progress by animateFloatAsState(percent / 100f, tween(250), label = "同步进度")
    Box(Modifier.fillMaxWidth().height(if (large) 5.dp else 3.dp)
        .background(if (large) Color(0x26F97316) else Color(0x12171717), CircleShape)) {
        Spacer(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f))
            .background(Brush.horizontalGradient(listOf(Color(0xFFFB923C), Ink.Accent)), CircleShape))
    }
}

private fun LiveTransfer.percentOf(file: SyncOperation): Int =
    ((activeBytes[file.id] ?: 0L) * 100.0 / file.size.coerceAtLeast(1)).toInt().coerceIn(0, 100)

private val SyncOperation.targetLabel get() = when (type) {
    SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> "手机 · $targetName"
    else -> "${accountName.orEmpty()} · ${destinationPath?.substringBeforeLast('/', "")?.ifBlank { "/" } ?: "/"}"
}

@Composable
private fun transferClock(): Long {
    val now by produceState(System.nanoTime()) {
        while (true) {
            kotlinx.coroutines.delay(500)
            value = System.nanoTime()
        }
    }
    return now
}

private fun durationLabel(seconds: Long) = when {
    seconds >= 3600 -> "${seconds / 3600} 小时 ${seconds / 60 % 60} 分"
    seconds >= 60 -> "${seconds / 60} 分 ${seconds % 60} 秒"
    else -> "$seconds 秒"
}

@Composable
private fun Rate(live: LiveTransfer, now: Long) {
    val label = when {
        live.finishing -> "正在收尾"
        live.paused -> "已暂停"
        else -> "${bytesLabel(live.speedAt(now))}/s"
    }
    SlideText(label, 11.5, 650, Ink.AccentText,
        Modifier.background(Color(0x1FF97316), CircleShape).padding(7.dp, 2.dp))
}

@Composable
private fun TransferRow(live: LiveTransfer, file: SyncOperation, now: Long) {
    val percent = live.percentOf(file)
    val down = file.type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL
    val rate = live.fileRates[file.id]?.at(now) ?: 0L
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (file.previewUri != null) SyncThumbnail(file.previewUri, file.displayName)
        else Icon(fileIcon(file.displayName), null, Modifier.size(26.dp), Ink.TextMuted)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (down) SlideIcons.Down else SlideIcons.Up, file.type.displayLabel(), Modifier.size(15.dp), Ink.AccentText)
                SlideText(file.displayName, 12, 550, modifier = Modifier.weight(1f).padding(start = 4.dp))
            }
            if (percent < 100) MonitorTrack(percent)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SlideText("${bytesLabel(live.activeBytes[file.id] ?: 0)} / ${bytesLabel(file.size)}", 11,
                    color = Ink.TextMuted, modifier = Modifier.weight(1f))
                val label = when {
                    live.paused -> "已暂停"
                    percent == 100 -> "传输完成 · 处理中"
                    else -> "$percent% · ${bytesLabel(rate)}/s"
                }
                SlideText(label, 11, 600, Ink.AccentText)
            }
        }
    }
}

@Composable
internal fun SyncThumbnail(uri: String, name: String) {
    var open by remember(uri) { mutableStateOf(false) }
    val media = remember(uri) { android.net.Uri.parse(uri) }
    PhotoThumbnail(media, name, Modifier.size(48.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
        .background(Ink.Background).clickable { open = true }, 160)
    if (open) androidx.compose.ui.window.Dialog(onDismissRequest = { open = false }) {
        coil.compose.AsyncImage(media, name, Modifier.fillMaxWidth().heightIn(max = 540.dp).clickable { open = false })
    }
}

@Composable
private fun LiveDot(paused: Boolean) {
    val beat = if (!paused) rememberInfiniteTransition(label = "传输中").animateFloat(2f, 5f,
        infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "脉冲") else null
    Spacer(Modifier.size(8.dp).drawBehind {
        val c = if (paused) Color(0xFFA1A1AA) else Ink.Accent
        val pad = beat?.value ?: 3f
        drawCircle(c.copy(alpha = .32f - pad * .05f), size.width / 2 + pad.dp.toPx())
        drawCircle(c)
    })
}

@Composable
internal fun LiveCard(live: LiveTransfer, work: SyncWorkspace, vm: SyncSettingsViewModel) {
    val name = "正在同步"
    val finishing = live.finishing
    val now = transferClock()
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).clickable { work.push(Panel.LIVE) }.padding(4.dp, 6.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                LiveDot(live.paused)
                SlideText(name, 13, 650, modifier = Modifier.weight(1f, false))
                Rate(live, now)
            }
            if (!finishing) SlideAction(if (live.paused) SlideIcons.Play else SlideIcons.Pause, if (live.paused) "继续" else "暂停",
                size = 26.dp, iconSize = 14.dp) { vm.pauseSync(!live.paused) }
            SlideAction(SlideIcons.X, "停止同步", size = 26.dp, iconSize = 14.dp, onClick = vm::cancelSync)
        }
        val eta = live.remainingSeconds(now)
        Row(Modifier.fillMaxWidth().padding(top = 7.dp, bottom = 6.dp), Arrangement.spacedBy(6.dp)) {
            SlideText("总进度  ${bytesLabel(live.completedBytes)} / ${bytesLabel(live.totalBytes)}",
                12, 600, modifier = Modifier.weight(1f))
            SlideText("${live.percent}%", 12, 700, Ink.AccentText)
        }
        MonitorTrack(live.percent, true)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(6.dp)) {
            SlideText("已处理 ${live.finished.size} / ${live.items.size} 个文件", 11, color = Ink.TextMuted,
                modifier = Modifier.weight(1f))
            if (eta != null) SlideText("剩余约 ${durationLabel(eta)}", 11, color = Ink.TextMuted)
        }
    }
}

@Composable
internal fun RuleTransfers(ruleId: String, live: LiveTransfer, work: SyncWorkspace) {
    val files = remember(ruleId, live.items) { live.items.filter { it.ruleId == ruleId } }
    val now = transferClock()
    val active = live.activeFiles.filter { it.ruleId == ruleId }
    val total = remember(files) { files.sumOf { it.size.coerceAtLeast(0) } }
    val completed = remember(files, live.finished) { files.filter { it.id in live.finished } }
    val done = remember(completed) { completed.sumOf { if (live.finished[it.id] == SyncOperationStatus.SUCCESS) it.size else 0L } }
    val sent = done + active.sumOf { live.activeBytes[it.id] ?: 0L }
    val percent = (100.0 * sent / total.coerceAtLeast(1)).toInt().coerceIn(0, 100)
    val speed = if (files.size == live.items.size) live.speedAt(now) else active.sumOf { live.fileRates[it.id]?.at(now) ?: 0L }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(9.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            SlideText("${completed.size} / ${files.size} 个文件 · $percent%", 12.5, 600)
            SlideText(if (live.paused) "已暂停" else "${bytesLabel(speed)}/s", 12.5, 650, Ink.AccentText)
        }
        MonitorTrack(percent, true)
        for (file in active.take(3)) key(file.id) { TransferRow(live, file, now) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            val queued = (files.size - completed.size - active.size).coerceAtLeast(0)
            SlideText("传输 ${active.size} · 排队 $queued", 11.5, color = Ink.TextMuted)
            TextLink("查看队列 ›") { work.push(Panel.LIVE) }
        }
    }
}

@Composable
internal fun LiveQueueSheet(live: LiveTransfer, work: SyncWorkspace, vm: SyncSettingsViewModel) {
    val cur = live.current ?: live.items.lastOrNull() ?: return
    val now = transferClock()
    val state by vm.uiState.collectAsState()
    val rule = state.rules.firstOrNull { it.id == cur.ruleId }
    SlideSheet("实时同步队列", work::close, scrollable = false, dock = {
        SlideButton("停止同步", primary = false) { vm.cancelSync(); work.close() }
        if (!live.finishing) SlideButton(if (live.paused) "继续同步" else "暂停同步", Modifier.weight(1f),
            icon = if (live.paused) SlideIcons.Play else SlideIcons.Pause) { vm.pauseSync(!live.paused) }
    }) {
        Column(Modifier.fillMaxWidth().warmSurface(20.dp, elevation = 3.dp).padding(12.dp, 10.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SlideText(rule?.displayName ?: cur.targetName, 13.5, 700)
                    SlideText(cur.targetLabel, 10.5, color = Ink.TextMuted)
                }
                Rate(live, now)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(6.dp)) {
                SlideText("总进度 ${live.finished.size}/${live.items.size} 项 · ${bytesLabel(live.completedBytes)} / ${bytesLabel(live.totalBytes)}",
                    11, color = Ink.TextMuted, modifier = Modifier.weight(1f))
                SlideText("${live.percent}%", 11, 650, Ink.AccentText)
            }
            MonitorTrack(live.percent, true)
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.SpaceBetween) {
            SlideLabel("文件传输明细")
            SlideLabel("${live.activeBytes.size} 传输中 · ${live.finished.size} 已处理")
        }
        LazyColumn(Modifier.weight(1f, false).fillMaxWidth().slideSurface(12.dp, Ink.Background)) {
            items(live.items, key = { it.id }) { file ->
                val status = live.finished[file.id]
                val active = file.id in live.activeBytes
                if (active) {
                    Box(Modifier.fillMaxWidth().background(Color(0xFFFFF7ED)).padding(10.dp, 8.dp)) {
                        TransferRow(live, file, now)
                    }
                } else {
                    val done = status == SyncOperationStatus.SUCCESS
                    val color = when { done -> Success; status == null -> Ink.TextPlaceholder; else -> Warning }
                    Row(Modifier.fillMaxWidth().padding(10.dp, 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        if (file.previewUri != null) SyncThumbnail(file.previewUri, file.displayName)
                        else Icon(if (done) SlideIcons.Check else fileIcon(file.displayName), null, Modifier.size(14.dp), color)
                        SlideText(file.displayName, 12, if (done) 400 else 600, if (done) Ink.SoftInk else Ink.TextMain,
                            Modifier.weight(1f))
                        SlideText(bytesLabel(file.size), 10.5, color = Ink.TextPlaceholder)
                        SlideText(when (status) {
                            SyncOperationStatus.SUCCESS -> "完成"
                            SyncOperationStatus.CANCELLED -> "取消"
                            SyncOperationStatus.SKIPPED -> "跳过"
                            null -> "等待"
                            else -> "失败"
                        }, 10.5, 650, color)
                    }
                }
                if (file.id != live.items.last().id) SlideDivider()
            }
        }
    }
}
