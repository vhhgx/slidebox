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
import com.local.slidebox.data.db.toLogDetailEntity
import com.local.slidebox.ui.component.*
import com.local.slidebox.ui.component.LinearColors as Ink
import com.local.slidebox.viewmodel.SyncSettingsUiState
import com.local.slidebox.viewmodel.SyncSettingsViewModel
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class PreviewGroup(val title: String) {
    ALL("全部"), CONFLICT("冲突"), UP("上传"), DOWN("下载"), TRASH("回收"), SKIP("跳过")
}

internal data class PreviewEntry(
    val name: String, val size: Long, val note: String, val group: PreviewGroup, val ruleId: String,
    val conflict: SyncConflictItem? = null, val risky: Boolean = false, val destination: String? = null
)

/** A conflict marker is interactive metadata, never an extra transfer. */
internal fun SyncPreview.entries(rules: List<SyncRule>): List<PreviewEntry> {
    val byId = rules.associateBy { it.id }
    val conflicts = conflictItems.associateByTo(linkedMapOf()) { it.selectionKey }
    val entries = ArrayList<PreviewEntry>(operations.size + skippedFiles.size)
    operations.forEach { op ->
        val group = when (op.type) {
            SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> PreviewGroup.UP
            SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> PreviewGroup.DOWN
            SyncOperationType.TRASH_REMOTE, SyncOperationType.TRASH_LOCAL -> PreviewGroup.TRASH
            else -> return@forEach
        }
        val rule = byId[op.ruleId]
        val source = op.sourcePath ?: op.displayName
        val relative = if (group == PreviewGroup.DOWN) source.removePrefix(rule?.remotePath.orEmpty().trimEnd('/') + "/") else source
        val conflict = if (group == PreviewGroup.TRASH) null else {
            val key = op.conflictPath ?: relative
            conflicts.remove(SyncConflictSelection.key(op.ruleId, key))
        }
        val replace = op.destinationSize != null
        val target = if (group == PreviewGroup.DOWN) {
            "${rule?.toDraft()?.target?.shortPath.orEmpty().trimEnd('/')}/${op.destinationPath.orEmpty().trimStart('/')}"
        } else op.destinationPath
        val note = when {
            op.type == SyncOperationType.TRASH_REMOTE -> "回收远端文件 · $source"
            op.type == SyncOperationType.TRASH_LOCAL -> "回收手机文件 · $source"
            replace -> if (group == PreviewGroup.UP) "覆盖远端同名文件" else "覆盖手机同名文件"
            else -> (conflict?.let { "${it.policy.title} · " } ?: "→ ") +
                (if (target?.substringAfterLast('/') == op.displayName) target.substringBeforeLast('/') + "/" else target.orEmpty())
        }
        entries += PreviewEntry(op.displayName, op.size, note, group, op.ruleId, conflict,
            group == PreviewGroup.TRASH || replace, target ?: source)
    }
    skippedFiles.forEach { skip ->
        val conflict = conflicts.remove(SyncConflictSelection.key(skip.ruleId, skip.path))
        entries += PreviewEntry(skip.path, skip.size, skip.reason, PreviewGroup.SKIP, skip.ruleId, conflict)
    }
    conflicts.values.forEach { conflict ->
        entries += PreviewEntry(conflict.displayName, -1, "同名冲突 · ${conflict.policy.title}", PreviewGroup.SKIP,
            conflict.ruleId, conflict)
    }
    return entries.sortedBy { it.conflict == null }
}

