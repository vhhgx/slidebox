@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.local.slidebox.ui.screen

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.local.slidebox.ui.component.LightSystemBarsEffect
import com.local.slidebox.ui.component.LinearColors
import com.local.slidebox.ui.component.LinearIconButton
import com.local.slidebox.ui.component.SyncAccountChooserBottomSheet
import com.local.slidebox.ui.component.SyncTargetDetailScreen
import com.local.slidebox.ui.component.linearGridBackground
import com.local.slidebox.data.db.SyncLogDetailEntity
import com.local.slidebox.data.db.SyncLogEntity
import com.local.slidebox.data.db.SyncTrashRecordEntity
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncAccountDraft
import com.local.slidebox.data.sync.SyncRemoteEndpointIdentity
import com.local.slidebox.data.sync.SyncConflictPolicy
import com.local.slidebox.data.sync.SyncConflictItem
import com.local.slidebox.data.sync.SyncDeletionApproval
import com.local.slidebox.data.sync.SyncDeletionItem
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncPlanSummary
import com.local.slidebox.data.sync.SyncProgress
import com.local.slidebox.data.sync.SyncInterval
import com.local.slidebox.data.sync.SyncScheduleSettings
import com.local.slidebox.data.sync.SyncSafetySettings
import com.local.slidebox.data.sync.SyncTrashRetention
import com.local.slidebox.data.sync.SyncTrashSide
import com.local.slidebox.data.sync.SyncTrashStatus
import com.local.slidebox.data.sync.TrashRestoreConflictPolicy
import com.local.slidebox.data.sync.isActiveTrash
import com.local.slidebox.data.sync.sideValue
import com.local.slidebox.data.sync.statusValue
import com.local.slidebox.data.sync.formatBytes
import com.local.slidebox.data.sync.SyncProtocol
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncRuleHealthChecker
import com.local.slidebox.data.sync.SyncRunResult
import com.local.slidebox.data.sync.SyncTarget
import com.local.slidebox.data.sync.SyncTargetType
import com.local.slidebox.data.sync.hasBlockingErrors
import com.local.slidebox.data.sync.hasRetryableOperations
import com.local.slidebox.data.sync.isReadyToExecute
import com.local.slidebox.data.sync.toChineseSentence
import com.local.slidebox.data.sync.toDescription
import com.local.slidebox.data.sync.toDisplayLabel
import com.local.slidebox.data.sync.toDisplayText
import com.local.slidebox.data.sync.toSlashSeparatedText
import com.local.slidebox.viewmodel.SyncSettingsUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncSettingsScreen(
    state: SyncSettingsUiState,
    onBack: () -> Unit,
    onRefreshAlbums: () -> Unit,
    onTestAccount: (SyncAccountDraft) -> Unit,
    onSaveAccount: (SyncAccountDraft) -> Unit,
    onDeleteAccount: (String) -> Unit,
    onSaveRule: (String, SyncTarget, String, SyncMode, SyncConflictPolicy, Boolean) -> Unit,
    onSetRulesEnabled: (String, Boolean) -> Unit,
    onDeleteRule: (String, String) -> Unit,
    onAddDirectory: (String, android.net.Uri) -> Unit,
    onDirectoryPermissionFailure: (String) -> Unit,
    onOpenSyncChooser: (SyncTarget) -> Unit,
    onDismissSyncChooser: () -> Unit,
    onPreviewSyncTarget: (String?) -> Unit,
    onConfirmSyncTarget: (SyncDeletionApproval?) -> Unit,
    onSetConflictPolicy: (String, SyncConflictPolicy) -> Unit,
    onCancelSync: () -> Unit,
    onPrepareRetryPlan: () -> Unit,
    onPrepareRetryPlanFromLog: (SyncLogEntity) -> Unit,
    onOpenSyncLogDetails: (SyncLogEntity) -> Unit,
    onResumePendingAuthorization: (SyncLogEntity) -> Unit,
    onClearSyncLogDetails: () -> Unit,
    onClearSyncPreview: () -> Unit,
    onClearSyncResult: () -> Unit,
    onSetBackgroundTwoWaySyncEnabled: (Boolean) -> Unit,
    onSetSyncScheduleSettings: (SyncScheduleSettings) -> Unit,
    onSetSyncSafetySettings: (SyncSafetySettings) -> Unit,
    onReviewAllTwoWayRules: () -> Unit,
    onRestoreTrashRecord: (String, TrashRestoreConflictPolicy) -> Unit,
    onPurgeTrashRecord: (String) -> Unit,
    onCleanupExpiredTrash: () -> Unit,
    onClearMessages: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    LightSystemBarsEffect()
    var editingAccount by remember { mutableStateOf<SyncAccount?>(null) }
    var isAccountDialogOpen by remember { mutableStateOf(false) }
    var deletingAccount by remember { mutableStateOf<SyncAccount?>(null) }
    var isTrashCenterOpen by remember { mutableStateOf(false) }
    var detailTargetId by remember { mutableStateOf<String?>(null) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onSetBackgroundTwoWaySyncEnabled(true)
        }
    }
    val onBackgroundSyncChange: (Boolean) -> Unit = { enabled ->
        val needsNotificationPermission = enabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsNotificationPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onSetBackgroundTwoWaySyncEnabled(enabled)
        }
    }
    val directoryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }.onSuccess {
                onAddDirectory("", uri)
            }.onFailure { error ->
                onDirectoryPermissionFailure(error.message ?: "无法保存目录访问权限，请重新选择")
            }
        }
    }

    LaunchedEffect(state.message, state.error) {
        val text = state.error ?: state.message
        if (text != null) {
            if (state.message == "账号已保存") {
                isAccountDialogOpen = false
                editingAccount = null
            }
            snackbarHostState.showSnackbar(text)
            onClearMessages()
        }
    }

    if (isAccountDialogOpen) {
        AccountEditorDialog(
            account = editingAccount,
            isTesting = state.isTesting,
            onDismiss = {
                isAccountDialogOpen = false
                editingAccount = null
            },
            onTestAccount = onTestAccount,
            onSaveAccount = {
                onSaveAccount(it)
            }
        )
    }

    deletingAccount?.let { account ->
        AlertDialog(
            onDismissRequest = { deletingAccount = null },
            icon = { Icon(Icons.Default.Delete, contentDescription = null) },
            title = { Text("删除同步账号") },
            text = {
                Text(
                    "删除 ${account.name} 会同时移除它的同步规则和历史文件状态；若该账号仍有 NAS 回收项目，必须先恢复或永久清理。"
                )
            },
            confirmButton = {
                Button(onClick = {
                    onDeleteAccount(account.id)
                    deletingAccount = null
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deletingAccount = null }) { Text("取消") } }
        )
    }

    if (isTrashCenterOpen) {
        SyncTrashCenterDialog(
            records = state.trashRecords,
            isActionRunning = state.isTrashActionRunning,
            onRestore = onRestoreTrashRecord,
            onPurge = onPurgeTrashRecord,
            onCleanupExpired = onCleanupExpiredTrash,
            onDismiss = { isTrashCenterOpen = false }
        )
    }

    state.selectedSyncTarget?.takeIf { state.syncPreview == null && !state.isSyncing }?.let { target ->
        SyncAccountChooserBottomSheet(
            title = "同步 ${target.name}",
            subtitle = "选择用于同步此目录的远程服务器",
            accounts = state.syncAccounts,
            showAllAccountsOption = state.syncAccounts.size > 1,
            onSelectAll = { onPreviewSyncTarget(null) },
            onSelectAccount = { account -> onPreviewSyncTarget(account.id) },
            onAddNewAccount = {
                onDismissSyncChooser()
                editingAccount = null
                isAccountDialogOpen = true
            },
            onDismiss = onDismissSyncChooser
        )
    }

    state.syncPreview?.let { preview ->
        val summary = preview.summary
        var showConflictItems by remember(preview) { mutableStateOf(false) }
        var deletionConfirmed by remember(preview) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = onClearSyncPreview,
            icon = { Icon(Icons.Default.Sync, contentDescription = null) },
            title = { Text("确认同步影响") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SummaryChip("上传", summary.uploads)
                        SummaryChip("下载", summary.downloads)
                        SummaryChip("本地回收", summary.localTrash)
                        SummaryChip("远程回收", summary.remoteTrash)
                        SummaryChip("冲突", summary.conflicts)
                    }
                    if (preview.warnings.isNotEmpty()) {
                        Text(preview.warnings.joinToString("\n"), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f))
                    }
                    if (preview.deletionItems.isNotEmpty()) {
                        SyncDeletionItemsList(preview.deletionItems)
                    }
                    if (preview.deletionGuard.requiresConfirmation) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = deletionConfirmed,
                                onCheckedChange = { deletionConfirmed = it }
                            )
                            Text(
                                "我已检查这 ${preview.deletionGuard.deleteCount} 个回收操作，确认继续",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                    if (preview.conflictItems.isNotEmpty()) {
                        SyncConflictPreviewSection(
                            items = preview.conflictItems,
                            selectedPolicies = state.conflictPolicies,
                            expanded = showConflictItems,
                            onToggle = { showConflictItems = !showConflictItems },
                            onPolicySelected = onSetConflictPolicy
                        )
                    }
                    if (preview.errors.isNotEmpty()) {
                        Text(preview.errors.joinToString("\n"), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !preview.hasBlockingErrors() &&
                        (!preview.deletionGuard.requiresConfirmation || deletionConfirmed),
                    onClick = {
                        onConfirmSyncTarget(
                            preview.deletionGuard.approval()
                                .takeIf { preview.deletionGuard.requiresConfirmation && deletionConfirmed }
                        )
                    }
                ) {
                    Text(
                        when {
                            preview.hasBlockingErrors() -> "预检未通过"
                            preview.deletionGuard.requiresConfirmation -> "确认删除并开始"
                            else -> "确认并开始"
                        }
                    )
                }
            },
            dismissButton = { TextButton(onClick = onClearSyncPreview) { Text("取消") } }
        )
    }

    state.lastSyncResult?.let { result ->
        AlertDialog(
            onDismissRequest = onClearSyncResult,
            icon = {
                Icon(
                    if (result.errors.isEmpty()) Icons.Default.CheckCircle else Icons.Default.Error,
                    contentDescription = null
                )
            },
            title = {
                Text(
                    when {
                        result.deletionGuard.requiresConfirmation -> "同步已暂停"
                        result.errors.isEmpty() -> "同步完成"
                        else -> "同步有错误"
                    }
                )
            },
            text = { Text(syncRunText(result)) },
            confirmButton = { TextButton(onClick = onClearSyncResult) { Text("确定") } },
            dismissButton = {
                if (result.hasRetryableOperations()) {
                    TextButton(onClick = onPrepareRetryPlan) {
                        Text(if (result.retryPlan?.isReadyToExecute() == true) "执行重试" else "检查重试")
                    }
                }
            }
        )
    }

    state.selectedSyncLog?.let { log ->
        SyncLogDetailsDialog(
            log = log,
            details = state.selectedSyncLogDetails,
            onPrepareRetry = { onPrepareRetryPlanFromLog(log) },
            onDismiss = onClearSyncLogDetails
        )
    }

    val detailTarget = detailTargetId?.let { id -> state.targets.firstOrNull { it.id == id } }
    if (detailTarget != null) {
        SyncTargetDetailScreen(
            target = detailTarget,
            accounts = state.accounts,
            rules = state.rules.filter { it.targetId == detailTarget.id },
            recentLogs = state.recentLogs.filter { it.targetId == detailTarget.id },
            backgroundSyncEnabled = state.backgroundTwoWaySyncEnabled,
            onBack = { detailTargetId = null },
            onSaveRule = onSaveRule,
            onSetRulesEnabled = onSetRulesEnabled,
            onDeleteRule = onDeleteRule,
            onOpenSyncChooser = onOpenSyncChooser,
            onAddAccount = {
                editingAccount = null
                isAccountDialogOpen = true
            }
        )
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .linearGridBackground()
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LinearColors.HeaderBg)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            LinearIconButton(
                                onClick = onBack,
                                contentColor = LinearColors.TextMain
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "返回",
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Text(
                                text = "同步设置",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.3).sp,
                                color = LinearColors.TextMain
                            )
                        }
                        LinearIconButton(onClick = onRefreshAlbums) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新相册",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = LinearColors.CardBorder)
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { padding ->
            if (state.isLoading) {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = LinearColors.Accent)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item {
                        SyncOverviewCard(
                            state = state,
                            onSetBackgroundTwoWaySyncEnabled = onBackgroundSyncChange,
                            onSetSyncScheduleSettings = onSetSyncScheduleSettings
                        )
                    }
                    item {
                        SyncSafetySettingsCard(
                            settings = state.syncSafetySettings,
                            onChange = onSetSyncSafetySettings,
                            activeTrashCount = state.trashRecords.count { it.isActiveTrash() },
                            onOpenTrashCenter = { isTrashCenterOpen = true },
                            onReviewAllTwoWayRules = onReviewAllTwoWayRules
                        )
                    }
                    state.pendingAuthorizationLog?.let { log ->
                        item {
                            PendingAuthorizationCard(
                                count = log.pendingAuthorization,
                                onResume = { onResumePendingAuthorization(log) }
                            )
                        }
                    }
                    if (state.isSyncing) {
                        item {
                            SyncStatusCard(
                                text = state.syncStatusText ?: "正在同步",
                                progress = state.syncProgress,
                                canCancel = state.syncProgress?.canCancel == true,
                                onCancel = onCancelSync
                            )
                        }
                    }
                    item {
                        SectionHeader(
                            title = "账号",
                            detail = "${state.accounts.size} 个远程账号",
                            action = {
                                LinearDarkPrimarySmallButton(
                                    label = "新增",
                                    icon = Icons.Rounded.Add,
                                    onClick = {
                                        editingAccount = null
                                        isAccountDialogOpen = true
                                    }
                                )
                            }
                        )
                    }
                    if (state.accounts.isEmpty()) {
                        item {
                            EmptyActionCard(
                                title = "还没有同步账号",
                                text = "添加 SMB 或 FTP 账号，连接测试成功后才能保存。",
                                actionText = "添加账号",
                                onClick = {
                                    editingAccount = null
                                    isAccountDialogOpen = true
                                }
                            )
                        }
                    } else {
                        items(state.accounts, key = { it.id }) { account ->
                            AccountCard(
                                account = account,
                                rules = state.rules.filter { it.accountId == account.id },
                                onEditAccount = {
                                    editingAccount = account
                                    isAccountDialogOpen = true
                                },
                                onDeleteAccount = { deletingAccount = account }
                            )
                        }
                    }
                    item {
                        SectionHeader(
                            title = "同步对象",
                            detail = "${state.targets.size} 个相册或目录",
                            action = {
                                LinearWhiteSmallButton(
                                    label = "添加目录",
                                    icon = Icons.Rounded.Folder,
                                    iconTint = LinearColors.Accent,
                                    onClick = { directoryLauncher.launch(null) }
                                )
                            }
                        )
                    }
                    if (state.accounts.isEmpty()) {
                        item {
                            EmptyActionCard(
                                title = "先添加账号",
                                text = "账号准备好后，再给每个相册或本地目录配置远程路径和同步模式。",
                                actionText = "添加账号",
                                onClick = {
                                    editingAccount = null
                                    isAccountDialogOpen = true
                                }
                            )
                        }
                    } else {
                        val albumTargets = state.targets.filter { it.type == SyncTargetType.ALBUM }
                        val directoryTargets = state.targets.filter { it.type == SyncTargetType.LOCAL_DIRECTORY }
                        if (albumTargets.isNotEmpty()) {
                            item { GroupLabel("手机相册") }
                            items(albumTargets, key = { it.id }) { target ->
                                SyncTargetRulesCard(
                                    target = target,
                                    accounts = state.accounts,
                                    rules = state.rules.filter { it.targetId == target.id },
                                    recentLogs = state.recentLogs.filter { it.targetId == target.id },
                                    onSaveRule = onSaveRule,
                                    onSetRulesEnabled = onSetRulesEnabled,
                                    onDeleteRule = onDeleteRule,
                                    onOpenSyncChooser = onOpenSyncChooser,
                                    onOpenDetail = { detailTargetId = target.id }
                                )
                            }
                        }
                        item { GroupLabel("本地目录") }
                        if (directoryTargets.isEmpty()) {
                            item {
                                EmptyActionCard(
                                    title = "还没有本地目录",
                                    text = "选择一个本地文件夹后，可以像相册一样配置远程路径。",
                                    actionText = "添加本地目录",
                                    onClick = { directoryLauncher.launch(null) }
                                )
                            }
                        } else {
                            items(directoryTargets, key = { it.id }) { target ->
                                SyncTargetRulesCard(
                                    target = target,
                                    accounts = state.accounts,
                                    rules = state.rules.filter { it.targetId == target.id },
                                    recentLogs = state.recentLogs.filter { it.targetId == target.id },
                                    onSaveRule = onSaveRule,
                                    onSetRulesEnabled = onSetRulesEnabled,
                                    onDeleteRule = onDeleteRule,
                                    onOpenSyncChooser = onOpenSyncChooser,
                                    onOpenDetail = { detailTargetId = target.id }
                                )
                            }
                        }
                    }
                    item {
                        SectionHeader(
                            title = "最近记录",
                            detail = if (state.recentLogs.isEmpty()) "" else "${state.recentLogs.size.coerceAtMost(50)} 条",
                            action = null
                        )
                    }
                    if (state.recentLogs.isEmpty()) {
                        item {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = LinearColors.CardBg,
                                border = BorderStroke(1.dp, LinearColors.CardBorder)
                            ) {
                                Text(
                                    text = "暂无同步执行记录",
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = LinearColors.TextPlaceholder,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp)
                                )
                            }
                        }
                    } else {
                        items(state.recentLogs, key = { it.id }) { log ->
                            SyncLogCard(
                                log = log,
                                onOpenDetails = { onOpenSyncLogDetails(log) }
                            )
                        }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
}

