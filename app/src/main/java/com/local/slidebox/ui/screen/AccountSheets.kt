package com.local.slidebox.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.sync.*
import com.local.slidebox.ui.component.*
import com.local.slidebox.ui.component.LinearColors as Ink
import com.local.slidebox.viewmodel.SyncSettingsUiState
import com.local.slidebox.viewmodel.SyncSettingsViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AccountSheets(work: SyncWorkspace, state: SyncSettingsUiState, vm: SyncSettingsViewModel) {
    val selected = state.accounts.find { it.id == work.accountId }
    val scope = rememberCoroutineScope()
    val form = work.account
    val editing = form.original != null
    fun withAccount(action: suspend () -> Unit) {
        if (work.busy) return
        work.busy = true
        work.clearFeedback()
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                work.inlineError = e.message ?: "连接失败，请检查账号与网络"
            } finally { work.busy = false }
        }
    }
    fun test(draft: SyncAccountDraft) = withAccount {
        val result = vm.testAccount(draft)
        if (result.success) work.inlineSuccess = result.message else work.inlineError = result.message
    }
    when (work.panel) {
        Panel.ACCOUNT -> {
            val draft = form.draft()
            var show by remember(form) { mutableStateOf(false) }
            fun endpointChanged() {
                form.clearStalePassword()
                if (form.password.isEmpty()) show = false
                work.clearFeedback()
            }
            SlideSheet(if (editing) "编辑存储账号" else "添加存储账号", work::close,
                work.backOrNull(), dock = {
                    SlideButton("测试连接", primary = false, enabled = !work.busy) { test(draft) }
                    SlideButton(when { work.busy -> "正在连接…"; editing -> "保存账号"; else -> "添加账号" },
                        Modifier.weight(1f), icon = SlideIcons.Check, enabled = !work.busy) {
                        withAccount {
                            val saved = vm.saveAccount(draft).getOrThrow()
                            work.busy = false
                            val target = work.pendingTarget
                            work.pop()
                            when {
                                work.panel in setOf(Panel.BASIC, Panel.REMOTE, Panel.DETAIL) -> {
                                    work.editor.selectAccount(saved)
                                    if (work.panel == Panel.REMOTE) work.pop()
                                }
                                target != null -> {
                                    work.pendingTarget = null
                                    work.create(state, target, saved)
                                }
                                !editing -> work.go(SyncPage.ACCOUNTS)
                            }
                            vm.notify(if (editing) "账号已更新" else "已添加 ${saved.name}")
                        }
                    }
                }) {
                SlideLabel("选择协议")
                OptionWrap {
                    SyncProtocol.entries.forEach { choice ->
                        OptionChip(if (choice == SyncProtocol.SMB) "SMB / CIFS" else choice.label,
                            form.protocol == choice) { if (!work.busy) { form.select(choice); endpointChanged() } }
                    }
                }
                FormFeedback(work)
                if (form.protocol == SyncProtocol.FTP) SlideNotice("FTP 会明文传输密码和文件，仅在可信局域网使用。", true)
                if (form.protocol == SyncProtocol.WEBDAV && form.host.trim().startsWith("http://", true)) {
                    SlideNotice("当前使用 HTTP 明文连接，建议使用 HTTPS。", true)
                }
                SlideLabel("账号与默认目录")
                Column(Modifier.fillMaxWidth().slideSurface(16.dp, Ink.Background).padding(13.dp), Arrangement.spacedBy(9.dp)) {
                    SlideField(form.name, "账号名称", enabled = !work.busy) { form.name = it; work.clearFeedback() }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SlideField(form.host, if (form.protocol == SyncProtocol.WEBDAV) "https://host/dav" else "IP 或主机名",
                            Modifier.weight(1f), KeyboardType.Uri, description = "服务器地址", enabled = !work.busy) {
                            form.changeHost(it); endpointChanged()
                        }
                        SlideField(form.port, "端口", Modifier.width(78.dp), KeyboardType.Number, enabled = !work.busy) {
                            form.port = it; endpointChanged()
                        }
                    }
                    if (form.protocol == SyncProtocol.SMB) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SlideField(form.share, "共享名", Modifier.weight(1f), enabled = !work.busy) { form.share = it; endpointChanged() }
                            SlideField(form.domain, "域名（可选）", Modifier.weight(1f), enabled = !work.busy) { form.domain = it; endpointChanged() }
                        }
                    }
                    SlideField(form.username, "用户名", enabled = !work.busy) { form.username = it; endpointChanged() }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        SlideField(form.password, "密码", Modifier.weight(1f), KeyboardType.Password,
                            obscure = !show, enabled = !work.busy) { form.changePassword(it); work.clearFeedback() }
                        Icon(SlideIcons.Eye, if (show) "隐藏密码" else "显示密码",
                            Modifier.size(28.dp).clickable { show = !show }.padding(5.dp), if (show) Ink.AccentText else Ink.TextMuted)
                    }
                    DirectoryButton("默认远端根目录", form.root.ifBlank { "/" }, "选择目录") {
                        if (!work.busy) vm.browserAccount(draft).onSuccess {
                            work.browserAccount = it
                            work.push(Panel.ACCOUNT_ROOT)
                        }.onFailure { work.inlineError = it.message }
                    }
                    SlideField(form.root, "/", description = "默认远程目录", enabled = !work.busy) { form.root = it; work.clearFeedback() }
                }
                Hint("可以点选或新建远端文件夹。保存账号前会自动测试连接。")
            }
        }
        Panel.ACCOUNT_ROOT -> work.browserAccount?.let { account ->
            RemotePathPickerBottomSheet(account, form.root, onConfirm = { form.root = it; work.pop() },
                onDismiss = work::pop, onClose = work::close)
        }
        Panel.BROWSE -> if (selected != null) RemotePathPickerBottomSheet(
            selected, selected.defaultRemoteRoot.orEmpty(), onConfirm = { path ->
                work.pop()
                if (path != (selected.defaultRemoteRoot ?: "/")) {
                    work.newAccount(selected)
                    work.account.root = path
                }
            }, onDismiss = work::pop, onClose = work::close)
        Panel.ACCOUNT_INFO -> if (selected != null) {
            val linked = state.rules.filter { it.accountId == selected.id && !it.options.archived }
            SlideSheet("账号详情", work::close, work.backOrNull()) {
                Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).warmSurface(20.dp).padding(15.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    IconTile(SlideIcons.Drive)
                    Column(Modifier.weight(1f)) {
                        SlideText(selected.name, 13.5, 600)
                        SlideText("${selected.protocol.label} · 根目录 ${selected.defaultRemoteRoot ?: "/"}",
                            11.5, color = Ink.TextMuted, lines = 3)
                    }
                    TextLink("编辑", SlideIcons.Edit) { work.newAccount(selected) }
                }
                SlideGroup {
                    SlideRow("浏览远端目录", "点选并新建子文件夹", SlideIcons.Folder) { work.push(Panel.BROWSE) }
                    SlideDivider()
                    SlideRow(if (work.busy) "测试中…" else "测试连接", icon = SlideIcons.Wifi, enabled = !work.busy) {
                        test(AccountEditor(selected).draft())
                    }
                }
                FormFeedback(work)
                Row(Modifier.fillMaxWidth().padding(2.dp, 3.dp, 2.dp, 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    SlideText("关联规则 · ${linked.size}", 12, color = Ink.TextMuted)
                    TextLink("新建规则", SlideIcons.Plus) { work.create(state, preferred = selected) }
                }
                if (linked.isEmpty()) Hint("还没有关联规则。新建时会自动选用这个账号。")
                else SlideGroup {
                    linked.forEachIndexed { i, rule ->
                        if (i > 0) SlideDivider()
                        SlideRow(rule.displayName, rule.remotePath + if (rule.active) "" else " · 已暂停",
                            SlideIcons.Folder) { work.open(rule) }
                    }
                }
                TextLink("删除账号", SlideIcons.Trash, danger = true) { work.push(Panel.DELETE_ACCOUNT) }
            }
        }
        Panel.DELETE_ACCOUNT -> if (selected != null) {
            val count = state.rules.count { it.accountId == selected.id }
            ConfirmAction("删除存储账号", "删除「${selected.name}」和关联的 $count 条规则？手机和远端的文件将保留。",
                "删除账号", work) { vm.deleteAccount(selected.id); work.close() }
        }
        else -> Unit
    }
}