/** Only collapse a 1:1 photo move. Overwrites, mixed rules or unmatched trash stay explicit. */
internal fun SyncPreview.reviewedPhotoMoves(rules: List<SyncRule>): List<SyncOperation>? {
    val rule = rules.singleOrNull() ?: return null
    if (rule.targetType != SyncTargetType.ALBUM || rule.mode != SyncMode.PHONE_TO_REMOTE_MOVE ||
        hasBlockingErrors() || rule.id !in reviewedAlbums) return null
    val uploads = mutableListOf<SyncOperation>()
    val trash = mutableMapOf<String, SyncOperation>()
    for (op in operations) {
        if (op.ruleId != rule.id || op.destinationSize != null) return null
        when (op.type) {
            SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> uploads += op
            SyncOperationType.TRASH_LOCAL -> {
                val uploadId = op.prerequisiteOperationIds.singleOrNull() ?: return null
                if (op.riskType != SyncRiskType.SOURCE_TRASH || trash.put(uploadId, op) != null) return null
            }
            SyncOperationType.WRITE_SNAPSHOT -> Unit
            else -> return null
        }
    }
    if (uploads.isEmpty() || uploads.size != trash.size) return null
    for (upload in uploads) {
        val paired = trash.remove(upload.id) ?: return null
        if (upload.sourcePath == null || upload.destinationPath == null ||
            paired.sourcePath != upload.sourcePath || paired.size != upload.size ||
            paired.sourceModifiedAt != upload.sourceModifiedAt || paired.targetId != upload.targetId) return null
    }
    return uploads
}

