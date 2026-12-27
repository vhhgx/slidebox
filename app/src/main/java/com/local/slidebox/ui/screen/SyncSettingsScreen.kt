package com.local.slidebox.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.local.slidebox.LocalAppContainer
import com.local.slidebox.data.albumKey
import com.local.slidebox.data.galleryPath
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.sync.*
import com.local.slidebox.ui.component.*
import com.local.slidebox.ui.component.LinearColors as Ink
import com.local.slidebox.util.PhotoReadAccess
import com.local.slidebox.viewmodel.SyncSettingsUiState
import com.local.slidebox.viewmodel.SyncSettingsViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
fun SyncSettingsScreen(
    vm: SyncSettingsViewModel,
    state: SyncSettingsUiState,
    active: Boolean,
    settingsPage: Boolean,
    onSubpage: (Boolean) -> Unit,
    onScopedStorageRequest: (android.app.PendingIntent, (Boolean) -> Unit) -> Unit,
    accountsOnly: Boolean,
    photoReadAccess: PhotoReadAccess,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenScreenshots: () -> Unit,
    onOpenAi: () -> Unit = {},
    onBack: () -> Unit,
    shortcutAlbum: AlbumItem?,
    onShortcutConsumed: () -> Unit,
    onSafety: () -> Unit,
    selectedPhotos: List<com.local.slidebox.data.model.PhotoItem> = emptyList(),
    onPhotosConsumed: () -> Unit = {}
) {
    val work = remember { SyncWorkspace(accountsOnly) }
    val app = LocalAppContainer.current
    val live = if (active) vm.liveTransfer.collectAsState().value else null
    val tools = work.page in setOf(SyncPage.TRASH, SyncPage.LOGS, SyncPage.ARCHIVED)
    val preview = state.syncPreview.takeIf { !accountsOnly && (!settingsPage || tools) }
    var details by remember(state.runAt) { mutableStateOf(false) }
    val fullPreview = preview != null && (state.previewOnly || details)
    fun backFromDetails() {
        if (state.previewOnly) vm.clearSyncPreview() else details = false
    }
    // A request for Android permission does not mean the original has been trashed.
    val trashCount = remember(state.trashRecords) { state.trashRecords.count { it.sideValue() != SyncTrashSide.LOCAL_MEDIA && it.statusValue() == SyncTrashStatus.AVAILABLE } }
    val message = state.error ?: state.message
    if (active) SideEffect { onSubpage(tools || fullPreview) }
    val access = rememberSyncAccess(active, settingsPage)
    fun home() {
        if (accountsOnly) onBack() else work.go(SyncPage.RULES)
    }
    fun unlockThen(block: () -> Unit) = access.run(block)
    LaunchedEffect(active, shortcutAlbum, state.isLoading, access.open) {
        if (active && !state.isLoading && shortcutAlbum != null && access.open) {
            work.go(SyncPage.RULES)
            val target = app.syncRepository.albumTarget(shortcutAlbum)
            val matches = state.rules.filter { !it.options.archived && it.galleryPath()?.albumKey() == shortcutAlbum.relativePath.albumKey() }
            when (matches.size) {
                0 -> work.create(state, target)
                1 -> work.open(matches.single())
                else -> { work.associatedTarget = target; work.push(Panel.RELATED) }
            }
            onShortcutConsumed()
        }
    }
    LaunchedEffect(active, message, work.panel) {
        if (active && message != null && work.panel == null) {
            delay(if (state.error != null) 4800 else 2300)
            vm.clearMessages()
        }
    }
    LaunchedEffect(active, live == null, work.panel) {
        if (active && live == null && work.panel == Panel.LIVE) work.pop()
    }
    BackHandler(active && (preview != null && work.panel != Panel.CONFLICT || work.panel == null && (tools || accountsOnly))) {
        if (fullPreview) backFromDetails() else if (preview != null) vm.clearSyncPreview() else home()
    }
    Box(Modifier.fillMaxSize().then(if (accountsOnly) Modifier.linearGridBackground().navigationBarsPadding() else Modifier)) {
        when {
            (!settingsPage || tools) && !access.open -> LockedSyncScreen(access, if (tools) ::home else onBack.takeIf { accountsOnly })
            fullPreview -> SyncPreviewScreen(preview, state, work, ::backFromDetails)
            tools -> SyncTools(work, state, vm, active, live, ::home)
            settingsPage -> SettingsScreen(photoReadAccess, state, trashCount, onRequestPermission, onOpenSettings,
                onOpenScreenshots, onOpenAi, { unlockThen { work.push(Panel.GLOBAL) } }, vm::setSyncSafetySettings,
                { unlockThen { work.go(SyncPage.TRASH) } })
            else -> SyncOverview(state, vm, work, live, if (accountsOnly) onBack else null)
        }
        if (active && message != null && work.panel == null && access.open) {
            Text(message, Modifier.align(Alignment.BottomCenter).padding(20.dp, 12.dp)
                .background(Color(0xEC18181B), RoundedCornerShape(12.dp))
                .clickable { vm.clearMessages() }.padding(14.dp, 10.dp),
                color = Color.White, fontSize = 12.sp, textAlign = TextAlign.Center, maxLines = 6)
        }
    }
    if (!active) return
    if (access.prompt) {
        SyncPinSheet(access)
        return
    }
    if (!access.open) return
    if (selectedPhotos.isNotEmpty() && !state.isLoading && !state.isSyncing &&
        preview == null && state.lastSyncResult == null) {
        val choices = state.rules.filter { rule ->
            rule.targetType == SyncTargetType.ALBUM && rule.active && !rule.options.aiOnly &&
                (rule.movesPhotos || rule.mode == SyncMode.PHONE_TO_REMOTE_BACKUP) &&
                rule.localRelativePath == selectedPhotos.first().relativePath
        }
        SlideSheet("仅同步所选 ${selectedPhotos.size} 张", onPhotosConsumed) {
            if (choices.isEmpty()) {
                SlideNotice("请先为此相册启用备份到远端或手机 → 远端规则，再返回相册选择照片。")
                TextLink("返回同步规则") { onPhotosConsumed() }
            }
            choices.forEach { rule ->
                SlideRow(rule.displayName, "${rule.mode.direction} · ${rule.remotePath}", rule.kindIcon()) {
                    vm.previewPhotos(rule, selectedPhotos)
                    onPhotosConsumed()
                }
            }
        }
        return
    }
    // Settings and sync share a ViewModel. Only the unlocked, visible workflow may launch
    // a system dialog for the operation it owns, even after switching tabs or resuming.
    if (!accountsOnly && (!settingsPage || tools)) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(state.lastSyncResult?.pendingTrashIntent, lifecycle) {
            val pending = state.lastSyncResult?.pendingTrashIntent ?: return@LaunchedEffect
            // A service finishing while the phone is locked cannot present MediaStore UI.
            lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
            if (vm.uiState.value.lastSyncResult?.pendingTrashIntent == pending) {
                onScopedStorageRequest(pending, vm::onTrashRequestResult)
            }
        }
    }
    if (work.page == SyncPage.TRASH) {
        LaunchedEffect(state.pendingTrashRestoreIntent) {
            val pending = state.pendingTrashRestoreIntent ?: return@LaunchedEffect
            onScopedStorageRequest(pending, vm::onTrashRestoreRequestResult)
        }
    }
    if (work.panel == null && (!settingsPage || tools) && state.lastSyncResult != null && state.lastSyncResult.pendingTrashIntent == null) {
        val result = state.lastSyncResult
        if (result.status == SyncRunStatus.COMPLETED && result.errors.isEmpty() && result.pendingTrashCount == 0) {
            LaunchedEffect(result) {
                val counts = result.summary
                val changes = listOfNotNull(
                    "上传 ${counts.uploads}".takeIf { counts.uploads > 0 },
                    "下载 ${counts.downloads}".takeIf { counts.downloads > 0 },
                    "回收 ${counts.localTrash + counts.remoteTrash}".takeIf { counts.localTrash + counts.remoteTrash > 0 },
                    "跳过 ${counts.skipped}".takeIf { counts.skipped > 0 }
                )
                vm.clearSyncResult()
                val title = when {
                    changes.isEmpty() -> "文件已是最新"
                    counts.uploads + counts.downloads + counts.localTrash + counts.remoteTrash == 0 -> "没有待同步文件"
                    else -> "同步完成"
                }
                vm.notify((listOf(title) + changes).joinToString(" · "))
            }
        } else SyncResultSheet(result, vm, work) {
            vm.clearSyncResult()
            onOpenScreenshots()
        }
        return
    }
    if (preview != null && work.panel != Panel.CONFLICT) {
        if (!fullPreview) SyncConfirmationSheet(preview, state, vm) { details = true }
        return
    }
    when (work.panel) {
        Panel.ACCOUNT, Panel.ACCOUNT_INFO, Panel.DELETE_ACCOUNT, Panel.ACCOUNT_ROOT, Panel.BROWSE ->
            AccountSheets(work, state, vm)
        Panel.GLOBAL, Panel.AUTOMATION, Panel.BACKUP, Panel.RESTORE_CONFIG, Panel.SECURITY, Panel.RECOVERY ->
            GlobalSheets(work, state, vm, access)
        Panel.LIVE -> if (live != null) LiveQueueSheet(live, work, vm)
        Panel.CONFLICT -> ConflictSheet(state, work, vm)
        null -> Unit
        else -> RuleSheets(work, state, vm, photoReadAccess, onRequestPermission) { work.close(); onSafety() }
    }
}

@Composable
internal fun SyncSubHeader(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(10.dp, 8.dp, 16.dp, 8.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).slideSurface(99.dp)
            .clickable(role = Role.Button, onClick = onBack), Alignment.Center) {
            Icon(SlideIcons.Back, "返回", Modifier.size(20.dp), Ink.SoftInk)
        }
        SlideText(title, 18, 650, modifier = Modifier.weight(1f))
        actions()
    }
}
