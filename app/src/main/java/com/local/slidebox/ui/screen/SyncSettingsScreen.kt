package com.local.slidebox.ui.screen

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.db.SyncLogEntity
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncAccountDraft
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncProtocol
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncTarget
import com.local.slidebox.data.sync.SyncRunResult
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
    onSaveRule: (String, SyncTarget, String, SyncMode, Boolean) -> Unit,
    onAddDirectory: (String, android.net.Uri) -> Unit,
    onOpenSyncChooser: (SyncTarget) -> Unit,
    onDismissSyncChooser: () -> Unit,
    onPreviewSyncTarget: (String?) -> Unit,
    onConfirmSyncTarget: () -> Unit,
    onClearSyncPreview: () -> Unit,
    onClearSyncResult: () -> Unit,
    onClearMessages: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val directoryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            onAddDirectory("", uri)
        }
    }

    LaunchedEffect(state.message, state.error) {
        val text = state.error ?: state.message
        if (text != null) {
            snackbarHostState.showSnackbar(text)
            onClearMessages()
        }
    }

    state.selectedSyncTarget?.takeIf { state.syncPreview == null }?.let { target ->
        AlertDialog(
            onDismissRequest = onDismissSyncChooser,
            title = { Text("同步 ${target.name}") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.syncAccounts.size > 1) {
                        item {
                            Button(onClick = { onPreviewSyncTarget(null) }, modifier = Modifier.fillMaxWidth()) {
                                Text("全部账号同步")
                            }
                        }
                    }
                    items(state.syncAccounts, key = { it.id }) { account ->
                        Button(onClick = { onPreviewSyncTarget(account.id) }, modifier = Modifier.fillMaxWidth()) {
                            Text("使用 ${account.name}")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismissSyncChooser) { Text("取消") } }
        )
    }

    state.syncPreview?.let { preview ->
        val summary = preview.summary
        AlertDialog(
            onDismissRequest = onClearSyncPreview,
            title = { Text("确认同步") },
            text = {
                Text(
                    "将上传 ${summary.uploads}，下载 ${summary.downloads}，本地进回收站 ${summary.localTrash}，远程进回收站 ${summary.remoteTrash}，冲突 ${summary.conflicts}。" +
                        if (preview.warnings.isNotEmpty()) "\n${preview.warnings.joinToString("\n")}" else ""
                )
            },
            confirmButton = { Button(onClick = onConfirmSyncTarget) { Text("开始同步") } },
            dismissButton = { TextButton(onClick = onClearSyncPreview) { Text("取消") } }
        )
    }

    state.lastSyncResult?.let { result ->
        AlertDialog(
            onDismissRequest = onClearSyncResult,
            title = { Text("同步结果") },
            text = { Text(syncRunText(result)) },
            confirmButton = { TextButton(onClick = onClearSyncResult) { Text("确定") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("同步设置") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") } },
                actions = { IconButton(onClick = onRefreshAlbums) { Icon(Icons.Default.Refresh, contentDescription = "刷新相册") } }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        if (state.isLoading) {
            Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item { AccountEditor(isTesting = state.isTesting, onTestAccount = onTestAccount, onSaveAccount = onSaveAccount) }
                if (state.isSyncing) {
                    item { SyncStatusCard(state.syncStatusText ?: "正在同步") }
                }
                item { SectionTitle("已保存账号") }
                if (state.accounts.isEmpty()) {
                    item { Text("还没有同步账号。添加 SMB 或 FTP 账号并测试成功后才能保存。") }
                } else {
                    items(state.accounts, key = { it.id }) { account -> AccountCard(account, onDeleteAccount) }
                }
                item { SectionTitle("同步对象") }
                item {
                    Button(onClick = { directoryLauncher.launch(null) }) {
                        Icon(Icons.Default.Folder, contentDescription = null)
                        Text("添加本地目录", modifier = Modifier.padding(start = 8.dp))
                    }
                }
                if (state.accounts.isEmpty()) {
                    item { Text("请先添加账号，再配置每个相册或目录的远程位置。") }
                } else {
                    items(state.targets, key = { it.id }) { target ->
                        SyncTargetRulesCard(
                            target = target,
                            accounts = state.accounts,
                            rules = state.rules.filter { it.targetId == target.id },
                            onSaveRule = onSaveRule,
                            onOpenSyncChooser = onOpenSyncChooser
                        )
                    }
                }
                item { SectionTitle("最近同步") }
                if (state.recentLogs.isEmpty()) {
                    item { Text("还没有同步记录。") }
                } else {
                    items(state.recentLogs, key = { it.id }) { log -> SyncLogCard(log) }
                }
            }
        }
    }
}

@Composable
private fun AccountEditor(
    isTesting: Boolean,
    onTestAccount: (SyncAccountDraft) -> Unit,
    onSaveAccount: (SyncAccountDraft) -> Unit
) {
    var protocol by remember { mutableStateOf(SyncProtocol.SMB) }
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("445") }
    var share by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var remoteRoot by remember { mutableStateOf("/") }

    fun draft() = SyncAccountDraft(
        name = name,
        protocol = protocol,
        host = host,
        port = port.toIntOrNull() ?: if (protocol == SyncProtocol.SMB) 445 else 21,
        share = share,
        domain = domain,
        username = username,
        password = password,
        defaultRemoteRoot = remoteRoot
    )

    Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("添加同步账号", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = protocol == SyncProtocol.SMB, onClick = { protocol = SyncProtocol.SMB; port = "445" }, label = { Text("SMB") })
                FilterChip(selected = protocol == SyncProtocol.FTP, onClick = { protocol = SyncProtocol.FTP; port = "21" }, label = { Text("FTP") })
            }
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("账号名称") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("服务器地址") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = port, onValueChange = { port = it }, label = { Text("端口") }, modifier = Modifier.fillMaxWidth())
            if (protocol == SyncProtocol.SMB) {
                OutlinedTextField(value = share, onValueChange = { share = it }, label = { Text("共享名") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = domain, onValueChange = { domain = it }, label = { Text("域名，可选") }, modifier = Modifier.fillMaxWidth())
            }
            OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("用户名") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("密码") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = remoteRoot, onValueChange = { remoteRoot = it }, label = { Text("默认远程目录") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(enabled = !isTesting, onClick = { onTestAccount(draft()) }) { Text(if (isTesting) "测试中" else "测试连接") }
                Button(enabled = !isTesting, onClick = { onSaveAccount(draft()) }) { Text("测试并保存") }
            }
        }
    }
}