@Composable
private fun SyncDeletionItemsList(items: List<SyncDeletionItem>) {
    Text("计划回收文件 ${items.size} 个", style = MaterialTheme.typography.titleSmall)
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(
            items = items,
            key = { item -> "${item.ruleId}:${item.side}:${item.sourcePath}" }
        ) { item ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.displayName, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${trashSideLabel(item.side)} · ${item.targetName} · ${formatBytes(item.size)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
                Text(
                    item.sourcePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PendingAuthorizationCard(
    count: Int,
    onResume: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = LinearColors.Danger.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, LinearColors.DangerBorder)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(Icons.Default.Error, contentDescription = null, tint = LinearColors.Danger)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("有 $count 个删除等待确认", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = LinearColors.TextMain)
                Text(
                    "将先重新检查 NAS 和手机当前状态，再打开系统回收站确认。",
                    fontSize = 12.sp,
                    color = LinearColors.TextMuted
                )
            }
            Button(
                onClick = onResume,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = LinearColors.Danger, contentColor = Color.White)
            ) { Text("继续") }
        }
    }
}

@Composable
private fun SyncOverviewCard(
    state: SyncSettingsUiState,
    onSetBackgroundTwoWaySyncEnabled: (Boolean) -> Unit,
    onSetSyncScheduleSettings: (SyncScheduleSettings) -> Unit
) {
    val enabledRules = state.rules.count { it.enabled }
    val recent = state.recentLogs.firstOrNull()
    val cardShape = RoundedCornerShape(18.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 6.dp,
                shape = cardShape,
                ambientColor = Color.Black.copy(alpha = 0.04f),
                spotColor = Color.Black.copy(alpha = 0.05f)
            ),
        shape = cardShape,
        color = LinearColors.CardBg,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(LinearColors.AccentLight),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = LinearColors.Accent
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "远程同步控制台",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LinearColors.TextMain
                    )
                    Text(
                        text = recent?.let { "最近：${syncStatusLabel(it.status)} · ${formatSyncTime(it.createdAt)}" }
                            ?: "配置账号和规则后即可手动同步",
                        fontSize = 12.sp,
                        color = LinearColors.TextMuted
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OverviewMetric("账号", state.accounts.size, highlighted = false, modifier = Modifier.weight(1f))
                OverviewMetric("启用规则", enabledRules, highlighted = false, modifier = Modifier.weight(1f))
                OverviewMetric("同步对象", state.targets.size, highlighted = true, modifier = Modifier.weight(1f))
            }
            HorizontalDivider(thickness = 1.dp, color = LinearColors.Divider)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "后台同步与备份",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = LinearColors.TextMain
                    )
                    Text(
                        text = "每 ${state.syncScheduleSettings.interval.displayLabel()} 在有网络时检查备份和双向规则；移动模式只支持手动执行。",
                        fontSize = 11.5.sp,
                        lineHeight = 16.5.sp,
                        color = LinearColors.TextMuted
                    )
                }
                LinearToggleSwitch(
                    checked = state.backgroundTwoWaySyncEnabled,
                    onCheckedChange = onSetBackgroundTwoWaySyncEnabled
                )
            }
            if (state.backgroundTwoWaySyncEnabled) {
                Text(
                    text = "检查间隔",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = LinearColors.TextMuted
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SyncInterval.entries.forEach { interval ->
                        FilterChip(
                            selected = state.syncScheduleSettings.interval == interval,
                            onClick = {
                                onSetSyncScheduleSettings(state.syncScheduleSettings.copy(interval = interval))
                            },
                            label = { Text(interval.displayLabel()) }
                        )
                    }
                }
                ScheduleToggleRow(
                    label = "仅 Wi-Fi",
                    checked = state.syncScheduleSettings.wifiOnly,
                    onCheckedChange = { enabled ->
                        onSetSyncScheduleSettings(state.syncScheduleSettings.copy(wifiOnly = enabled))
                    }
                )
                ScheduleToggleRow(
                    label = "仅充电时",
                    checked = state.syncScheduleSettings.chargingOnly,
                    onCheckedChange = { enabled ->
                        onSetSyncScheduleSettings(state.syncScheduleSettings.copy(chargingOnly = enabled))
                    }
                )
            }
        }
    }
}

