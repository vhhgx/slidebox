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
import androidx.compose.foundation.lazy.itemsIndexed
import com.local.slidebox.data.db.SyncLogEntity
import com.local.slidebox.data.db.SyncTrashRecordEntity

@Composable
internal fun SyncTools(
    work: SyncWorkspace, state: SyncSettingsUiState, vm: SyncSettingsViewModel,
    active: Boolean, live: LiveTransfer?, back: () -> Unit
) {
    val page = work.page
    val trash = remember(state.trashRecords) { state.trashRecords.filter { it.isActiveTrash() && it.sideValue() != SyncTrashSide.LOCAL_MEDIA } }
    val archived = remember(state.rules) { state.rules.filter { it.options.archived } }
    var selected by remember(page) { mutableStateOf<SyncTrashRecordEntity?>(null) }
    var purge by remember(page) { mutableStateOf(false) }
    var expired by remember(page) { mutableStateOf(false) }
    val title = when (page) {
        SyncPage.TRASH -> "目录与远端回收站"
        SyncPage.LOGS -> "同步记录"
        else -> "已存档规则"
    }
    val now = remember(trash) { System.currentTimeMillis() }
    val clearable = remember(trash) {
        trash.count { it.sideValue() != SyncTrashSide.LOCAL_MEDIA && it.statusValue() == SyncTrashStatus.AVAILABLE &&
            (it.expiresAt ?: Long.MAX_VALUE) <= now }
    }
    Column(Modifier.fillMaxSize()) {
        SyncSubHeader(title, { vm.clearSyncLogDetails(); back() }) {
            if (page == SyncPage.TRASH && clearable > 0) TextLink("清理过期", SlideIcons.Trash, true) { expired = true }
        }
        if (active && state.isSyncing) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                if (live != null) LiveCard(live, work, vm)
                else PulseBanner(state, vm, state.rules, attention = 0)
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp, 6.dp, 18.dp, 12.dp)) {
            when (page) {
                SyncPage.LOGS -> {
                    if (state.recentLogs.isEmpty()) item { SlideGroup { SlideRow("暂无同步记录") } }
                    itemsIndexed(state.recentLogs, key = { _, item -> item.id }) { i, item ->
                        ToolRow(i, state.recentLogs.size) {
                            val name = state.accounts.find { it.id == item.accountId }?.name ?: "全部同步"
                            val result = when {
                                item.pendingAuthorization > 0 && !item.pendingAuthorizationResolved -> "待授权"
                                item.message?.startsWith("同步已取消") == true -> "已取消"
                                item.message?.startsWith("同步未开始 · ") == true -> "未开始"
                                item.status == SyncRunStatus.ORIGINALS_KEPT.name -> "已保留原图"
                                item.failedRun -> item.failureTitle()
                                item.status == SyncRunStatus.COMPLETED.name -> "完成"
                                else -> "需要核对"
                            }
                            val failures = state.failureCounts[item.id]
                            val detail = when {
                                result == "未开始" -> syncErrorDetail(item.message)?.removePrefix("同步未开始 · ")
                                failures != null -> failures.summary(item.uploads, item.downloads, item.localTrash + item.remoteTrash)
                                else -> item.shortSummary()
                            }
                            val date = syncDate(item.createdAt)
                            val title = if (failures == null) "$name · $result" else "$name · $result · $date"
                            val description = if (failures == null) "$date · ${detail.orEmpty()}" else detail.orEmpty()
                            SlideRow(title, description, SlideIcons.History, danger = item.failedRun) {
                                vm.openSyncLogDetails(item)
                            }
                        }
                    }
                }
                SyncPage.TRASH -> {
                    item {
                        Hint("回收内容保留 ${state.syncSafetySettings.trashRetention.days} 天。手机相册回收期限由 Android 系统管理。")
                        val pending = trash.count { it.statusValue() == SyncTrashStatus.PENDING_AUTHORIZATION }
                        if (pending > 0) Hint("$pending 项待系统核验，暂未计入已回收数量。")
                        if (trash.isEmpty()) Hint("暂无回收内容。")
                    }
                    itemsIndexed(trash, key = { _, record -> record.id }) { i, record ->
                        ToolRow(i, trash.size) {
                            val available = record.statusValue() == SyncTrashStatus.AVAILABLE
                            val pending = record.statusValue() == SyncTrashStatus.PENDING_AUTHORIZATION
                            val action = when { available -> "恢复"; pending -> "待授权"; else -> "处理中" }
                            val origin = if (record.sideValue() == SyncTrashSide.REMOTE) record.accountName ?: "远端" else "手机"
                            SlideRow(record.displayName, "$origin · ${record.targetName} · ${bytesLabel(record.size)}",
                                fileIcon(record.displayName), enabled = !state.isTrashActionRunning && (available || pending),
                                trailing = { SlideText(action, 12.5, 650, Ink.AccentText) }) {
                                if (pending) {
                                    val log = state.recentLogs.firstOrNull { it.id == record.logId } ?: state.pendingAuthorizationLog
                                    if (log == null || (record.logId != null && record.logId != log.id)) {
                                        vm.fail("请在同步记录中核对待授权项目")
                                    } else vm.openSyncLogDetails(log)
                                } else { purge = false; selected = record }
                            }
                        }
                    }
                }
                else -> {
                    if (archived.isEmpty()) item { Hint("暂时没有存档规则。") }
                    itemsIndexed(archived, key = { _, rule -> rule.id }) { i, rule ->
                        ToolRow(i, archived.size) {
                            SlideRow(rule.displayName, rule.remotePath, SlideIcons.Archive, trailing = {
                                TextLink("恢复") { vm.archive(rule, false) }
                            }) {
                                work.editor = RuleEditor(rule, null, null)
                                work.push(Panel.MANAGE_ARCHIVE)
                            }
                        }
                    }
                }
            }
        }
    }
    if (!active) return
    state.selectedSyncLog?.let { LogDetails(it, state, vm) }
    if (expired) SlideSheet("清理过期项目", { expired = false }, dock = {
        SlideButton("取消", primary = false) { expired = false }
        SlideButton("永久清理", Modifier.weight(1f), danger = true, enabled = !state.isTrashActionRunning) {
            expired = false
            vm.cleanupExpiredTrash()
        }
    }) { SlideNotice("将永久清理过期的回收文件，当前有 $clearable 项。此操作无法撤销。", true) }
    selected?.let { record ->
        val media = record.sideValue() == SyncTrashSide.LOCAL_MEDIA
        var policy by remember(record.id) { mutableStateOf(TrashRestoreConflictPolicy.KEEP_BOTH) }
        SlideSheet(if (purge) "永久清理文件" else "恢复文件", { selected = null }, if (purge) ({ purge = false }) else null, dock = {
            SlideButton("取消", primary = false) { selected = null }
            SlideButton(if (purge) "永久清理" else "确认恢复", Modifier.weight(1f), danger = purge || policy == TrashRestoreConflictPolicy.REPLACE,
                enabled = !state.isTrashActionRunning) {
                selected = null
                if (purge) vm.purgeTrashRecord(record.id) else vm.restoreTrashRecord(record.id, policy)
            }
        }) {
            SlideGroup { SlideRow(record.displayName, record.originalPath, fileIcon(record.displayName)) }
            when {
                purge -> SlideNotice("清理后将无法恢复此文件，请确认已有其他副本。", true)
                media -> Hint("系统会请求授权，将照片恢复到原相册。")
                else -> {
                    SlideLabel("原路径存在同名文件时")
                    SlideGroup {
                        listOf(TrashRestoreConflictPolicy.KEEP_BOTH, TrashRestoreConflictPolicy.SKIP, TrashRestoreConflictPolicy.REPLACE)
                            .forEachIndexed { i, item ->
                                if (i > 0) SlideDivider()
                                SlideChoice(listOf("保留两份", "跳过恢复", "替换现有文件")[i], selected = policy == item) { policy = item }
                            }
                    }
                    if (policy == TrashRestoreConflictPolicy.REPLACE) SlideNotice("将覆盖原路径的同名文件。", true)
                    TextLink("永久清理此文件", SlideIcons.Trash, true) { purge = true }
                }
            }
        }
    }
}

