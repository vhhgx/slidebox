package com.local.slidebox.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.sync.*
import com.local.slidebox.ui.component.*
import com.local.slidebox.ui.component.LinearColors as Ink
import com.local.slidebox.viewmodel.SyncSettingsUiState
import com.local.slidebox.viewmodel.SyncSettingsViewModel

@Composable
internal fun SyncConfirmationSheet(
    preview: SyncPreview, state: SyncSettingsUiState, vm: SyncSettingsViewModel, details: () -> Unit
) {
    val counts = preview.summary
    val rule = state.selection.singleOrNull()
    val total = remember(preview) { preview.operations.sumOf { if (it.transfer) it.size.coerceAtLeast(0L) else 0L } }
    val effects = remember(preview) {
        val replacements = preview.operations.filter { it.transfer && it.destinationSize != null }
        val remote = replacements.count { it.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE }
        val local = replacements.size - remote
        listOfNotNull(
            "覆盖远端 $remote 个文件".takeIf { remote > 0 },
            "覆盖手机 $local 个文件".takeIf { local > 0 },
            "回收手机 ${counts.localTrash} 个文件".takeIf { counts.localTrash > 0 },
            "回收远端 ${counts.remoteTrash} 个文件".takeIf { counts.remoteTrash > 0 }
        ).joinToString("，")
    }
    val hasChanges = counts.uploads + counts.downloads + counts.localTrash + counts.remoteTrash > 0
    val risk = effects.isNotEmpty() || preview.deletionGuard.requiresConfirmation
    SlideSheet("确认同步", vm::clearSyncPreview, dock = {
        SlideButton("取消", Modifier.weight(1f), primary = false, onClick = vm::clearSyncPreview)
        SlideButton(if (state.isSyncing) "扫描中…" else "开始同步", Modifier.weight(1.5f),
            enabled = hasChanges && !preview.hasBlockingErrors() && !state.isSyncing, danger = risk) {
            vm.syncSelectedTarget(preview.deletionGuard.approval())
        }
    }) {
        Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            IconTile(rule?.kindIcon() ?: SlideIcons.Sync, warm = true)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                SlideText(rule?.displayName ?: "同步 ${state.selection.size} 条规则", 14, 650)
                val route = if (rule != null) {
                    val account = state.accounts.find { it.id == rule.accountId }?.name.orEmpty()
                    "${rule.toDraft().target.shortPath} ${rule.mode.symbol} $account · ${rule.remotePath}"
                } else state.selection.joinToString("、") { it.displayName }
                SlideText(route, 11.5, color = Ink.TextMuted, lines = 3)
            }
        }
        preview.reviewedAlbums.values.singleOrNull()?.takeIf { it.selectedOnly }?.let {
            Hint("仅同步所选 ${it.idsByName.size} 张照片，仍遵循规则的筛选条件。")
        }
        SlideGroup {
            Row(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                listOf("待上传" to counts.uploads, "待下载" to counts.downloads, "已跳过" to counts.skipped)
                    .forEach { (title, count) ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            SlideText(count.toString(), 19, 700, if (count > 0 && title != "已跳过") Ink.AccentText else Ink.TextMain)
                            SlideText(title, 11.5, color = Ink.TextMuted)
                        }
                    }
            }
            SlideDivider()
            Row(Modifier.fillMaxWidth().padding(14.dp, 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                SlideText("预计传输", 12, color = Ink.TextMuted)
                SlideText(bytesLabel(total), 14, 650)
            }
        }
        if (rule?.movesPhotos == true) {
            val identical = preview.operations.count { it.matchingRemoteHash != null }
            val conflicts = preview.skippedFiles.count { it.reason.startsWith("同名冲突") }
            if (identical > 0) SlideNotice("远端已有 $identical 张相同照片，无需重复上传。")
            if (conflicts > 0) SlideNotice("$conflicts 张同名照片内容不同或无法校验，保留双方原件。", true)
            if (counts.localTrash > 0) SlideNotice("再次校验通过后，原图将移入系统相册回收站。")
        }
        if (effects.isNotEmpty()) SlideNotice("本次将$effects。", danger = true)
        if (!hasChanges && !preview.hasBlockingErrors() && rule?.movesPhotos != true) SlideNotice("按当前策略没有待传输文件，可在明细中调整同名文件的处理方式。")
        preview.errors.distinct().forEach { SlideNotice(it, true) }
        preview.warnings.distinct().filterNot { rule?.movesPhotos == true && it.endsWith(SyncRuleHealthChecker.ALBUM_MOVE_WARNING) }.forEach { SlideNotice(it) }
        preview.reviewedAlbums.values.singleOrNull()?.takeIf { it.selectedOnly }?.let {
            Hint("仅同步所选 ${it.idsByName.size} 张照片，仍遵循规则的筛选条件。")
        }
        SlideGroup {
            val hint = when {
                rule?.movesPhotos == true -> "校验不一致时保留双方原件"
                preview.conflictItems.isNotEmpty() -> "${preview.conflictItems.size} 个同名文件，可调整处理方式"
                state.selection.all { it.mode == SyncMode.PHONE_TO_REMOTE_BACKUP } -> "上传后保留手机原文件"
                else -> null
            }
            SlideRow("查看文件明细", hint, SlideIcons.File, enabled = !state.isSyncing, onClick = details)
        }
    }
}