@Composable
private fun SyncSafetySettingsCard(
    settings: SyncSafetySettings,
    onChange: (SyncSafetySettings) -> Unit,
    activeTrashCount: Int,
    onOpenTrashCenter: () -> Unit,
    onReviewAllTwoWayRules: () -> Unit
) {
    val cardShape = RoundedCornerShape(18.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 6.dp,
                shape = cardShape,
                ambientColor = Color.Black.copy(alpha = 0.04f),
                spotColor = Color.Black.copy(alpha = 0.05f)
            ),
        shape = cardShape,
        color = LinearColors.CardBg,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(LinearColors.AccentLight),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = LinearColors.Accent
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "删除保护",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LinearColors.TextMain
                    )
                    Text(
                        text = "批量删除会在执行前暂停，并要求核对实际文件。",
                        fontSize = 12.sp,
                        color = LinearColors.TextMuted
                    )
                }
                LinearToggleSwitch(
                    checked = settings.deletionGuardEnabled,
                    onCheckedChange = { onChange(settings.copy(deletionGuardEnabled = it)) }
                )
            }
            HorizontalDivider(thickness = 1.dp, color = LinearColors.Divider)
            if (settings.deletionGuardEnabled) {
                Column {
                    SafetyNumberRow(
                        label = "单次回收数量上限",
                        value = settings.maxDeleteCount,
                        suffix = "个",
                        canDecrease = settings.maxDeleteCount > SyncSafetySettings.MIN_DELETE_COUNT,
                        canIncrease = settings.maxDeleteCount < SyncSafetySettings.MAX_DELETE_COUNT,
                        onDecrease = {
                            onChange(settings.copy(maxDeleteCount = settings.maxDeleteCount - 5))
                        },
                        onIncrease = {
                            onChange(settings.copy(maxDeleteCount = settings.maxDeleteCount + 5))
                        }
                    )
                    HorizontalDivider(thickness = 1.dp, color = LinearColors.Divider)
                    SafetyNumberRow(
                        label = "单个相册回收比例上限",
                        value = settings.maxDeletePercent,
                        suffix = "%",
                        canDecrease = settings.maxDeletePercent > SyncSafetySettings.MIN_DELETE_PERCENT,
                        canIncrease = settings.maxDeletePercent < SyncSafetySettings.MAX_DELETE_PERCENT,
                        onDecrease = {
                            onChange(settings.copy(maxDeletePercent = settings.maxDeletePercent - 5))
                        },
                        onIncrease = {
                            onChange(settings.copy(maxDeletePercent = settings.maxDeletePercent + 5))
                        }
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "回收内容保留",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = LinearColors.TextMuted
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(LinearColors.DropdownBg)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    SyncTrashRetention.entries.forEach { retention ->
                        val active = settings.trashRetention == retention
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .then(
                                    if (active) {
                                        Modifier.shadow(
                                            elevation = 3.dp,
                                            shape = RoundedCornerShape(8.dp),
                                            ambientColor = Color.Black.copy(alpha = 0.06f),
                                            spotColor = Color.Black.copy(alpha = 0.06f)
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) Color.White else Color.Transparent)
                                .clickable { onChange(settings.copy(trashRetention = retention)) }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = retention.displayLabel(),
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) LinearColors.Accent else LinearColors.TextMuted
                            )
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.025f))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "NAS 和已授权本地目录会按此期限清理；Android 系统相册仍以系统回收站期限为准。",
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                    color = LinearColors.TextMuted
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LinearActionTile(
                    label = "同步回收站 ($activeTrashCount)",
                    icon = Icons.Rounded.History,
                    iconTint = LinearColors.Accent,
                    onClick = onOpenTrashCenter,
                    modifier = Modifier.weight(1f)
                )
                LinearActionTile(
                    label = "检查全部规则",
                    icon = Icons.Rounded.Sync,
                    iconTint = LinearColors.TextMuted,
                    onClick = onReviewAllTwoWayRules,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

private enum class TrashSideFilter { ALL, LOCAL_MEDIA, LOCAL_TREE, REMOTE }

@Composable
private fun SyncTrashCenterDialog(
    records: List<SyncTrashRecordEntity>,
    isActionRunning: Boolean,
    onRestore: (String, TrashRestoreConflictPolicy) -> Unit,
    onPurge: (String) -> Unit,
    onCleanupExpired: () -> Unit,
    onDismiss: () -> Unit
) {
    var sideFilter by remember { mutableStateOf(TrashSideFilter.ALL) }
    var showHistory by remember { mutableStateOf(false) }
    var restoreRecord by remember { mutableStateOf<SyncTrashRecordEntity?>(null) }
    var purgeRecord by remember { mutableStateOf<SyncTrashRecordEntity?>(null) }

    restoreRecord?.let { record ->
        var policy by remember(record.id) { mutableStateOf(TrashRestoreConflictPolicy.KEEP_BOTH) }
        AlertDialog(
            onDismissRequest = { restoreRecord = null },
            title = { Text("恢复 ${record.displayName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("恢复到 ${record.originalPath}", style = MaterialTheme.typography.bodyMedium)
                    Text("目标位置存在同名文件时", style = MaterialTheme.typography.labelLarge)
                    TrashRestoreConflictPolicy.entries.forEach { option ->
                        FilterChip(
                            selected = policy == option,
                            onClick = { policy = option },
                            label = { Text(trashConflictPolicyLabel(option)) }
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isActionRunning,
                    onClick = {
                        onRestore(record.id, policy)
                        restoreRecord = null
                    }
                ) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { restoreRecord = null }) { Text("取消") } }
        )
    }
    if (restoreRecord != null) return

    purgeRecord?.let { record ->
        AlertDialog(
            onDismissRequest = { purgeRecord = null },
            title = { Text("永久清理 ${record.displayName}") },
            text = { Text("清理后无法通过 Slidebox 恢复。此操作只会删除已登记的回收副本。") },
            confirmButton = {
                Button(
                    enabled = !isActionRunning,
                    onClick = {
                        onPurge(record.id)
                        purgeRecord = null
                    }
                ) { Text("永久清理") }
            },
            dismissButton = { TextButton(onClick = { purgeRecord = null }) { Text("取消") } }
        )
    }
    if (purgeRecord != null) return

    val filtered = records.filter { record ->
        val sideMatches = when (sideFilter) {
            TrashSideFilter.ALL -> true
            TrashSideFilter.LOCAL_MEDIA -> record.sideValue() == SyncTrashSide.LOCAL_MEDIA
            TrashSideFilter.LOCAL_TREE -> record.sideValue() == SyncTrashSide.LOCAL_TREE
            TrashSideFilter.REMOTE -> record.sideValue() == SyncTrashSide.REMOTE
        }
        val statusMatches = if (showHistory) !record.isActiveTrash() else record.isActiveTrash()
        sideMatches && statusMatches
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("同步回收站") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TrashSideFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = sideFilter == filter,
                            onClick = { sideFilter = filter },
                            label = { Text(trashSideFilterLabel(filter)) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !showHistory,
                        onClick = { showHistory = false },
                        label = { Text("待处理 ${records.count { it.isActiveTrash() }}") }
                    )
                    FilterChip(
                        selected = showHistory,
                        onClick = { showHistory = true },
                        label = { Text("历史") }
                    )
                }
                if (filtered.isEmpty()) {
                    Text(
                        if (showHistory) "还没有恢复或清理历史。" else "当前没有符合条件的回收项目。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 460.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filtered, key = { it.id }) { record ->
                            SyncTrashRecordRow(
                                record = record,
                                isActionRunning = isActionRunning,
                                onRestore = { restoreRecord = record },
                                onPurge = { purgeRecord = record }
                            )
                            HorizontalDivider()
                        }
                    }
                }
                if (!showHistory) {
                    TextButton(
                        enabled = !isActionRunning,
                        onClick = onCleanupExpired
                    ) { Text("立即清理已到期项目") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable
private fun SyncTrashRecordRow(
    record: SyncTrashRecordEntity,
    isActionRunning: Boolean,
    onRestore: () -> Unit,
    onPurge: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                record.displayName,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            AssistChip(onClick = {}, label = { Text(trashStatusLabel(record.statusValue())) })
        }
        Text(
            "${trashSideLabel(record.sideValue())} · ${record.targetName}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
        )
        Text(
            record.originalPath,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        val lifecycleText = buildString {
            record.trashedAt?.let { trashedAt -> append("回收于 ${formatSyncTime(trashedAt)}") }
            if (record.sideValue() == SyncTrashSide.LOCAL_MEDIA) {
                if (isNotEmpty()) append(" · ")
                append("到期时间由 Android 管理")
            } else {
                record.expiresAt?.let { expiresAt ->
                    if (isNotEmpty()) append(" · ")
                    append("预计 ${formatSyncTime(expiresAt)} 清理")
                }
            }
        }
        if (lifecycleText.isNotBlank()) {
            Text(
                lifecycleText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
            )
        }
        record.lastError?.takeIf { it.isNotBlank() }?.let { error ->
            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (
            record.statusValue() == SyncTrashStatus.AVAILABLE ||
            record.statusValue() == SyncTrashStatus.PENDING_RESTORE_AUTHORIZATION
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !isActionRunning, onClick = onRestore) {
                    Text(
                        if (record.statusValue() == SyncTrashStatus.PENDING_RESTORE_AUTHORIZATION) {
                            "重新核验"
                        } else {
                            "恢复"
                        }
                    )
                }
                if (
                    record.statusValue() == SyncTrashStatus.AVAILABLE &&
                    record.sideValue() != SyncTrashSide.LOCAL_MEDIA
                ) {
                    TextButton(enabled = !isActionRunning, onClick = onPurge) { Text("永久清理") }
                }
            }
        }
    }
}

private fun trashSideFilterLabel(filter: TrashSideFilter): String = when (filter) {
    TrashSideFilter.ALL -> "全部"
    TrashSideFilter.LOCAL_MEDIA -> "手机"
    TrashSideFilter.LOCAL_TREE -> "本地目录"
    TrashSideFilter.REMOTE -> "NAS"
}

private fun trashSideLabel(side: SyncTrashSide?): String = when (side) {
    SyncTrashSide.LOCAL_MEDIA -> "手机系统回收站"
    SyncTrashSide.LOCAL_TREE -> "本地目录回收站"
    SyncTrashSide.REMOTE -> "NAS 回收站"
    null -> "未知位置"
}

private fun trashStatusLabel(status: SyncTrashStatus?): String = when (status) {
    SyncTrashStatus.MOVING -> "移动中"
    SyncTrashStatus.PENDING_AUTHORIZATION -> "待授权"
    SyncTrashStatus.AVAILABLE -> "可恢复"
    SyncTrashStatus.RESTORING -> "恢复中"
    SyncTrashStatus.PENDING_RESTORE_AUTHORIZATION -> "等待恢复授权"
    SyncTrashStatus.PURGING -> "清理中"
    SyncTrashStatus.RESTORED -> "已恢复"
    SyncTrashStatus.PURGED -> "已清理"
    SyncTrashStatus.CANCELLED -> "已取消"
    SyncTrashStatus.MISSING -> "文件缺失"
    SyncTrashStatus.FAILED -> "失败"
    null -> "未知"
}

private fun trashConflictPolicyLabel(policy: TrashRestoreConflictPolicy): String = when (policy) {
    TrashRestoreConflictPolicy.KEEP_BOTH -> "保留两份"
    TrashRestoreConflictPolicy.REPLACE -> "覆盖现有文件"
    TrashRestoreConflictPolicy.SKIP -> "跳过恢复"
}

@Composable
private fun SafetyNumberRow(
    label: String,
    value: Int,
    suffix: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = LinearColors.TextMain
        )
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color.White,
            border = BorderStroke(1.dp, LinearColors.CardBorder)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(Color.Black.copy(alpha = 0.015f))
                        .alpha(if (canDecrease) 1f else 0.35f)
                        .clickable(enabled = canDecrease, onClick = onDecrease),
                    contentAlignment = Alignment.Center
                ) {
                    Text("−", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = LinearColors.TextMuted)
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(30.dp)
                        .background(LinearColors.Divider)
                )
                Text(
                    text = "$value$suffix",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = LinearColors.TextMain,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .widthIn(min = 52.dp)
                        .padding(horizontal = 6.dp)
                )
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(30.dp)
                        .background(LinearColors.Divider)
                )
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .background(Color.Black.copy(alpha = 0.015f))
                        .alpha(if (canIncrease) 1f else 0.35f)
                        .clickable(enabled = canIncrease, onClick = onIncrease),
                    contentAlignment = Alignment.Center
                ) {
                    Text("+", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = LinearColors.TextMuted)
                }
            }
        }
    }
}