@Composable
private fun ToolRow(index: Int, total: Int, content: @Composable () -> Unit) {
    val start = if (index == 0) 16.dp else 0.dp
    val end = if (index == total - 1) 16.dp else 0.dp
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(start, start, end, end)).background(Color.White.copy(.92f))) {
        if (index > 0) SlideDivider()
        content()
    }
}

private fun SyncLogEntity.shortSummary() = listOfNotNull("上传 $uploads", "下载 $downloads",
    if (localTrash + remoteTrash > 0) "回收 ${localTrash + remoteTrash}" else null,
    if (conflicts > 0) "冲突 $conflicts" else null,
    if (skipped > 0) "跳过 $skipped" else null).joinToString(" · ")

@Composable
private fun LogDetails(log: SyncLogEntity, state: SyncSettingsUiState, vm: SyncSettingsViewModel) {
    val items = remember(state.selectedSyncLogDetails) {
        state.selectedSyncLogDetails.filterNot {
            it.operationType == SyncOperationType.WRITE_SNAPSHOT.name && it.status == SyncOperationStatus.SKIPPED.name
        }
    }
    val failures = remember(items) { items.filter { it.status == SyncOperationStatus.FAILED.name } }
    val other = remember(items) { items.filterNot { it.status == SyncOperationStatus.FAILED.name } }
    var expanded by remember(log.id) { mutableStateOf(false) }
    val pending = log.pendingAuthorization > 0 && !log.pendingAuthorizationResolved
    val directTrash = pending && rememberMediaManagement()
    val failed = failures.isNotEmpty() || other.any { it.status == SyncOperationStatus.SKIPPED.name }
    val retained = remember(failures, other) {
        val skipped = other.asSequence().filter { it.operationType == SyncOperationType.TRASH_LOCAL.name &&
            it.status == SyncOperationStatus.SKIPPED.name }.map { it.targetId to it.displayName }.toSet()
        failures.any { it.operationType == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE.name &&
            (it.targetId to it.displayName) in skipped }
    }
    SlideSheet("同步明细", vm::clearSyncLogDetails, scrollable = false, dock = {
        val action = when {
            directTrash -> "核验并回收原图"
            pending -> "继续授权"
            else -> "检查可重试项"
        }
        if (pending || failed) SlideButton(action, Modifier.weight(1f), danger = directTrash, enabled = !state.isSyncing) {
            when {
                pending -> { vm.clearSyncLogDetails(); vm.resumePendingAuthorization(log) }
                else -> vm.prepareRetryPlanFromLog(log)
            }
        } else SlideButton("完成", Modifier.weight(1f), onClick = vm::clearSyncLogDetails)
    }) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, false)) {
            item {
                val counts = state.failureCounts[log.id]
                val summary = counts?.summary(log.uploads, log.downloads, log.localTrash + log.remoteTrash) ?: log.shortSummary()
                SlideGroup { SlideRow(syncDate(log.createdAt, "yyyy-MM-dd HH:mm:ss"), summary, SlideIcons.History) }
                if (directTrash) SlideNotice("有 ${log.pendingAuthorization} 张原图待核验。已开启媒体管理，确认后仍在相册中的原图将直接进入系统回收站。", true)
                if (failures.isEmpty()) syncErrorDetail(log.message)?.let { Hint(it) }
                else {
                    SlideLabel("失败详情 · ${failures.size} 项")
                    if (retained) Hint("未通过上传校验的文件已跳过回收。")
                    val kept = other.count { it.operationType == SyncOperationType.TRASH_LOCAL.name &&
                        it.status == SyncOperationStatus.CANCELLED.name && it.message == SyncTrashPermissionResultHandler.KEPT_MESSAGE }
                    if (kept > 0) Hint("已取消回收，$kept 张原图仍在手机上。")
                }
            }
            itemsIndexed(failures, key = { _, it -> it.id }) { i, detail ->
                ToolRow(i, failures.size) { SyncFailureRow(detail, state.rules.firstOrNull { it.id == detail.ruleId }) }
            }
            if (log.failedRun) item { SyncNotificationSetting(onlyIfOff = true) }
            if (failures.isNotEmpty() && other.isNotEmpty()) item {
                SlideRow("其他操作 · ${other.size} 项", if (expanded) "收起" else "展开成功、跳过与待处理的明细") {
                    expanded = !expanded
                }
            }
            if (expanded || failures.isEmpty()) itemsIndexed(other, key = { _, it -> it.id }) { i, detail ->
                ToolRow(i, other.size) {
                    val type = SyncOperationType.entries.firstOrNull { it.name == detail.operationType }?.displayLabel().orEmpty()
                    val status = when (detail.status) {
                        SyncOperationStatus.SUCCESS.name -> "成功"
                        SyncOperationStatus.FAILED.name -> "失败"
                        SyncOperationStatus.SKIPPED.name -> "跳过"
                        SyncOperationStatus.PENDING_AUTHORIZATION.name -> "待授权"
                        else -> "已取消"
                    }
                    Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        HistoryThumbnail(detail, state.rules.firstOrNull { it.id == detail.ruleId })
                        SlideRow(detail.displayName, listOfNotNull(type, status, syncErrorDetail(detail.message)).joinToString(" · "))
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryThumbnail(detail: com.local.slidebox.data.db.SyncLogDetailEntity, rule: SyncRule?) {
    if (rule?.targetType != SyncTargetType.ALBUM || rule.targetId != detail.targetId) return
    val path = rule.localRelativePath ?: return
    val context = LocalContext.current
    val uri by produceState<String?>(null, detail.id, path) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val collection = com.local.slidebox.util.MediaStoreHelper.imageCollection
            runCatching {
                context.contentResolver.query(collection, arrayOf("_id", "date_modified"),
                    "relative_path = ? AND _display_name = ? AND _size = ?",
                    arrayOf(path, detail.displayName, detail.size.toString()), null)?.use { c ->
                    if (c.count != 1 || !c.moveToFirst()) null
                    else if (detail.sourceModifiedAt != null && detail.operationType == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE.name &&
                        detail.sourceModifiedAt != c.getLong(1)) null
                    else android.content.ContentUris.withAppendedId(collection, c.getLong(0)).toString()
                }
            }.getOrNull()
        }
    }
    uri?.let { SyncThumbnail(it, detail.displayName) }
}

@Composable
internal fun SyncFailureRow(detail: com.local.slidebox.data.db.SyncLogDetailEntity, rule: SyncRule? = null) {
    var expanded by remember(detail.id) { mutableStateOf(false) }
    val type = SyncOperationType.entries.firstOrNull { it.name == detail.operationType }?.displayLabel() ?: "操作"
    val name = readableSyncName(detail.displayName)
    val reason = syncFailureHint(detail.message)
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { expanded = !expanded }.padding(13.dp, 11.dp),
        Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            HistoryThumbnail(detail, rule)
            SlideText(name, 12.5, 650, modifier = Modifier.weight(1f), lines = 2)
            SlideText(bytesLabel(detail.size), 11, color = Ink.TextMuted)
        }
        SlideText("${type}失败 · $reason", 12, 550, Warning, lines = 4)
        SlideText(if (expanded) "收起详情 ▴" else "文件与错误详情 ▾", 11, 550, Ink.AccentText)
        if (expanded) {
            val path = listOfNotNull(detail.sourcePath ?: detail.displayName, detail.destinationPath)
                .joinToString(" → ")
            SlideText(path, 11.5, color = Ink.SoftInk, lines = Int.MAX_VALUE)
            syncErrorDetail(detail.message)?.let { SlideText(it, 11, color = Ink.TextMuted, lines = Int.MAX_VALUE) }
        }
    }
}