@Composable
internal fun SyncPreviewScreen(preview: SyncPreview, state: SyncSettingsUiState, vm: SyncSettingsViewModel,
                               work: SyncWorkspace, review: () -> Unit) {
    val rules = state.selection
    val scope = rules.singleOrNull()?.displayName ?: "全部 ${rules.size} 规则"
    val names = remember(rules) { rules.associate { it.id to it.displayName } }
    var filter by remember(state.runAt) { mutableStateOf(PreviewGroup.ALL) }
    var expanded by remember(state.runAt) { mutableStateOf(true) }
    val data by key(preview) {
        produceState<List<PreviewEntry>?>(null) {
            value = withContext(Dispatchers.Default) { preview.entries(rules) }
        }
    }
    val moved = remember(preview, rules) { preview.reviewedPhotoMoves(rules) }
    val rows = remember(data, moved) {
        if (moved == null) data.orEmpty() else data.orEmpty().filterNot { it.group == PreviewGroup.TRASH }
    }
    val active = remember(rows) { rows.filter { it.group != PreviewGroup.SKIP } }
    val skipped = remember(rows) { rows.filter { it.group == PreviewGroup.SKIP } }
    val buckets = remember(rows) {
        PreviewGroup.entries.associateWith { group ->
            when (group) {
                PreviewGroup.ALL -> rows
                PreviewGroup.CONFLICT -> rows.filter { it.conflict != null }
                else -> rows.filter { it.group == group }
            }
        }.filter { it.key == PreviewGroup.ALL || it.value.isNotEmpty() }
    }
    val selected = filter.takeIf { it in buckets } ?: PreviewGroup.ALL
    // The display merges upload and trash, never the underlying approval or execution.
    val risk = moved != null || remember(active) { active.any { it.risky } } || preview.deletionGuard.requiresConfirmation
    val total = remember(preview) { bytesLabel(preview.operations.sumOf { if (it.transfer) it.size else 0L }) }
    fun choose(conflict: SyncConflictItem) {
        if (!state.isSyncing) {
            work.conflict = conflict
            work.push(Panel.CONFLICT)
        }
    }
    Column(Modifier.fillMaxSize()) {
        SyncSubHeader(if (state.previewOnly) "规则预览" else if (preview.conflictItems.isNotEmpty()) "处理同名文件" else "确认文件变更", vm::clearSyncPreview) {
            SlideText(scope, 11, 600, Ink.AccentText,
                Modifier.widthIn(max = 110.dp).background(Ink.AccentLight, CircleShape).padding(8.dp, 2.dp))
            SlideText(total, 11.5, 600, Ink.TextMuted)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(18.dp,6.dp,18.dp,12.dp)) {
            item {
                if (moved == null || skipped.isNotEmpty() || preview.conflictItems.isNotEmpty())
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 9.dp),
                    Arrangement.spacedBy(5.dp)) {
                    buckets.forEach { (group, matches) ->
                        val on = selected == group
                        val conflict = group == PreviewGroup.CONFLICT
                        val bg = when { on -> Ink.TextMain; conflict -> Color(0xFFFFF5EA); else -> Color.White }
                        val fg = when { on -> Color.White; conflict -> Ink.AccentText; else -> Ink.SoftInk }
                        SlideText("${group.title} ${matches.size}", 11.5, 600, fg, Modifier
                            .slideSurface(99.dp, bg, if (!on && conflict) Ink.AccentBorder else Line)
                            .semantics { this.selected = on }.clickable(role = Role.Button) { filter = group }
                            .padding(10.dp, 6.dp))
                    }
                }
                if (moved != null) {
                    SlideNotice(if (state.previewOnly) "规则命中 ${moved.size} 张，当前仅查看，不会上传或回收。"
                        else "上传并校验成功后，${moved.size} 张手机原图将进入系统回收站。")
                } else if (risk && !state.previewOnly) {
                    val replaced = active.count { it.risky && it.group != PreviewGroup.TRASH }
                    val summary = listOfNotNull(
                        "覆盖 $replaced 个同名文件".takeIf { replaced > 0 },
                        "回收 ${preview.summary.localTrash} 个手机文件".takeIf { preview.summary.localTrash > 0 },
                        "回收 ${preview.summary.remoteTrash} 个远端文件".takeIf { preview.summary.remoteTrash > 0 }
                    ).joinToString("，")
                    if (summary.isNotEmpty()) SlideNotice("确认后将$summary。", true)
                }
                preview.errors.distinct().forEach { SlideNotice(it, true) }
                preview.warnings.distinct().filterNot {
                    moved != null && (it.endsWith(SyncRuleHealthChecker.ALBUM_MOVE_WARNING) ||
                        it == preview.deletionGuard.warningText())
                }.forEach { SlideNotice(it) }
                if (!state.previewOnly && !state.isSyncing && preview.screenshotsToReview > 0) {
                    ScreenshotReview(preview.screenshotsToReview, review)
                }
                if (data == null) Hint("正在整理明细…")
                else if (rows.isEmpty() && preview.errors.isEmpty()) Hint("没有需要同步的文件。")
            }
            if (selected != PreviewGroup.ALL) previewRows(buckets.getValue(selected), names, ::choose)
            else {
                if (active.isNotEmpty()) {
                    item { Section(if (moved != null) "待上传 · ${moved.size} 张" else "待执行 · ${active.size} 项",
                        if (preview.conflictItems.isNotEmpty()) "点按冲突行可改策略"
                        else if (moved != null) "校验成功后回收原图" else "按目标目录归档") }
                    previewRows(active, names, ::choose)
                }
                if (skipped.isNotEmpty()) {
                    item { Section("已跳过 · ${skipped.size} 项", if (expanded) "收起 ▴" else "展开 ▾") { expanded = !expanded } }
                    if (expanded) previewRows(skipped, names, ::choose)
                }
            }
        }
        SlideDivider()
        Row(Modifier.fillMaxWidth().background(Color.White.copy(.96f)).padding(18.dp,10.dp,18.dp,14.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Column {
                SlideText(if (moved != null) "${moved.size} 张待上传" else "${active.size} 项待同步", 12.5, 650)
                SlideText("预计 $total", 10.5, color = Ink.TextMuted)
            }
            val back = state.previewOnly || preview.hasBlockingErrors() || active.isEmpty()
            SlideButton(when {
                data == null -> "正在整理明细…"
                state.isSyncing -> "正在检查…"
                back -> "返回调整"
                moved != null -> "上传并回收"
                risk -> "确认以上变更"
                else -> "立刻执行同步"
            }, Modifier.weight(1f), danger = risk && !back, enabled = !state.isSyncing && data != null) {
                when {
                    back -> vm.clearSyncPreview()
                    risk -> vm.syncSelectedTarget(preview.deletionGuard.approval())
                    else -> vm.syncSelectedTarget(null)
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, right: String, click: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(2.dp, 2.dp, 2.dp, 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        SlideText(title, 11, 600, Ink.TextMuted)
        SlideText(right, 11, 600, if (click == null) Ink.TextMuted else Ink.AccentText,
            if (click != null) Modifier.clickable(role = Role.Button, onClick = click) else Modifier)
    }
}


private fun LazyListScope.previewRows(rows: List<PreviewEntry>, names: Map<String,String>, choose: (SyncConflictItem) -> Unit) {
    itemsIndexed(rows, contentType = { _, _ -> "preview-file" }) { i, row ->
        val conflict = row.conflict
        val title = row.group.title
        val color = when {
            conflict != null -> Ink.AccentText
            row.group == PreviewGroup.DOWN -> Color(0xFF1D4ED8)
            row.group == PreviewGroup.UP -> Success
            row.group == PreviewGroup.TRASH -> Warning
            else -> Ink.TextMuted
        }
        val icon = when {
            conflict != null -> SlideIcons.Alert
            row.group == PreviewGroup.DOWN -> SlideIcons.Down
            row.group == PreviewGroup.UP -> SlideIcons.Up
            row.group == PreviewGroup.TRASH -> SlideIcons.Trash
            else -> SlideIcons.Filter
        }
        val bg = if (conflict != null) Modifier.background(Brush.horizontalGradient(listOf(Color(0xFFFFF6EC), Color.White)))
            .clickable(role = Role.Button) { choose(conflict) }
        else Modifier.background(Color.White.copy(.94f))
        val top = if (i == 0) 14.dp else 0.dp
        val bottom = if (i == rows.lastIndex) 14.dp else 0.dp
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).then(bg)) {
            if (i > 0) SlideDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = 38.dp)
                .alpha(if (row.group == PreviewGroup.SKIP && conflict == null) .72f else 1f).padding(10.dp,5.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Box(Modifier.size(21.dp).background(color.copy(.11f), RoundedCornerShape(6.dp)), Alignment.Center) {
                    Icon(icon, null, Modifier.size(14.dp), color)
                }
                Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        SlideText(row.name, 12, 600, modifier = Modifier.weight(1f, false), height = 15)
                        if (row.size >= 0) SlideText(bytesLabel(row.size), 10, color = Color(0xFF9CA3AF))
                    }
                    val name = if (names.size > 1) "${names[row.ruleId].orEmpty()} · " else ""
                    SlideText(name + row.note, 10, color = Ink.TextMuted, height = 13)
                }
                if (conflict != null) SlideText("改策略 ›", 11, 650, Ink.AccentText, Modifier.background(Ink.AccentLight, CircleShape)
                    .padding(8.dp, 3.dp))
                else SlideText(title, 10.5, 600, if (row.risky) Warning else color)
            }
        }
        if (i == rows.lastIndex) Spacer(Modifier.height(10.dp))
    }
}