@Composable
private fun ScheduleToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = LinearColors.TextMain)
        LinearToggleSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun SyncInterval.displayLabel(): String = when (this) {
    SyncInterval.EVERY_15_MINUTES -> "15 分钟"
    SyncInterval.EVERY_30_MINUTES -> "30 分钟"
    SyncInterval.EVERY_HOUR -> "1 小时"
    SyncInterval.EVERY_6_HOURS -> "6 小时"
}

@Composable
private fun OverviewMetric(
    label: String,
    value: Int,
    highlighted: Boolean,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                if (highlighted) {
                    Brush.linearGradient(
                        listOf(Color.White.copy(alpha = 0.94f), LinearColors.AccentSurfaceEnd)
                    )
                } else {
                    SolidColor(Color.White.copy(alpha = 0.74f))
                }
            )
            .border(
                BorderStroke(
                    1.dp,
                    if (highlighted) LinearColors.AccentBorder else LinearColors.Divider
                ),
                shape
            )
            .padding(horizontal = 10.dp, vertical = 11.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = value.toString(),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = if (highlighted) LinearColors.Accent else LinearColors.TextMain,
                lineHeight = 22.sp
            )
            Text(
                text = label,
                fontSize = 11.sp,
                color = LinearColors.TextMuted
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, detail: String, action: (@Composable () -> Unit)?) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
                color = LinearColors.TextMain
            )
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = LinearColors.TextMuted
                )
            }
        }
        action?.invoke()
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = LinearColors.Accent,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp)
    )
}