@Composable
internal fun DirectoryButton(title: String, path: String, label: String, icon: ImageVector = SlideIcons.Folder, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().slideSurface(13.dp, Ink.Background, Ink.AccentBorder)
        .clickable(role = Role.Button, onClick = onClick).padding(13.dp, 12.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), Ink.SoftInk)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            SlideText(title, 12.5, 600)
            SlideText(path, 11.5, 600, Ink.AccentText, lines = 3)
        }
        TextLink("$label ›", onClick = onClick)
    }
}

internal fun SyncWorkspace.backOrNull(): (() -> Unit)? = if (stack.size > 1) this::pop else null

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun FormFeedback(work: SyncWorkspace) {
    val message = work.inlineError ?: work.inlineSuccess ?: return
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(message) {
        withFrameNanos { }
        requester.bringIntoView()
    }
    Box(Modifier.bringIntoViewRequester(requester).semantics { liveRegion = LiveRegionMode.Polite }) {
        SlideNotice(message, work.inlineError != null)
    }
}

@Composable
internal fun ConfirmAction(title: String, message: String, action: String, work: SyncWorkspace, danger: Boolean = true, confirm: () -> Unit) {
    SlideSheet(title, work::close, work::pop, dock = {
        SlideButton("取消", primary = false, onClick = work::pop)
        SlideButton(action, Modifier.weight(1f), danger = danger, enabled = !work.busy, onClick = confirm)
    }) {
        SlideNotice(message, danger)
        FormFeedback(work)
    }
}
