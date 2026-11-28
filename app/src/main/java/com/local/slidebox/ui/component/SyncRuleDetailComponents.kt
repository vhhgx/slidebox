@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.local.slidebox.ui.component

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.local.slidebox.data.db.SyncLogEntity
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncConflictPolicy
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncProtocol
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncRuleHealthChecker
import com.local.slidebox.data.sync.SyncTarget
import com.local.slidebox.data.sync.SyncTargetType
import com.local.slidebox.data.sync.runsInBackground
import com.local.slidebox.data.sync.toDescription
import com.local.slidebox.data.sync.toDisplayLabel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncAccountChooserBottomSheet(
    title: String,
    subtitle: String = "选择已配置的远程服务器",
    accounts: List<SyncAccount>,
    selectedAccountId: String? = null,
    showAllAccountsOption: Boolean = true,
    onSelectAll: (() -> Unit)? = null,
    onSelectAccount: (SyncAccount) -> Unit,
    onAddNewAccount: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFFFCFCFC),
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        scrimColor = Color(0xFF111111).copy(alpha = 0.36f),
        dragHandle = { LinearSheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 22.dp)
        ) {
            LinearSheetHeader(
                title = title,
                subtitle = subtitle,
                onDismiss = onDismiss
            )
            HorizontalDivider(thickness = 1.dp, color = LinearColors.CardBorder)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                if (showAllAccountsOption && accounts.size > 1 && onSelectAll != null) {
                    AccountOptionCard(
                        badgeText = "ALL",
                        badgeStyle = ProtoStyle.LOCAL,
                        title = "全部账号同步",
                        subtitle = "按顺序同步 ${accounts.size} 个已启用远程账号",
                        selected = false,
                        onClick = onSelectAll
                    )
                }

                accounts.forEach { account ->
                    val isSelected = selectedAccountId != null && selectedAccountId == account.id
                    val rootHint = account.defaultRemoteRoot?.takeIf { it.isNotBlank() } ?: "/"
                    AccountOptionCard(
                        badgeText = account.protocol.name,
                        badgeStyle = if (account.protocol == SyncProtocol.SMB) ProtoStyle.SMB else ProtoStyle.FTP,
                        title = account.name,
                        subtitle = "${account.host}:${account.port} · $rootHint",
                        selected = isSelected,
                        onClick = { onSelectAccount(account) }
                    )
                }
            }

            if (onAddNewAccount != null) {
                val addShape = RoundedCornerShape(14.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .height(46.dp)
                        .clip(addShape)
                        .background(LinearColors.Accent.copy(alpha = 0.06f))
                        .drawBehind {
                            val stroke = Stroke(
                                width = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                            )
                            drawRoundRect(
                                color = LinearColors.Accent.copy(alpha = 0.40f),
                                cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                                style = stroke
                            )
                        }
                        .clickable(onClick = onAddNewAccount),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = LinearColors.Accent
                        )
                        Text(
                            text = "添加新账户",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = LinearColors.Accent
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemotePathPickerBottomSheet(
    account: SyncAccount,
    target: SyncTarget,
    initialPath: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var currentPath by remember(initialPath) { mutableStateOf(initialPath) }
    val root = (account.defaultRemoteRoot?.trimEnd('/').orEmpty()).ifBlank { "" }
    val suggestedPaths = remember(root, target.name) {
        listOf(
            "默认目录" to "$root/${target.name}",
            "按相册名模板" to "$root/{album}",
            "按账号与相册" to "$root/{account}/{album}",
            "按日期归档" to "$root/{account}/{album}/{date}",
            "Archive 归档" to "/Archive/${target.name}",
            "根目录" to "/"
        ).distinctBy { it.second }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFFFAFAFA),
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        scrimColor = Color(0xFF111111).copy(alpha = 0.36f),
        dragHandle = { LinearSheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
        ) {
            LinearSheetHeader(
                title = "选择远程目录",
                subtitle = "${account.name} · 支持 {album} / {account} / {date} 模板",
                onDismiss = onDismiss
            )
            HorizontalDivider(thickness = 1.dp, color = LinearColors.CardBorder)

            // Path bar card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFFAFAFA))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(13.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, LinearColors.CardBorder)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ProtoBadge(
                            text = account.protocol.name,
                            style = if (account.protocol == SyncProtocol.SMB) ProtoStyle.SMB else ProtoStyle.FTP
                        )
                        BasicTextField(
                            value = currentPath,
                            onValueChange = { currentPath = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = LinearColors.TextMain
                            ),
                            cursorBrush = SolidColor(LinearColors.Accent),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Suggested folder / template list
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LinearSectionHeader(title = "推荐目录与路径模板", meta = "${suggestedPaths.size} ITEMS")
                LinearGroupedCard {
                    suggestedPaths.forEachIndexed { index, (label, path) ->
                        val selected = currentPath.trim() == path
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (selected) LinearColors.Accent.copy(alpha = 0.07f) else Color.Transparent)
                                .clickable { currentPath = path }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(11.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(if (selected) LinearColors.Accent else LinearColors.AccentLight),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Folder,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = if (selected) Color.White else LinearColors.Accent
                                    )
                                }
                                Column {
                                    Text(
                                        text = label,
                                        fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) LinearColors.Accent else LinearColors.TextMain
                                    )
                                    Text(
                                        text = path,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = LinearColors.TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = LinearColors.Accent
                                )
                            }
                        }
                        if (index < suggestedPaths.lastIndex) {
                            HorizontalDivider(thickness = 1.dp, color = LinearColors.Divider)
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(thickness = 1.dp, color = LinearColors.CardBorder)

            // Sticky footer matching Screen 3
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.90f))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                ) {
                    Text(
                        text = "已选目标路径",
                        fontSize = 10.5.sp,
                        color = LinearColors.TextPlaceholder
                    )
                    Text(
                        text = currentPath.ifBlank { "/" },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = LinearColors.TextMain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    modifier = Modifier
                        .height(42.dp)
                        .shadow(
                            elevation = 8.dp,
                            shape = RoundedCornerShape(12.dp),
                            ambientColor = LinearColors.Accent.copy(alpha = 0.28f),
                            spotColor = LinearColors.Accent.copy(alpha = 0.30f)
                        )
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onConfirm(currentPath.ifBlank { "/" }) },
                    shape = RoundedCornerShape(12.dp),
                    color = LinearColors.Accent
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = Color.White
                        )
                        Text(
                            text = "选定目录",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SyncTargetDetailScreen(
    target: SyncTarget,
    accounts: List<SyncAccount>,
    rules: List<SyncRule>,
    recentLogs: List<SyncLogEntity>,
    backgroundSyncEnabled: Boolean,
    onBack: () -> Unit,
    onSaveRule: (String, SyncTarget, String, SyncMode, SyncConflictPolicy, Boolean) -> Unit,
    onSetRulesEnabled: (String, Boolean) -> Unit,
    onDeleteRule: (String, String) -> Unit,
    onOpenSyncChooser: (SyncTarget) -> Unit,
    onAddAccount: () -> Unit
) {
    BackHandler(onBack = onBack)

    var selectedAccountId by remember(target.id, accounts) {
        mutableStateOf(
            rules.firstOrNull { it.enabled }?.accountId
                ?: rules.firstOrNull()?.accountId
                ?: accounts.firstOrNull()?.id
        )
    }
    val activeAccount = accounts.firstOrNull { it.id == selectedAccountId } ?: accounts.firstOrNull()
    val activeRule = activeAccount?.let { acc -> rules.firstOrNull { it.accountId == acc.id } }

    var enabled by remember(activeRule?.id, activeAccount?.id, target.id) {
        mutableStateOf(activeRule?.enabled ?: true)
    }
    var remotePath by remember(activeRule?.id, activeAccount?.id, target.id) {
        mutableStateOf(
            activeRule?.remotePath
                ?: activeAccount?.defaultRemoteRoot?.trimEnd('/')?.plus("/${target.name}")
                ?: "/${target.name}"
        )
    }
    var mode by remember(activeRule?.id, activeAccount?.id, target.id) {
        mutableStateOf(activeRule?.mode ?: SyncMode.PHONE_TO_REMOTE_BACKUP)
    }
    var conflictPolicy by remember(activeRule?.id, activeAccount?.id, target.id) {
        mutableStateOf(activeRule?.conflictPolicy ?: SyncConflictPolicy.KEEP_BOTH)
    }

    var showAccountSheet by remember { mutableStateOf(false) }
    var showPathSheet by remember { mutableStateOf(false) }
    var showModeEditor by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val lastLog = recentLogs.firstOrNull()
    val isLastError = lastLog != null && lastLog.status != "COMPLETED"
    val enabledRuleCount = rules.count { it.enabled }

    if (showAccountSheet && accounts.isNotEmpty()) {
        SyncAccountChooserBottomSheet(
            title = "选择存储账户",
            subtitle = "切换当前规则使用的远程服务器",
            accounts = accounts,
            selectedAccountId = activeAccount?.id,
            showAllAccountsOption = false,
            onSelectAccount = { acc ->
                selectedAccountId = acc.id
                showAccountSheet = false
            },
            onAddNewAccount = {
                showAccountSheet = false
                onAddAccount()
            },
            onDismiss = { showAccountSheet = false }
        )
    }

    if (showPathSheet && activeAccount != null) {
        RemotePathPickerBottomSheet(
            account = activeAccount,
            target = target,
            initialPath = remotePath,
            onConfirm = { picked ->
                remotePath = picked
                showPathSheet = false
            },
            onDismiss = { showPathSheet = false }
        )
    }

    if (showDeleteConfirm && activeAccount != null && activeRule != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = Color.White,
            title = { Text("删除同步规则") },
            text = { Text("删除 ${activeAccount.name} 与 ${target.name} 的规则？已有同步快照也会一并清理。") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteRule(activeAccount.id, target.id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LinearColors.Danger, contentColor = Color.White)
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("取消", color = LinearColors.TextMuted)
                }
            }
        )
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
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            LinearIconButton(onClick = onBack, contentColor = LinearColors.TextMain) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "返回",
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Text(
                                text = target.name,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = LinearColors.TextMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    HorizontalDivider(thickness = 1.dp, color = LinearColors.CardBorder)
                }
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Hero Status Card (Screen 1)
                item(key = "hero_card") {
                    val heroShape = RoundedCornerShape(20.dp)
                    val heroBorder = if (isLastError) LinearColors.DangerBorder else LinearColors.CardBorder
                    val heroBg = if (isLastError) {
                        Brush.linearGradient(
                            listOf(Color.White.copy(alpha = 0.94f), Color(0xFFFEF2F2).copy(alpha = 0.80f))
                        )
                    } else {
                        Brush.linearGradient(
                            listOf(Color.White.copy(alpha = 0.94f), Color.White.copy(alpha = 0.78f))
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(
                                elevation = 8.dp,
                                shape = heroShape,
                                ambientColor = if (isLastError) LinearColors.Danger.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.05f),
                                spotColor = if (isLastError) LinearColors.Danger.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.05f)
                            )
                            .clip(heroShape)
                            .background(heroBg)
                            .border(BorderStroke(1.dp, heroBorder), heroShape)
                    ) {
                        Column {
                            Column(modifier = Modifier.padding(16.dp)) {
                                // Route chain + status pill
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        ProtoBadge(text = "设备存储", style = ProtoStyle.LOCAL)
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                            contentDescription = null,
                                            modifier = Modifier.size(13.dp),
                                            tint = LinearColors.TextPlaceholder
                                        )
                                        ProtoBadge(
                                            text = activeAccount?.protocol?.name ?: "未绑定",
                                            style = if (activeAccount?.protocol == SyncProtocol.FTP) ProtoStyle.FTP else ProtoStyle.SMB
                                        )
                                    }

                                    val (pillText, pillColor, pillBg) = when {
                                        isLastError -> Triple("上次异常", LinearColors.Danger, LinearColors.Danger.copy(alpha = 0.10f))
                                        lastLog != null -> Triple("同步正常", LinearColors.Success, LinearColors.SuccessBg)
                                        enabledRuleCount > 0 -> Triple("已启用", LinearColors.Accent, LinearColors.AccentLight)
                                        else -> Triple("未启用", LinearColors.TextMuted, LinearColors.BadgeBg)
                                    }
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(pillBg)
                                            .padding(horizontal = 9.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(pillColor)
                                        )
                                        Text(
                                            text = pillText,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = pillColor
                                        )
                                    }
                                }

                                Spacer(Modifier.height(12.dp))

                                // 2-column meta grid
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    HeroMetaBox(
                                        key = "上次同步",
                                        value = lastLog?.let { formatDetailTime(it.createdAt) } ?: "尚未同步",
                                        monospace = lastLog != null,
                                        modifier = Modifier.weight(1f)
                                    )
                                    HeroMetaBox(
                                        key = "计划状态",
                                        value = if (backgroundSyncEnabled && enabled && mode.runsInBackground()) {
                                            "后台自动同步"
                                        } else {
                                            "未计划 · 仅手动"
                                        },
                                        monospace = false,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                Spacer(Modifier.height(14.dp))

                                // Primary CTA row
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        modifier = Modifier
                                            .height(38.dp)
                                            .alpha(if (enabledRuleCount > 0) 1f else 0.45f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable(enabled = enabledRuleCount > 0) { onOpenSyncChooser(target) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color.White,
                                        border = BorderStroke(1.dp, LinearColors.CardBorder)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Search,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp),
                                                tint = LinearColors.TextMain
                                            )
                                            Text("检测", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = LinearColors.TextMain)
                                        }
                                    }

                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(38.dp)
                                            .alpha(if (enabledRuleCount > 0) 1f else 0.45f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable(enabled = enabledRuleCount > 0) { onOpenSyncChooser(target) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = LinearColors.TextMain
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = Color.White
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text("立即同步", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White)
                                        }
                                    }
                                }
                            }

                            // 4-cell toolbar
                            HorizontalDivider(thickness = 1.dp, color = LinearColors.Divider)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(Color.White.copy(alpha = 0.62f))
                            ) {
                                HeroToolCell(
                                    label = "全部启用",
                                    icon = Icons.Rounded.PlayCircleOutline,
                                    enabled = rules.any { !it.enabled },
                                    onClick = { onSetRulesEnabled(target.id, true) },
                                    modifier = Modifier.weight(1f)
                                )
                                HeroToolCell(
                                    label = "全部暂停",
                                    icon = Icons.Rounded.PauseCircleOutline,
                                    enabled = rules.any { it.enabled },
                                    onClick = { onSetRulesEnabled(target.id, false) },
                                    modifier = Modifier.weight(1f)
                                )
                                HeroToolCell(
                                    label = "换账户",
                                    icon = Icons.Rounded.SwapHoriz,
                                    enabled = accounts.isNotEmpty(),
                                    onClick = { showAccountSheet = true },
                                    modifier = Modifier.weight(1f)
                                )
                                HeroToolCell(
                                    label = "删除",
                                    icon = Icons.Rounded.DeleteOutline,
                                    enabled = activeRule != null,
                                    danger = true,
                                    showDivider = false,
                                    onClick = { showDeleteConfirm = true },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // Account Tab Strip when multiple accounts exist
                if (accounts.size > 1) {
                    item(key = "account_tabs") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            accounts.forEach { acc ->
                                val active = acc.id == activeAccount?.id
                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(9.dp))
                                        .clickable { selectedAccountId = acc.id },
                                    shape = RoundedCornerShape(9.dp),
                                    color = if (active) Color.White else LinearColors.IconTileBg,
                                    border = BorderStroke(1.dp, if (active) LinearColors.CardBorder else Color.Transparent)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        if (active) {
                                            Box(
                                                modifier = Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(LinearColors.Accent)
                                            )
                                        }
                                        Text(
                                            text = acc.name,
                                            fontSize = 12.5.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (active) LinearColors.TextMain else LinearColors.TextMuted
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (activeAccount != null) {
                    // Sync Type Card
                    item(key = "sync_type") {
                        LinearSectionHeader(title = "同步类型")
                        Spacer(Modifier.height(4.dp))
                        LinearGroupedCard {
                            Column(modifier = Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        ProtoIconTile(
                                            icon = Icons.Rounded.CloudUpload,
                                            style = ProtoStyle.SMB
                                        )
                                        Column {
                                            Text(
                                                text = syncModeTitle(mode),
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = LinearColors.TextMain
                                            )
                                            Text(
                                                text = syncModeDescription(mode),
                                                fontSize = 11.5.sp,
                                                color = LinearColors.TextMuted
                                            )
                                        }
                                    }
                                    EditPillLink(
                                        text = if (showModeEditor) "收起" else "编辑",
                                        onClick = { showModeEditor = !showModeEditor }
                                    )
                                }

                                if (showModeEditor) {
                                    HorizontalDivider(thickness = 1.dp, color = LinearColors.Divider)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        SyncMode.entries.forEach { candidate ->
                                            FilterChip(
                                                selected = mode == candidate,
                                                onClick = { mode = candidate },
                                                label = { Text(syncModeTitle(candidate)) }
                                            )
                                        }
                                    }
                                    if (mode == SyncMode.TWO_WAY) {
                                        Text(
                                            text = "冲突策略",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = LinearColors.TextMuted
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            SyncConflictPolicy.entries.forEach { policy ->
                                                FilterChip(
                                                    selected = conflictPolicy == policy,
                                                    onClick = { conflictPolicy = policy },
                                                    label = { Text(policy.toDisplayLabel()) }
                                                )
                                            }
                                        }
                                        Text(
                                            text = conflictPolicy.toDescription(),
                                            fontSize = 11.5.sp,
                                            color = LinearColors.TextMuted
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Directory Mapping Topology Card (SOURCE -> TARGET)
                    item(key = "dir_mapping") {
                        LinearSectionHeader(title = "目录映射", meta = "SOURCE → TARGET")
                        Spacer(Modifier.height(4.dp))
                        LinearGroupedCard {
                            Column {
                                // Local source row
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 15.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    ProtoIconTile(icon = Icons.Rounded.PhoneAndroid, style = ProtoStyle.LOCAL)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (target.type == SyncTargetType.ALBUM) "手机相册 · ${target.name}" else "本地目录 · ${target.name}",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = LinearColors.TextMain,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        PathCodePill(
                                            text = target.relativePath?.let { "/$it" }
                                                ?: target.treeUri
                                                ?: target.name
                                        )
                                    }
                                }

                                // Direction connector
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 15.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    HorizontalDivider(modifier = Modifier.weight(1f), thickness = 1.dp, color = LinearColors.Divider)
                                    val (dirIcon, dirLabel) = when (mode) {
                                        SyncMode.PHONE_TO_REMOTE_BACKUP, SyncMode.PHONE_TO_REMOTE_MOVE ->
                                            Icons.Rounded.ArrowDownward to "推送至目标"
                                        SyncMode.REMOTE_TO_PHONE_BACKUP, SyncMode.REMOTE_TO_PHONE_MOVE ->
                                            Icons.Rounded.ArrowUpward to "拉取至本地"
                                        SyncMode.TWO_WAY ->
                                            Icons.Rounded.SwapVert to "双向同步"
                                    }
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(LinearColors.AccentSurfaceEnd)
                                            .border(BorderStroke(1.dp, LinearColors.AccentBorder), RoundedCornerShape(999.dp))
                                            .padding(horizontal = 9.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = dirIcon,
                                            contentDescription = null,
                                            modifier = Modifier.size(12.dp),
                                            tint = LinearColors.Accent
                                        )
                                        Text(
                                            text = dirLabel,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = LinearColors.Accent
                                        )
                                    }
                                    HorizontalDivider(modifier = Modifier.weight(1f), thickness = 1.dp, color = LinearColors.Divider)
                                }

                                // Remote target row
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 15.dp, vertical = 14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        ProtoTextTile(
                                            text = activeAccount.protocol.name,
                                            style = if (activeAccount.protocol == SyncProtocol.SMB) ProtoStyle.SMB else ProtoStyle.FTP
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = activeAccount.name,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = LinearColors.TextMain,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            PathCodePill(text = remotePath.ifBlank { "/" })
                                        }
                                    }
                                    EditPillLink(text = "编辑", onClick = { showPathSheet = true })
                                }
                            }
                        }
                    }

                    // Rule enabled toggle & health + Save button
                    item(key = "rule_save") {
                        LinearGroupedCard {
                            Column(modifier = Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("启用此同步规则", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = LinearColors.TextMain)
                                        Text("开启后可参与手动与后台同步", fontSize = 11.5.sp, color = LinearColors.TextMuted)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(width = 44.dp, height = 24.dp)
                                            .clip(CircleShape)
                                            .background(if (enabled) LinearColors.Accent else Color.Black.copy(alpha = 0.12f))
                                            .clickable { enabled = !enabled }
                                            .padding(2.dp),
                                        contentAlignment = if (enabled) Alignment.CenterEnd else Alignment.CenterStart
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

                                activeRule?.let { savedRule ->
                                    val health = SyncRuleHealthChecker.check(savedRule, activeAccount.name)
                                    if (health.errors.isNotEmpty() || health.warnings.isNotEmpty()) {
                                        HorizontalDivider(thickness = 1.dp, color = LinearColors.Divider)
                                        health.errors.forEach { error ->
                                            Text("阻断：${error.message}", fontSize = 12.sp, color = LinearColors.Danger)
                                        }
                                        health.warnings.forEach { warning ->
                                            Text("提示：$warning", fontSize = 12.sp, color = LinearColors.Warning)
                                        }
                                    }
                                }

                                Button(
                                    onClick = {
                                        onSaveRule(activeAccount.id, target, remotePath, mode, conflictPolicy, enabled)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = LinearColors.TextMain,
                                        contentColor = Color.White
                                    )
                                ) {
                                    Text("保存规则", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }

                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

private enum class ProtoStyle { LOCAL, SMB, FTP }

@Composable
private fun LinearSheetDragHandle() {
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

@Composable
private fun LinearSheetHeader(
    title: String,
    subtitle: String,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.3).sp,
                color = LinearColors.TextMain
            )
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                color = LinearColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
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
}

@Composable
private fun AccountOptionCard(
    badgeText: String,
    badgeStyle: ProtoStyle,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(15.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (selected) 8.dp else 4.dp,
                shape = shape,
                ambientColor = if (selected) LinearColors.Accent.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.04f),
                spotColor = if (selected) LinearColors.Accent.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.04f)
            )
            .clip(shape)
            .background(
                if (selected) {
                    Brush.linearGradient(listOf(Color.White, LinearColors.AccentSurfaceEnd))
                } else {
                    SolidColor(Color.White)
                }
            )
            .border(
                BorderStroke(1.dp, if (selected) LinearColors.AccentBorder else LinearColors.CardBorder),
                shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ProtoTextTile(text = badgeText, style = badgeStyle)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LinearColors.TextMain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitle,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = LinearColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(LinearColors.Accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = Color.White
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .border(1.5.dp, Color.Black.copy(alpha = 0.14f), CircleShape)
                )
            }
        }
    }
}

@Composable
private fun ProtoBadge(text: String, style: ProtoStyle) {
    val (bg, border, fg) = protoColors(style)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(bg)
            .border(BorderStroke(1.dp, border), RoundedCornerShape(7.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            color = fg
        )
    }
}

@Composable
private fun ProtoTextTile(text: String, style: ProtoStyle) {
    val (bg, border, fg) = protoColors(style)
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .border(BorderStroke(1.dp, border), RoundedCornerShape(11.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text.take(4),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = fg
        )
    }
}

@Composable
private fun ProtoIconTile(icon: ImageVector, style: ProtoStyle) {
    val (bg, border, fg) = protoColors(style)
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .border(BorderStroke(1.dp, border), RoundedCornerShape(11.dp)),
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = fg)
    }
}