@Composable
private fun EmptyActionCard(title: String, text: String, actionText: String?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.58f))
            .drawBehind {
                val stroke = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                )
                drawRoundRect(
                    color = Color.Black.copy(alpha = 0.14f),
                    cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                    style = stroke
                )
            }
            .padding(horizontal = 16.dp, vertical = 15.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LinearColors.TextMain
                )
                Text(
                    text = text,
                    fontSize = 11.5.sp,
                    lineHeight = 16.5.sp,
                    color = LinearColors.TextMuted
                )
            }
            if (actionText != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(LinearColors.AccentLight)
                        .clickable(onClick = onClick)
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = actionText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LinearColors.Accent
                    )
                }
            }
        }
    }
}

@Composable
private fun LinearToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(width = 44.dp, height = 24.dp)
            .clip(CircleShape)
            .background(if (checked) LinearColors.Accent else Color.Black.copy(alpha = 0.12f))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { onCheckedChange(!checked) }
            )
            .padding(2.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .shadow(2.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

@Composable
private fun LinearActionTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(11.dp)
    Surface(
        modifier = modifier
            .shadow(3.dp, shape, ambientColor = Color.Black.copy(alpha = 0.03f), spotColor = Color.Black.copy(alpha = 0.04f))
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = Color.White,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = iconTint)
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = LinearColors.TextMain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LinearDarkPrimarySmallButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(9.dp)
    Surface(
        modifier = Modifier
            .shadow(4.dp, shape, ambientColor = Color.Black.copy(alpha = 0.14f), spotColor = Color.Black.copy(alpha = 0.14f))
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = LinearColors.TextMain
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
            Text(text = label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color.White)
        }
    }
}