@Composable
internal fun ConflictSheet(state: SyncSettingsUiState, work: SyncWorkspace, vm: SyncSettingsViewModel) {
    if (state.syncPreview != null && work.panel == Panel.CONFLICT) {
        val item = work.conflict ?: return
        val rule = state.selection.find { it.id == item.ruleId }
        SlideSheet("处理同名文件", work::pop, work.backOrNull()) {
            SlideGroup { SlideRow(item.displayName, "${rule?.displayName ?: item.targetName} · ${item.relativePath ?: item.displayName}",
                fileIcon(item.displayName)) }
            SlideLabel("仅为本次同步选择策略")
            SlideGroup {
                SyncConflictPolicy.entries.forEachIndexed { i, policy ->
                    if (i > 0) SlideDivider()
                    val note = when {
                        rule == null || rule.mode == SyncMode.TWO_WAY -> policy.description
                        rule.mode.inbound && policy == SyncConflictPolicy.PREFER_LOCAL -> "跳过 · 保留手机现有文件"
                        !rule.mode.inbound && policy == SyncConflictPolicy.PREFER_REMOTE -> "跳过 · 保留远端现有文件"
                        else -> policy.description
                    }
                    SlideChoice(policy.title, note, policy == item.policy) {
                        work.pop()
                        if (policy != item.policy) vm.setConflictPolicy(item.selectionKey, policy)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScreenshotReview(count: Int, review: () -> Unit) {
    SlideGroup {
        SlideRow("$count 张截图已归档", "前往 AI 截图归档核对原图，回收需二次确认", SlideIcons.Ai, onClick = review)
    }
}

@Composable
internal fun SyncResultSheet(result: SyncRunResult, vm: SyncSettingsViewModel, work: SyncWorkspace,
                             review: () -> Unit) {
    val state by vm.uiState.collectAsState()
    val retry = result.retryPlan
    val kept = result.status == SyncRunStatus.ORIGINALS_KEPT
    val success = (result.status == SyncRunStatus.COMPLETED || kept) && result.errors.isEmpty()
    val blocked = result.recheckRuleIds.isNotEmpty()
    val summary = result.summary
    val cancelled = result.message == "同步已取消"
    val total = summary.uploads + summary.downloads + summary.localTrash + summary.remoteTrash
    val moved = success && summary.uploads > 0 && summary.downloads == 0 && summary.remoteTrash == 0 &&
        if (kept) summary.localTrash == 0 else summary.localTrash == summary.uploads
    val failures = remember(result) { result.operationResults.filter { it.status == SyncOperationStatus.FAILED } }
    val counts = remember(failures) { failures.failureCount() }
    val log = state.recentLogs.firstOrNull { it.id == result.logId }
    val failedRuleId = failures.map { it.operation.ruleId }.distinct().singleOrNull()
    val failedMove = state.rules.find { it.id == failedRuleId && it.movesPhotos && !it.options.archived &&
        !it.options.invalid && result.accountId == it.accountId && result.targetId == it.targetId }
    val blockedMove = state.rules.any { it.id in result.recheckRuleIds && it.movesPhotos }
    val title = when {
        blocked -> "同步未开始"
        cancelled -> "同步已取消"
        counts != null && result.hasCompletedWork -> "同步部分完成"
        counts != null || result.status == SyncRunStatus.FAILED -> "同步失败"
        moved && kept -> "已上传，原图已保留"
        kept -> "原图回收结果"
        success -> "同步完成"
        else -> "同步结果"
    }
    SlideSheet(title, vm::clearSyncResult, dock = {
        SlideButton(if (counts != null && log != null) "失败详情" else "查看记录", primary = false) {
            vm.clearSyncResult()
            work.go(SyncPage.LOGS)
            if (log != null && counts != null) vm.openSyncLogDetails(log)
        }
        if (blocked) SlideButton(if (blockedMove) "上传并回收" else "重新同步", Modifier.weight(1f), enabled = !state.isSyncing, onClick = vm::recheckSelection)
        else SlideButton("完成", Modifier.weight(1f), enabled = !state.isSyncing, onClick = vm::clearSyncResult)
    }) {
        Column(Modifier.fillMaxWidth().padding(6.dp,10.dp,6.dp,4.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            IconTile(if (success) SlideIcons.Up else SlideIcons.Alert, warm = !success)
            SlideText(when {
                blocked -> syncErrorDetail(result.message)?.removePrefix("同步未开始 · ") ?: "无法开始同步"
                counts != null -> counts.summary(summary.uploads, summary.downloads, summary.localTrash + summary.remoteTrash)
                !success -> syncErrorDetail(result.message) ?: "同步未完成"
                moved -> "已上传 ${summary.uploads} 张照片"
                kept -> result.message ?: "部分手机原图已保留"
                result.pendingTrashCount > 0 -> "${result.pendingTrashCount} 项等待系统授权"
                total == 0 -> "文件已是最新"
                else -> "$total 项同步完成，跳过 ${summary.skipped} 项"
            }, 15, 650, lines = 5, align = TextAlign.Center)
            if (blocked) SlideText("没有传输、覆盖或回收文件。", 12, color = Ink.TextMuted, lines = 2)
            else if (moved) SlideText(when {
                kept && summary.localTrash == 0 -> "已取消系统回收。手机原图和远端副本都已保留。"
                else -> "${summary.localTrash} 张原图已进入系统回收站"
            }, 12, color = Ink.TextMuted, lines = 3, align = TextAlign.Center)
            else if (counts != null) {
                val retained = result.operationResults.count { it.operation.type == SyncOperationType.TRASH_LOCAL &&
                    it.status == SyncOperationStatus.CANCELLED && it.message == SyncTrashPermissionResultHandler.KEPT_MESSAGE }
                if (retained > 0) SlideText("已取消回收，$retained 张原图仍在手机上", 12, color = Ink.TextMuted, lines = 2)
                if (counts.uploads > 0 && result.operationResults.any {
                    it.status == SyncOperationStatus.SKIPPED && it.operation.type == SyncOperationType.TRASH_LOCAL
                }) SlideText("上传失败的原图未被回收", 12, color = Ink.TextMuted, lines = 2)
            } else SlideText(summary.copy(skipped = 0).toSlashSeparatedText() +
                if (!success && summary.skipped > 0) " / 未执行 ${summary.skipped}" else "", 11.5, color = Ink.TextMuted, lines = 4, align = TextAlign.Center)
        }
        if (result.deferredPhotos > 0) Hint("同步开始后新增的 ${result.deferredPhotos} 张照片已留到下次同步。")
        if (result.screenshotsToReview > 0 && success) ScreenshotReview(result.screenshotsToReview, review)
        if (cancelled) Hint("已校验的备份会保留，稍后可以继续同步。")
        else if (moved && summary.skipped > 0) Hint("已跳过 ${summary.skipped} 项")
        else if (success && !moved && !kept && result.message != null && result.message != "同步完成") Hint(result.message)
        if (failures.isNotEmpty()) {
            SlideGroup {
                failures.take(3).forEachIndexed { i, issue ->
                    if (i > 0) SlideDivider()
                    SyncFailureRow(issue.toLogDetailEntity(result.logId ?: "recent", i))
                }
            }
            if (failures.size > 3) Hint("另有 ${failures.size - 3} 项失败，详见同步记录。")
        }
        if (result.status == SyncRunStatus.FAILED && !cancelled) SyncNotificationSetting(onlyIfOff = true)
        val raw = remember(failures) { failures.mapNotNull { it.message }.toSet() }
        result.errors.distinct().asSequence().filterNot { message ->
            message == result.message || message in raw || message.substringAfter("：") in raw ||
                message.substringAfterLast("：") in raw
        }.take(4).toList().forEach { syncErrorDetail(it)?.let { error -> SlideNotice(error, true) } }
        if (failedMove != null && result.logId != null && (counts?.uploads ?: 0) > 0) {
            SlideGroup {
                SlideRow("重试 ${counts?.uploads} 张", "仅重试失败项，校验后回收原图", SlideIcons.Refresh,
                    enabled = !state.isSyncing) {
                    vm.clearSyncResult()
                    vm.startSync(listOf(failedMove), result.logId)
                }
            }
        } else if (retry != null && retry.operations.isNotEmpty()) {
            SlideGroup {
                if (cancelled || retry.needsFreshPreview(state.rules)) {
                    val move = state.rules.any { it.movesPhotos && retry.operations.any { op -> op.ruleId == it.id } }
                    SlideRow(if (move) "上传并回收" else "重新同步", if (move) "按当前规则上传，校验成功后回收原图" else "按当前规则同步剩余文件",
                        SlideIcons.Refresh, enabled = !state.isSyncing) {
                        vm.syncRemaining(retry)
                    }
                } else {
                    SlideRow(if (state.isSyncing) "正在检查…" else if (retry.isReadyToExecute()) "重试失败项" else "检查可重试项",
                        "${retry.operations.size} 项 · 仅重试通过校验的操作", SlideIcons.Refresh, enabled = !state.isSyncing,
                        onClick = vm::prepareRetryPlan)
                }
            }
        }
    }
}