private fun protoColors(style: ProtoStyle): Triple<Color, Color, Color> = when (style) {
    ProtoStyle.LOCAL -> Triple(Color(0xFF171717).copy(alpha = 0.06f), Color(0xFF171717).copy(alpha = 0.08f), LinearColors.TextMain)
    ProtoStyle.SMB -> Triple(LinearColors.AccentLight, LinearColors.AccentBorder, LinearColors.Accent)
    ProtoStyle.FTP -> Triple(LinearColors.SuccessBg, LinearColors.SuccessBorder, LinearColors.Success)
}

@Composable
private fun HeroMetaBox(
    key: String,
    value: String,
    monospace: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.78f))
            .border(BorderStroke(1.dp, LinearColors.Divider), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(text = key, fontSize = 10.5.sp, color = LinearColors.TextPlaceholder)
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            color = LinearColors.TextMain,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HeroToolCell(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    danger: Boolean = false,
    showDivider: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = if (danger) LinearColors.Danger else LinearColors.TextMuted
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(if (enabled) 1f else 0.36f)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(imageVector = icon, contentDescription = label, modifier = Modifier.size(16.dp), tint = tint)
            Text(text = label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = tint)
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(26.dp)
                    .background(LinearColors.Divider)
            )
        }
    }
}

@Composable
private fun EditPillLink(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(LinearColors.AccentLight)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(text = text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = LinearColors.Accent)
    }
}