@Composable
private fun LinearWhiteSmallButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(9.dp)
    Surface(
        modifier = Modifier
            .shadow(3.dp, shape, ambientColor = Color.Black.copy(alpha = 0.03f), spotColor = Color.Black.copy(alpha = 0.04f))
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = Color.White,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = iconTint)
            Text(text = label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = LinearColors.TextMain)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountEditorDialog(
    account: SyncAccount?,
    isTesting: Boolean,
    onDismiss: () -> Unit,
    onTestAccount: (SyncAccountDraft) -> Unit,
    onSaveAccount: (SyncAccountDraft) -> Unit
) {
    var protocol by remember(account?.id) { mutableStateOf(account?.protocol ?: SyncProtocol.SMB) }
    var name by remember(account?.id) { mutableStateOf(account?.name.orEmpty()) }
    var host by remember(account?.id) { mutableStateOf(account?.host.orEmpty()) }
    var port by remember(account?.id) { mutableStateOf((account?.port ?: 445).toString()) }
    var share by remember(account?.id) { mutableStateOf(account?.share.orEmpty()) }
    var domain by remember(account?.id) { mutableStateOf(account?.domain.orEmpty()) }
    var username by remember(account?.id) { mutableStateOf(account?.username.orEmpty()) }
    var password by remember(account?.id) { mutableStateOf(account?.password.orEmpty()) }
    var passwordEndpoint by remember(account?.id) {
        mutableStateOf(account?.let { SyncRemoteEndpointIdentity.from(it) })
    }
    var remoteRoot by remember(account?.id) { mutableStateOf(account?.defaultRemoteRoot ?: "/") }
    var showPassword by remember(account?.id) { mutableStateOf(false) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun draft() = SyncAccountDraft(
        id = account?.id,
        name = name,
        protocol = protocol,
        host = host,
        port = port.toIntOrNull() ?: 0,
        share = share,
        domain = domain,
        username = username,
        password = password,
        passwordEndpoint = passwordEndpoint,
        defaultRemoteRoot = remoteRoot
    )

    fun clearStalePassword() {
        if (!draft().credentialsMatch()) {
            password = ""
            passwordEndpoint = null
            showPassword = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFFFCFCFC),
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        scrimColor = Color(0xFF111111).copy(alpha = 0.38f),
        dragHandle = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 40.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.Black.copy(alpha = 0.14f))
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (account == null) "新增同步账号" else "编辑同步账号",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.3).sp,
                        color = LinearColors.TextMain
                    )
                    Text(
                        text = "连接测试通过后即可保存配置",
                        fontSize = 11.5.sp,
                        color = LinearColors.TextMuted
                    )
                }
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.045f))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        modifier = Modifier.size(16.dp),
                        tint = LinearColors.TextMuted
                    )
                }
            }

            HorizontalDivider(thickness = 1.dp, color = LinearColors.CardBorder)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.045f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ProtocolSegmentItem(
                        label = "SMB / CIFS",
                        selected = protocol == SyncProtocol.SMB,
                        onClick = {
                            protocol = SyncProtocol.SMB
                            if (port.isBlank() || port == "21") port = "445"
                            clearStalePassword()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    ProtocolSegmentItem(
                        label = "FTP",
                        selected = protocol == SyncProtocol.FTP,
                        onClick = {
                            protocol = SyncProtocol.FTP
                            if (port.isBlank() || port == "445") port = "21"
                            clearStalePassword()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (protocol == SyncProtocol.FTP) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(LinearColors.Danger.copy(alpha = 0.08f))
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = "当前 FTP 连接未加密，账号密码和文件内容可能被网络中的其他设备看到，仅建议在可信局域网使用。",
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = LinearColors.Danger
                        )
                    }
                }

                LinearFormField(
                    label = "账号名称",
                    value = name,
                    onValueChange = { name = it },
                    placeholder = "例如：客厅 NAS / 个人服务器"
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LinearFormField(
                        label = "服务器地址",
                        value = host,
                        onValueChange = { host = it; clearStalePassword() },
                        placeholder = "IP 或主机名",
                        monospace = true,
                        modifier = Modifier.weight(1f)
                    )
                    LinearFormField(
                        label = "端口",
                        value = port,
                        onValueChange = { port = it; clearStalePassword() },
                        placeholder = if (protocol == SyncProtocol.SMB) "445" else "21",
                        monospace = true,
                        keyboardType = KeyboardType.Number,
                        modifier = Modifier.width(92.dp)
                    )
                }

                FormGroupDivider("路径与共享")

                if (protocol == SyncProtocol.SMB) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LinearFormField(
                            label = "共享名",
                            value = share,
                            onValueChange = { share = it; clearStalePassword() },
                            placeholder = "Photos",
                            monospace = true,
                            modifier = Modifier.weight(1f)
                        )
                        LinearFormField(
                            label = "域名",
                            optionalTag = "可选",
                            value = domain,
                            onValueChange = { domain = it; clearStalePassword() },
                            placeholder = "WORKGROUP",
                            monospace = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                LinearFormField(
                    label = "默认远程目录",
                    value = remoteRoot,
                    onValueChange = { remoteRoot = it },
                    placeholder = "/",
                    monospace = true
                )

                FormGroupDivider("身份验证")

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LinearFormField(
                        label = "用户名",
                        value = username,
                        onValueChange = { username = it; clearStalePassword() },
                        placeholder = "admin",
                        monospace = true,
                        modifier = Modifier.weight(1f)
                    )
                    LinearFormField(
                        label = "密码",
                        value = password,
                        onValueChange = {
                            password = it
                            passwordEndpoint = if (it.isEmpty()) null else SyncRemoteEndpointIdentity.from(draft())
                        },
                        placeholder = if (account != null && passwordEndpoint == null) "请重新输入" else "••••••••",
                        monospace = true,
                        isPassword = true,
                        passwordVisible = showPassword,
                        onTogglePasswordVisibility = { showPassword = !showPassword },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(thickness = 1.dp, color = LinearColors.CardBorder)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.88f))
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .width(116.dp)
                        .height(44.dp)
                        .alpha(if (isTesting) 0.55f else 1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !isTesting, onClick = { onTestAccount(draft()) }),
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, LinearColors.CardBorder)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NetworkCheck,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = LinearColors.Accent
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "测试连接",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = LinearColors.TextMain
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .alpha(if (isTesting) 0.7f else 1f)
                        .shadow(
                            elevation = 6.dp,
                            shape = RoundedCornerShape(12.dp),
                            ambientColor = Color.Black.copy(alpha = 0.16f),
                            spotColor = Color.Black.copy(alpha = 0.16f)
                        )
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !isTesting, onClick = { onSaveAccount(draft()) }),
                    shape = RoundedCornerShape(12.dp),
                    color = LinearColors.TextMain
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "测试中...",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = Color.White
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "测试并保存",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProtocolSegmentItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .then(
                if (selected) {
                    Modifier.shadow(
                        elevation = 3.dp,
                        shape = RoundedCornerShape(9.dp),
                        ambientColor = Color.Black.copy(alpha = 0.06f),
                        spotColor = Color.Black.copy(alpha = 0.06f)
                    )
                } else {
                    Modifier
                }
            )
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) Color.White else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(LinearColors.Accent)
                )
            }
            Text(
                text = label,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) LinearColors.TextMain else LinearColors.TextMuted
            )
        }
    }
}

@Composable
private fun FormGroupDivider(title: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.3.sp,
            color = LinearColors.TextPlaceholder
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 1.dp,
            color = LinearColors.Divider
        )
    }
}

@Composable
private fun LinearFormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    optionalTag: String? = null,
    monospace: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    isPassword: Boolean = false,
    passwordVisible: Boolean = false,
    onTogglePasswordVisibility: (() -> Unit)? = null
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(11.dp)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = LinearColors.TextMuted
            )
            if (!optionalTag.isNullOrBlank()) {
                Text(
                    text = optionalTag,
                    fontSize = 10.5.sp,
                    color = LinearColors.TextPlaceholder
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(shape)
                .background(if (focused) Color.White else LinearColors.CardBg)
                .border(
                    width = if (focused) 1.5.dp else 1.dp,
                    color = if (focused) LinearColors.Accent else LinearColors.CardBorder,
                    shape = shape
                )
                .padding(horizontal = 13.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            fontSize = 13.sp,
                            color = LinearColors.TextPlaceholder,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = if (monospace) 13.sp else 13.5.sp,
                            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                            color = LinearColors.TextMain
                        ),
                        cursorBrush = SolidColor(LinearColors.Accent),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                        visualTransformation = if (isPassword && !passwordVisible) {
                            PasswordVisualTransformation()
                        } else {
                            VisualTransformation.None
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focused = it.isFocused }
                    )
                }
                if (isPassword && onTogglePasswordVisibility != null) {
                    Icon(
                        imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .size(16.dp)
                            .clickable(onClick = onTogglePasswordVisibility),
                        tint = LinearColors.TextPlaceholder
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountCard(
    account: SyncAccount,
    rules: List<SyncRule>,
    onEditAccount: () -> Unit,
    onDeleteAccount: () -> Unit
) {
    val enabledRules = rules.count { it.enabled }
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(4.dp, shape, ambientColor = Color.Black.copy(alpha = 0.04f), spotColor = Color.Black.copy(alpha = 0.04f)),
        shape = shape,
        color = LinearColors.CardBg,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(account.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = LinearColors.TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(LinearColors.AccentLight)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(account.protocol.name, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = LinearColors.Accent)
                    }
                }
                Text("${account.host}:${account.port}", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = LinearColors.TextMuted)
                Text("$enabledRules 个启用规则", fontSize = 11.5.sp, color = LinearColors.TextPlaceholder)
            }
            IconButton(onClick = onEditAccount) { Icon(Icons.Default.Edit, contentDescription = "编辑账号", tint = LinearColors.TextMuted) }
            IconButton(onClick = onDeleteAccount) { Icon(Icons.Default.Delete, contentDescription = "删除账号", tint = LinearColors.Danger) }
        }
    }
}