@Composable
private fun AccountCard(account: SyncAccount, onDeleteAccount: (String) -> Unit) {
    Card(shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(account.name, style = MaterialTheme.typography.titleMedium)
                Text("${account.protocol} ${account.host}:${account.port}", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { onDeleteAccount(account.id) }) { Text("删除") }
        }
    }
}

@Composable
private fun SyncTargetRulesCard(
    target: SyncTarget,
    accounts: List<SyncAccount>,
    rules: List<SyncRule>,
    onSaveRule: (String, SyncTarget, String, SyncMode, Boolean) -> Unit,
    onOpenSyncChooser: (SyncTarget) -> Unit
) {
    Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(target.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { onOpenSyncChooser(target) }) {
                    Icon(Icons.Default.Sync, contentDescription = "同步")
                }
            }
            accounts.forEach { account ->
                val rule = rules.firstOrNull { it.accountId == account.id }
                AccountRuleRow(account, target, rule, onSaveRule)
            }
        }
    }
}

@Composable
private fun AccountRuleRow(
    account: SyncAccount,
    target: SyncTarget,
    rule: SyncRule?,
    onSaveRule: (String, SyncTarget, String, SyncMode, Boolean) -> Unit
) {
    var enabled by remember(rule?.id, account.id, target.id) { mutableStateOf(rule?.enabled ?: false) }
    var remotePath by remember(rule?.id, account.id, target.id) { mutableStateOf(rule?.remotePath ?: account.defaultRemoteRoot?.trimEnd('/')?.plus("/${target.name}") ?: "/${target.name}") }
    var mode by remember(rule?.id, account.id, target.id) { mutableStateOf(rule?.mode ?: SyncMode.PHONE_TO_REMOTE_MOVE) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(account.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = enabled, onCheckedChange = { enabled = it })
        }
        OutlinedTextField(value = remotePath, onValueChange = { remotePath = it }, label = { Text("远程目录") }, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = mode == SyncMode.PHONE_TO_REMOTE_MOVE, onClick = { mode = SyncMode.PHONE_TO_REMOTE_MOVE }, label = { Text("手机到NAS") })
            FilterChip(selected = mode == SyncMode.REMOTE_TO_PHONE_MOVE, onClick = { mode = SyncMode.REMOTE_TO_PHONE_MOVE }, label = { Text("NAS到手机") })
            FilterChip(selected = mode == SyncMode.TWO_WAY, onClick = { mode = SyncMode.TWO_WAY }, label = { Text("双向") })
        }
        Button(onClick = { onSaveRule(account.id, target, remotePath, mode, enabled) }) { Text("保存此账号规则") }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun SyncStatusCard(text: String) {
    Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator()
            Column {
                Text(text, style = MaterialTheme.typography.titleSmall)
                Text("完成后会写入最近同步记录", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun SyncLogCard(log: SyncLogEntity) {
    Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Default.History, contentDescription = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(syncStatusLabel(log.status), style = MaterialTheme.typography.titleSmall)
                Text(
                    "上传 ${log.uploads} / 下载 ${log.downloads} / 本地回收 ${log.localTrash} / 远程回收 ${log.remoteTrash} / 冲突 ${log.conflicts}",
                    style = MaterialTheme.typography.bodySmall
                )
                log.message?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            Text(formatSyncTime(log.createdAt), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun syncRunText(result: SyncRunResult): String {
    val summary = result.summary
    val base = result.message ?: "同步完成"
    val counts = "上传 ${summary.uploads}，下载 ${summary.downloads}，本地进回收站 ${summary.localTrash}，远程进回收站 ${summary.remoteTrash}，冲突 ${summary.conflicts}。"
    val errors = if (result.errors.isEmpty()) "" else "\n${result.errors.joinToString("\n")}"
    return "$base\n$counts$errors"
}

private fun syncStatusLabel(status: String): String = when (status) {
    "COMPLETED" -> "同步完成"
    "FAILED" -> "同步失败"
    "RUNNING" -> "同步中"
    else -> status
}

private fun formatSyncTime(timestamp: Long): String = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