@Composable
private fun PathCodePill(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(LinearColors.IconTileBg)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = LinearColors.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun syncModeTitle(mode: SyncMode): String = when (mode) {
    SyncMode.PHONE_TO_REMOTE_BACKUP -> "备份到 NAS"
    SyncMode.REMOTE_TO_PHONE_BACKUP -> "备份到手机"
    SyncMode.PHONE_TO_REMOTE_MOVE -> "移动到 NAS"
    SyncMode.REMOTE_TO_PHONE_MOVE -> "移动到手机"
    SyncMode.TWO_WAY -> "双向同步"
}

private fun syncModeDescription(mode: SyncMode): String = when (mode) {
    SyncMode.PHONE_TO_REMOTE_BACKUP -> "本地源目录的更改将备份复制到远程目标目录"
    SyncMode.REMOTE_TO_PHONE_BACKUP -> "远程目录的更改将备份下载到本地目录"
    SyncMode.PHONE_TO_REMOTE_MOVE -> "上传至远程目录后，将本地原文件移入回收站"
    SyncMode.REMOTE_TO_PHONE_MOVE -> "下载至本地目录后，将远程原文件移入回收站"
    SyncMode.TWO_WAY -> "本地与远程双向保持一致，按冲突策略处理差异"
}

private fun formatDetailTime(timestamp: Long): String =
    SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(timestamp))