@Composable
private fun SyncTargetRulesCard(
    target: SyncTarget,
    accounts: List<SyncAccount>,
    rules: List<SyncRule>,
    recentLogs: List<SyncLogEntity>,
    onSaveRule: (String, SyncTarget, String, SyncMode, SyncConflictPolicy, Boolean) -> Unit,
    onSetRulesEnabled: (String, Boolean) -> Unit,
    onDeleteRule: (String, String) -> Unit,
    onOpenSyncChooser: (SyncTarget) -> Unit,
    onOpenDetail: () -> Unit = {}
) {
    var expanded by remember(target.id) { mutableStateOf(false) }
    val enabledRules = rules.count { it.enabled }
    val lastLog = recentLogs.firstOrNull()
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(4.dp, shape, ambientColor = Color.Black.copy(alpha = 0.04f), spotColor = Color.Black.copy(alpha = 0.04f))
            .clip(shape)
            .clickable(onClick = onOpenDetail),
        shape = shape,
        color = LinearColors.CardBg,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    if (target.type == SyncTargetType.ALBUM) Icons.Default.PhotoLibrary else Icons.Default.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(target.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        buildString {
                            append("$enabledRules/${accounts.size} 个账号已启用")
                            if (lastLog != null) append(" · 最近 ${syncStatusLabel(lastLog.status)} ${formatSyncTime(lastLog.createdAt)}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                ElevatedButton(enabled = enabledRules > 0, onClick = { onOpenSyncChooser(target) }) {
                    Icon(Icons.Default.Sync, contentDescription = null)
                    Text("同步", modifier = Modifier.padding(start = 6.dp))
                }
                IconButton(onClick = { expanded = !expanded }) {
                    Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = if (expanded) "收起规则" else "展开规则")
                }
            }
            if (rules.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        enabled = rules.any { !it.enabled },
                        onClick = { onSetRulesEnabled(target.id, true) },
                        modifier = Modifier.weight(1f)
                    ) { Text("全部启用") }
                    OutlinedButton(
                        enabled = rules.any { it.enabled },
                        onClick = { onSetRulesEnabled(target.id, false) },
                        modifier = Modifier.weight(1f)
                    ) { Text("全部暂停") }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rules.isEmpty()) {
                    AssistChip(onClick = {}, label = { Text("未配置规则") })
                } else {
                    rules.sortedBy { it.targetName }.forEach { rule ->
                        AssistChip(
                            onClick = {},
                            label = {
                                Text(buildString {
                                    append(accountName(accounts, rule.accountId))
                                    append(" · ")
                                    append(modeLabel(rule.mode))
                                    if (rule.mode == SyncMode.TWO_WAY) append(" · ${rule.conflictPolicy.toDisplayLabel()}")
                                    if (!rule.enabled) append(" · 停用")
                                })
                            }
                        )
                    }
                }
            }
            if (expanded) {
                HorizontalDivider()
                accounts.forEachIndexed { index, account ->
                    val rule = rules.firstOrNull { it.accountId == account.id }
                    AccountRuleRow(account, target, rule, onSaveRule, onDeleteRule)
                    if (index != accounts.lastIndex) HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun AccountRuleRow(
    account: SyncAccount,
    target: SyncTarget,
    rule: SyncRule?,
    onSaveRule: (String, SyncTarget, String, SyncMode, SyncConflictPolicy, Boolean) -> Unit,
    onDeleteRule: (String, String) -> Unit
) {
    var enabled by remember(rule?.id, account.id, target.id) { mutableStateOf(rule?.enabled ?: false) }
    var remotePath by remember(rule?.id, account.id, target.id) {
        mutableStateOf(rule?.remotePath ?: account.defaultRemoteRoot?.trimEnd('/')?.plus("/${target.name}") ?: "/${target.name}")
    }
    var mode by remember(rule?.id, account.id, target.id) { mutableStateOf(rule?.mode ?: SyncMode.PHONE_TO_REMOTE_BACKUP) }
    var conflictPolicy by remember(rule?.id, account.id, target.id) {
        mutableStateOf(rule?.conflictPolicy ?: SyncConflictPolicy.KEEP_BOTH)
    }
    var showDeleteConfirmation by remember(rule?.id, account.id, target.id) { mutableStateOf(false) }

    if (showDeleteConfirmation && rule != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            icon = { Icon(Icons.Default.Delete, contentDescription = null) },
            title = { Text("删除同步规则") },
            text = { Text("删除 ${account.name} 与 ${target.name} 的规则？已有同步快照也会一并清理。") },
            confirmButton = {
                Button(onClick = {
                    showDeleteConfirmation = false
                    onDeleteRule(account.id, target.id)
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirmation = false }) { Text("取消") } }
        )
    }

    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(account.name, style = MaterialTheme.typography.titleSmall)
                Text("${account.protocol.name} · 建议路径 ${account.defaultRemoteRoot ?: "/"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.64f))
            }
            Switch(checked = enabled, onCheckedChange = { enabled = it })
        }
        OutlinedTextField(
            value = remotePath,
            onValueChange = { remotePath = it },
            label = { Text("远程目录或路径模板") },
            supportingText = { Text("可用 {album}、{account}、{date}，例如 /Backup/{account}/{album}/{date}") },
            modifier = Modifier.fillMaxWidth()
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = mode == SyncMode.PHONE_TO_REMOTE_BACKUP, onClick = { mode = SyncMode.PHONE_TO_REMOTE_BACKUP }, label = { Text("备份到 NAS") })
            FilterChip(selected = mode == SyncMode.REMOTE_TO_PHONE_BACKUP, onClick = { mode = SyncMode.REMOTE_TO_PHONE_BACKUP }, label = { Text("备份到手机") })
            FilterChip(selected = mode == SyncMode.PHONE_TO_REMOTE_MOVE, onClick = { mode = SyncMode.PHONE_TO_REMOTE_MOVE }, label = { Text("移动到 NAS") })
            FilterChip(selected = mode == SyncMode.REMOTE_TO_PHONE_MOVE, onClick = { mode = SyncMode.REMOTE_TO_PHONE_MOVE }, label = { Text("移动到手机") })
            FilterChip(selected = mode == SyncMode.TWO_WAY, onClick = { mode = SyncMode.TWO_WAY }, label = { Text("双向同步") })
        }
        if (mode == SyncMode.TWO_WAY) {
            Text("冲突处理", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SyncConflictPolicy.entries.forEach { policy ->
                    FilterChip(
                        selected = conflictPolicy == policy,
                        onClick = { conflictPolicy = policy },
                        label = { Text(policy.toDisplayLabel()) }
                    )
                }
            }
            Text(
                conflictPolicy.toDescription(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
            )
        }
        rule?.let { savedRule ->
            val health = SyncRuleHealthChecker.check(savedRule, account.name)
            if (health.errors.isNotEmpty() || health.warnings.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    health.errors.forEach { error ->
                        Text(
                            "阻断：${error.message}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    health.warnings.forEach { warning ->
                        Text(
                            "提示：$warning",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                        )
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSaveRule(account.id, target, remotePath, mode, conflictPolicy, enabled) }) {
                Text("保存规则")
            }
            if (rule != null) {
                OutlinedButton(onClick = { showDeleteConfirmation = true }) {
                    Icon(Icons.Default.Delete, contentDescription = null)
                    Text("删除", modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun SummaryChip(label: String, value: Int) {
    AssistChip(onClick = {}, label = { Text("$label $value") })
}

@Composable
private fun SyncConflictPreviewSection(
    items: List<SyncConflictItem>,
    selectedPolicies: Map<String, SyncConflictPolicy>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onPolicySelected: (String, SyncConflictPolicy) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("冲突文件 ${items.size} 个", style = MaterialTheme.typography.titleSmall)
                Text(
                    "可为本次同步逐个选择处理方式；未修改的文件使用规则默认策略。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f)
                )
            }
            TextButton(onClick = onToggle) {
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "收起冲突文件" else "展开冲突文件"
                )
                Text(if (expanded) "收起" else "查看", modifier = Modifier.padding(start = 4.dp))
            }
        }
        if (expanded) {
            LazyColumn(
                modifier = Modifier.heightIn(max = 260.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = items.take(MAX_CONFLICT_ITEMS_IN_PREVIEW),
                    key = { "${it.ruleId}:${it.relativePath ?: it.displayName}" }
                ) { item ->
                    SyncConflictPreviewRow(
                        item = item,
                        selectedPolicy = selectedPolicies[item.selectionKey] ?: item.policy,
                        onPolicySelected = { policy -> onPolicySelected(item.selectionKey, policy) }
                    )
                }
            }
            if (items.size > MAX_CONFLICT_ITEMS_IN_PREVIEW) {
                Text(
                    "还有 ${items.size - MAX_CONFLICT_ITEMS_IN_PREVIEW} 个冲突文件未展开。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f)
                )
            }
        }
    }
}

@Composable
private fun SyncConflictPreviewRow(
    item: SyncConflictItem,
    selectedPolicy: SyncConflictPolicy,
    onPolicySelected: (SyncConflictPolicy) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                item.displayName,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            AssistChip(onClick = {}, label = { Text(selectedPolicy.toDisplayLabel()) })
        }
        item.relativePath?.takeIf { it.isNotBlank() && it != item.displayName }?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            selectedPolicy.toDescription(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SyncConflictPolicy.entries.forEach { policy ->
                FilterChip(
                    selected = selectedPolicy == policy,
                    onClick = { onPolicySelected(policy) },
                    label = { Text(policy.toDisplayLabel()) }
                )
            }
        }
    }
}

