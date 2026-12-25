package com.local.slidebox.ui.screen

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.local.slidebox.LocalAppContainer
import com.local.slidebox.data.sync.*
import com.local.slidebox.ui.component.*
import com.local.slidebox.ui.component.LinearColors as Ink
import com.local.slidebox.viewmodel.SyncSettingsUiState
import com.local.slidebox.viewmodel.SyncSettingsViewModel
import androidx.compose.animation.core.*
import androidx.compose.ui.draw.drawBehind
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
private fun Rate(live: LiveTransfer) {
    SlideText(if (live.paused) "已暂停" else "${bytesLabel(live.bytesPerSecond)}/s", 10.5, 650, Ink.AccentText,
        Modifier.background(Color(0x1FF97316), CircleShape).padding(7.dp, 2.dp))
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
internal fun LiveCard(live: LiveTransfer, rules: List<SyncRule>, work: SyncWorkspace, vm: SyncSettingsViewModel) {
    val cur = live.current ?: live.items.lastOrNull() ?: return
    val rule = rules.firstOrNull { it.id == cur.ruleId }
    val name = rule?.displayName ?: cur.targetName
    val finishing = live.finished.size == live.items.size
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).warmSurface(elevation = 3.dp).padding(13.dp,12.dp,13.dp,11.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Row(Modifier.weight(1f), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                LiveDot(live.paused)
                SlideText(name, 13, 650, modifier = Modifier.weight(1f, false))
                if (!finishing) Rate(live)
            }
            if (!finishing) SlideAction(if (live.paused) SlideIcons.Play else SlideIcons.Pause, if (live.paused) "继续" else "暂停",
                size = 26.dp, iconSize = 14.dp) { vm.pauseSync(!live.paused) }
            SlideAction(SlideIcons.X, "停止同步", size = 26.dp, iconSize = 14.dp, onClick = vm::cancelSync)
        }
        Row(Modifier.fillMaxWidth().padding(top = 7.dp, bottom = 5.dp), Arrangement.spacedBy(6.dp)) {
            SlideText(when {
                finishing && rule?.mode == SyncMode.PHONE_TO_REMOTE_MOVE && rule.targetType == SyncTargetType.ALBUM ->
                    "正在检查可申请回收的原图"
                finishing -> "正在核对传输结果"
                live.paused -> "已暂停传输"
                else -> "正在同步至 ${cur.targetLabel}"
            }, 11, color = Ink.TextMuted,
                modifier = Modifier.weight(1f))
            SlideText("${live.finished.size}/${live.items.size} · ${live.percent}%", 11, 650, Ink.AccentText)
        }
        MonitorTrack(live.percent, true)
        Column(Modifier.fillMaxWidth().padding(top = 9.dp).slideSurface(12.dp).clickable(role = Role.Button) { work.push(Panel.LIVE) }
            .padding(10.dp, 8.dp), Arrangement.spacedBy(7.dp)) {
            if (cur.id !in live.finished) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Icon(fileIcon(cur.displayName), null, Modifier.size(14.dp), Ink.AccentText)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                        SlideText(cur.displayName, 11.5, 600)
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                            SlideText("${bytesLabel(live.activeBytes[cur.id] ?: 0)} / ${bytesLabel(cur.size)}", 10.5, color = Ink.TextPlaceholder)
                            SlideText("${live.percentOf(cur)}%", 10.5, color = Ink.TextPlaceholder)
                        }
                        key(cur.id) { MonitorTrack(live.percentOf(cur)) }
                    }
                }
                SlideDivider()
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                val queued = live.items.size - live.finished.size - live.activeBytes.size
                val failed = live.finished.values.count { it == SyncOperationStatus.FAILED }
                val stats = buildList {
                    add("已处理 ${live.finished.size} 项")
                    if (live.activeBytes.isNotEmpty()) add("${live.activeBytes.size} 项传输中")
                    if (failed > 0) add("失败 $failed 项") else if (queued > 0) add("排队 $queued 项")
                }
                SlideText(stats.joinToString(" · "), 11, color = if (failed > 0) Warning else Ink.TextMuted,
                    modifier = Modifier.weight(1f), lines = 2)
                SlideText("查看队列 ›", 11.5, 600, Ink.AccentText)
            }
        }
    }
}

@Composable
internal fun LiveQueueSheet(live: LiveTransfer, work: SyncWorkspace, vm: SyncSettingsViewModel) {
    val cur = live.current ?: live.items.lastOrNull() ?: return
    val state by vm.uiState.collectAsState()
    val rule = state.rules.firstOrNull { it.id == cur.ruleId }
    SlideSheet("实时同步队列", work::close, scrollable = false, dock = {
        SlideButton("停止同步", primary = false) { vm.cancelSync(); work.close() }
        SlideButton(if (live.paused) "继续同步" else "暂停同步", Modifier.weight(1f),
            icon = if (live.paused) SlideIcons.Play else SlideIcons.Pause) { vm.pauseSync(!live.paused) }
    }) {
        Column(Modifier.fillMaxWidth().warmSurface(20.dp, elevation = 3.dp).padding(12.dp, 10.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SlideText(rule?.displayName ?: cur.targetName, 13.5, 700)
                    SlideText(cur.targetLabel, 10.5, color = Ink.TextMuted)
                }
                Rate(live)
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
                val done = status == SyncOperationStatus.SUCCESS
                val color = when { active -> Ink.AccentText; done -> Success; status == null -> Ink.TextPlaceholder; else -> Warning }
                val percent = live.percentOf(file)
                Row(Modifier.fillMaxWidth().background(if (active) Color(0xFFFFF7ED) else Color.Transparent)
                    .padding(10.dp,7.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(20.dp).background(color.copy(.10f), RoundedCornerShape(6.dp)), Alignment.Center) {
                        Icon(if (done) SlideIcons.Check else fileIcon(file.displayName), null, Modifier.size(13.dp), color)
                    }
                    Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            SlideText(file.displayName, 12, if (done) 400 else 600, if (done) Ink.SoftInk else Ink.TextMain,
                                Modifier.weight(1f, false))
                            SlideText((if (active) "${bytesLabel(live.activeBytes.getValue(file.id))}/" else "") + bytesLabel(file.size),
                                10.5, color = Ink.TextPlaceholder)
                        }
                        if (active) MonitorTrack(percent)
                    }
                    SlideText(when {
                        done -> "完成"
                        status == SyncOperationStatus.CANCELLED -> "取消"
                        status == SyncOperationStatus.SKIPPED -> "跳过"
                        status != null -> "失败"
                        active -> "$percent%"
                        else -> "等待"
                    }, 10.5, 650, color)
                }
                if (file.id != live.items.last().id) SlideDivider()
            }
        }
    }
}