private const val MAX_CONFLICT_ITEMS_IN_PREVIEW = 50

@Composable
private fun SyncStatusCard(
    text: String,
    progress: SyncProgress?,
    canCancel: Boolean,
    onCancel: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Color.White.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, LinearColors.AccentBorder)
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(text, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    progress?.currentFileName?.takeIf { it.isNotBlank() }?.let { fileName ->
                        Text(fileName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (canCancel) {
                    TextButton(onClick = onCancel) { Text("取消") }
                }
            }
            progress?.let { state ->
                val fraction = if (state.totalOps > 0) {
                    (state.completedOps.toFloat() / state.totalOps).coerceIn(0f, 1f)
                } else {
                    0f
                }
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    buildString {
                        if (state.totalOps > 0) append("操作 ${state.completedOps}/${state.totalOps}")
                        if (state.totalBytes > 0) {
                            if (isNotEmpty()) append(" · ")
                            append("数据 ${formatBytes(state.completedBytes)}/${formatBytes(state.totalBytes)}")
                        }
                    }.ifBlank { "正在准备操作" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                )
            }
        }
    }
}

@Composable
private fun SyncLogCard(log: SyncLogEntity, onOpenDetails: () -> Unit) {
    val message = log.message?.takeIf { it.isNotBlank() }
    var expanded by remember(log.id) { mutableStateOf(false) }
    val canExpand = message?.contains('\n') == true || (message?.length ?: 0) > 96
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(4.dp, shape, ambientColor = Color.Black.copy(alpha = 0.04f), spotColor = Color.Black.copy(alpha = 0.04f)),
        shape = shape,
        color = LinearColors.CardBg,
        border = BorderStroke(1.dp, LinearColors.CardBorder)
    ) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(if (log.status == "COMPLETED") Icons.Default.History else Icons.Default.SyncProblem, contentDescription = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(syncStatusLabel(log.status), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(formatSyncTime(log.createdAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f))
                }
                Text(
                    SyncPlanSummary(
                        uploads = log.uploads,
                        downloads = log.downloads,
                        localTrash = log.localTrash,
                        remoteTrash = log.remoteTrash,
                        deletes = log.deletes,
                        conflicts = log.conflicts,
                        skipped = log.skipped,
                        pendingAuthorization = log.pendingAuthorization
                    ).toSlashSeparatedText(),
                    style = MaterialTheme.typography.bodySmall
                )
                message?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (canExpand) {
                        TextButton(onClick = { expanded = !expanded }) {
                            Icon(
                                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null
                            )
                            Text(if (expanded) "收起明细" else "查看明细", modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                }
                TextButton(onClick = onOpenDetails) {
                    Icon(Icons.Default.History, contentDescription = null)
                    Text("文件明细", modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun SyncLogDetailsDialog(
    log: SyncLogEntity,
    details: List<SyncLogDetailEntity>,
    onPrepareRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    var conflictsOnly by remember(log.id) { mutableStateOf(false) }
    val conflictCount = details.count { it.operationType == "CONFLICT_COPY" }
    val visibleDetails = if (conflictsOnly) {
        details.filter { it.operationType == "CONFLICT_COPY" }
    } else {
        details
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.History, contentDescription = null) },
        title = { Text("${syncStatusLabel(log.status)}明细") },
        text = {
            if (details.isEmpty()) {
                Text("这条记录没有文件级失败、跳过、待授权或冲突明细。")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (conflictCount > 0) {
                        FilterChip(
                            selected = conflictsOnly,
                            onClick = { conflictsOnly = !conflictsOnly },
                            label = { Text(if (conflictsOnly) "显示全部明细" else "仅看冲突文件 $conflictCount") }
                        )
                    }
                    if (visibleDetails.isEmpty()) {
                        Text("没有符合当前筛选条件的文件。")
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 420.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(visibleDetails, key = { it.id }) { detail ->
                                SyncLogDetailRow(detail)
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (details.isNotEmpty()) {
                TextButton(onClick = onPrepareRetry) { Text("检查重试") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable
private fun SyncLogDetailRow(detail: SyncLogDetailEntity) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            if (detail.operationType == "CONFLICT_COPY") {
                "冲突 · ${detail.displayName} · ${syncDetailStatusLabel(detail.status)}"
            } else {
                "${syncDetailStatusLabel(detail.status)} · ${detail.displayName}"
            },
            style = MaterialTheme.typography.titleSmall
        )
        Text(
            listOf(detail.targetName, detail.accountName ?: detail.accountId, syncDetailOperationLabel(detail.operationType))
                .filter { it.isNotBlank() }
                .joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f)
        )
        detail.message?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (detail.operationType == "CONFLICT_COPY") {
            Text(
                "手机和 NAS 在上次快照之后都发生了变化；本次结果按该同步规则的冲突策略执行。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
            )
        }
        listOfNotNull(
            detail.sourcePath?.takeIf { it.isNotBlank() }?.let { "源：$it" },
            detail.destinationPath?.takeIf { it.isNotBlank() }?.let { "目标：$it" }
        ).takeIf { it.isNotEmpty() }?.let { paths ->
            Text(
                paths.joinToString("\n"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun syncRunText(result: SyncRunResult): String {
    return result.toDisplayText()
}

private fun syncStatusLabel(status: String): String = when (status) {
    "COMPLETED" -> "同步完成"
    "FAILED" -> "同步失败"
    "AWAITING_DELETION_APPROVAL" -> "等待删除确认"
    "RUNNING" -> "同步中"
    else -> status
}

private fun syncDetailStatusLabel(status: String): String = when (status) {
    "FAILED" -> "失败"
    "SKIPPED" -> "未执行"
    "CANCELLED" -> "已取消"
    "PENDING_AUTHORIZATION" -> "待授权"
    "SUCCESS" -> "成功"
    else -> status
}

private fun syncDetailOperationLabel(operationType: String): String = when (operationType) {
    "UPLOAD_LOCAL_TO_REMOTE" -> "上传"
    "DOWNLOAD_REMOTE_TO_LOCAL" -> "下载"
    "TRASH_LOCAL" -> "本地回收"
    "TRASH_REMOTE" -> "远程回收"
    "WRITE_SNAPSHOT" -> "写入快照"
    "CONFLICT_COPY" -> "冲突副本"
    else -> operationType
}

private fun modeLabel(mode: SyncMode): String = when (mode) {
    SyncMode.PHONE_TO_REMOTE_BACKUP -> "备份到 NAS"
    SyncMode.REMOTE_TO_PHONE_BACKUP -> "备份到手机"
    SyncMode.PHONE_TO_REMOTE_MOVE -> "移动到 NAS"
    SyncMode.REMOTE_TO_PHONE_MOVE -> "移动到手机"
    SyncMode.TWO_WAY -> "双向同步"
}

private fun accountName(accounts: List<SyncAccount>, accountId: String): String =
    accounts.firstOrNull { it.id == accountId }?.name ?: "未知账号"

private fun formatSyncTime(timestamp: Long): String = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
