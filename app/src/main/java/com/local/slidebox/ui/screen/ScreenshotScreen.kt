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
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import coil.compose.AsyncImage
import com.local.slidebox.data.db.ScreenshotItem
import com.local.slidebox.data.model.MediaOperationResult
import com.local.slidebox.data.screenshots.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Deliberately held only in memory, also when temporarily visiting the account picker. */
internal class ScreenshotDraft(initial: ScreenshotConfig) {
    var settings by mutableStateOf(initial)
    var secret by mutableStateOf("")
    var remote by mutableStateOf(initial.accountId.isNotEmpty())
    var expanded by mutableStateOf(initial.enabled)
}

@Composable
internal fun ScreenshotScreen(
    form: ScreenshotDraft,
    hasPermission: Boolean,
    requestPermission: () -> Unit,
    openSettings: () -> Unit,
    back: () -> Unit,
    openAccounts: () -> Unit
) {
    val app = LocalAppContainer.current
    val store = remember { ScreenshotStore(app) }
    val archive = remember { ScreenshotArchive(app) }
    val dao = app.database.screenshots()
    val pending by remember { dao.pending() }.collectAsState(emptyList())
    val recent by remember { dao.recent() }.collectAsState(emptyList())
    val accounts by app.syncRepository.accounts.collectAsState(emptyList())
    val access = rememberSyncAccess(true, true)
    val scope = rememberCoroutineScope()
    val cfg = form.settings
    val nas = form.remote
    val selected = accounts.firstOrNull { it.id == cfg.accountId }
    var busy by remember { mutableStateOf(false) }
    var browsing by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<ScreenshotConfig?>(null) }
    var clear by remember { mutableStateOf(false) }
    var trashId by rememberSaveable { mutableStateOf<Long?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun update(value: ScreenshotConfig) {
        if (busy) return
        form.settings = value
        error = null
        message = null
    }
    fun runAction(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        message = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                confirmation = null
                val reason = e.message?.takeIf { it.firstOrNull()?.code in 0x4e00..0x9fff }
                error = reason ?: "操作失败，请检查接口、网络或目录权限。原图已保留。"
            } finally { busy = false }
        }
    }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runAction {
            withContext(Dispatchers.IO) {
                app.contentResolver.takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            form.settings = form.settings.copy(tree = uri.toString())
        }
    }
    val trash = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val id = trashId
        trashId = null
        if (id != null && result.resultCode == android.app.Activity.RESULT_OK) runAction {
            dao.find(id)?.let { archive.finishTrash(it) }
        } else message = "已保留原图"
    }

    if (access.prompt) { SyncPinSheet(access); return }
    if (browsing && selected != null && access.open) {
        RemotePathPickerBottomSheet(account = selected, initialPath = cfg.remoteDirectory,
            onConfirm = { update(cfg.copy(remoteDirectory = it)); browsing = false },
            onDismiss = { browsing = false }, accounts = accounts, onAdd = { browsing = false; openAccounts() },
            onPickAccount = { account, path -> update(cfg.copy(accountId = account.id, remoteDirectory = path)); browsing = false })
        return
    }
    if (clear) {
        SlideSheet("清除 API 配置", { clear = false }, dock = {
            SlideButton("取消", primary = false) { clear = false }
            SlideButton("关闭并清除", Modifier.weight(1f), danger = true, enabled = !busy) {
                runAction {
                    withContext(Dispatchers.IO) { store.forget() }
                    form.settings = store.current()
                    form.secret = ""
                    form.remote = false
                    form.expanded = false
                    clear = false
                    message = "已关闭功能并清除 API 配置"
                }
            }
        }) {
            SlideNotice("停止分析新截图，清除接口、模型、密钥和归档目录设置。已归档文件和待确认记录将保留。", true)
            error?.let { SlideNotice(it, true) }
        }
        return
    }
    val draft = confirmation
    if (draft != null) {
        val remote = draft.accountId.isNotEmpty()
        val destination = selected?.takeIf { remote && access.open && draft.matchesTarget(it) }
        var approved by remember(draft, destination != null) { mutableStateOf(false) }
        SlideSheet("允许分析新截图？", { if (!busy) confirmation = null }, dock = {
            SlideButton("取消", primary = false, enabled = !busy) { confirmation = null }
            SlideButton("同意并开启", Modifier.weight(1f), enabled = !busy && (!remote || (destination != null && approved))) {
                runAction {
                    withContext(Dispatchers.IO) { store.save(draft, form.secret) }
                    form.settings = store.current()
                    form.secret = ""
                    confirmation = null
                    message = "已保存，将从现在开始处理新截图"
                    if (Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }) {
            SlideNotice("新截图的压缩预览将自动发送到 ${Uri.parse(draft.endpoint).host.orEmpty()}。截图可能包含聊天、验证码或付款信息，分析可能产生接口费用。", true)
            if (destination != null) {
                val endpoint = SyncRemoteEndpointIdentity.from(destination)
                SlideNotice(buildString {
                    append("需归档的截图原图将自动上传至 ${destination.name}\n")
                    append("${endpoint.protocol.name} · ${endpoint.host} · 端口 ${endpoint.port}\n")
                    endpoint.share?.let { append("共享 $it\n") }
                    endpoint.domain?.let { append("域 $it\n") }
                    append("用户 ${endpoint.username}\n目录 ${draft.remoteDirectory.trim()}")
                })
                OptionsGrid(1, columns = 1) {
                    ConditionTile("确认远端归档目标", "允许将原图上传至上述账号和目录", approved) {
                        if (!busy) approved = it
                    }
                }
            } else if (remote) {
                SlideNotice("远端账号已变更或不可用，请返回重新选择并确认目标。", true)
            }
            Hint("仅归档模型明确判定的图片。校验副本后，需在这里点「确认回收」才会回收原图。")
        }
        return
    }
    val expanded = form.expanded
    val saved = remember(cfg.revision) { store.current() }
    val paused = saved.activeRemoteAccountId != null &&
        !saved.matchesTarget(accounts.singleOrNull { it.id == saved.accountId })
    SlideSheet("AI 截图归档", { if (!busy) back() }, scrollable = false, dock = if (!expanded) null else ({
        SlideButton("测试连接", primary = false, enabled = !busy) {
            runAction {
                withContext(Dispatchers.IO) { VisionClient(app).test(store.credentials(cfg, form.secret)) }
                message = "连接成功，模型已正确响应"
            }
        }
        SlideButton(if (busy) "请稍候…" else if (cfg.enabled) "保存新设置" else "保存并开启", Modifier.weight(1f),
            icon = SlideIcons.Check, enabled = !busy && hasPermission) {
            runAction {
                ScreenshotPolicy.endpoint(cfg.endpoint, cfg.customApi)
                val candidate = if (nas) {
                    check(access.open && selected != null) { "请选择远端账号" }
                    cfg.copy(enabled = true, tree = "",
                        confirmedTarget = ScreenshotPolicy.targetKey(selected, cfg.remoteDirectory))
                } else {
                    check(cfg.tree.isNotBlank()) { "请选择归档目录" }
                    cfg.copy(enabled = true, accountId = "", confirmedTarget = "")
                }
                withContext(Dispatchers.IO) { store.credentials(candidate, form.secret) }
                confirmation = candidate
            }
        }
    })) {
        error?.let { SlideNotice(it, true) }
        message?.let { SlideNotice(it) }
        if (paused) SlideNotice("截图分析和归档已暂停。请重新选择归档目标并保存，确认后只处理新截图。", true)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, false)) {
            item {
                OptionsGrid(1, columns = 1) {
                    ConditionTile("截图后自动视觉分析", "仅分析开启后新增的截图，原图回收需二次确认", expanded) { on ->
                        if (!busy) {
                            if (!on && cfg.enabled) runAction {
                                withContext(Dispatchers.IO) { store.save(cfg.copy(enabled = false), "") }
                                form.settings = store.current()
                                form.secret = ""
                                form.expanded = false
                                message = "已停止分析，待回收记录仍可处理"
                            } else {
                                form.expanded = on
                                message = null
                                error = null
                            }
                        }
                    }
                }
                if (!hasPermission && (expanded || pending.isNotEmpty())) {
                    SlideGroup {
                        SlideRow("允许访问全部照片", "识别新增截图需要照片权限", SlideIcons.Gallery, onClick = requestPermission)
                        SlideDivider()
                        SlideRow("系统设置", onClick = openSettings)
                    }
                }
            }
            if (pending.isNotEmpty()) item { SlideLabel("待回收 · ${pending.size}") }
            items(pending, key = { "pending-${it.mediaId}" }) { item ->
                SlideGroup {
                    val detail = if (item.account.isEmpty()) Uri.parse(item.tree).lastPathSegment.orEmpty()
                    else if (access.open) (accounts.find { it.id == item.account }?.name ?: "账号不可用") + " · " + item.path.substringBeforeLast('/')
                    else "已归档至远端"
                    ShotRow(item, "已校验 · ${item.path.substringAfterLast('/')}", detail)
                    Row(Modifier.fillMaxWidth().padding(12.dp, 6.dp, 12.dp, 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        TextLink("保留原图") { runAction { dao.save(item.copy(status = ScreenshotItem.COPIED)) } }
                        SyncPill("确认回收", SlideIcons.Trash, danger = true, enabled = !busy && hasPermission) {
                            runAction {
                                val request = archive.requestTrash(item)
                                check(request is MediaOperationResult.PermissionRequired) { "无法申请回收，原图已保留" }
                                trashId = item.mediaId
                                trash.launch(IntentSenderRequest.Builder(request.pendingIntent.intentSender).build())
                            }
                        }
                    }
                }
            }
            if (expanded) item {
                SlideLabel("接口与模型")
                OptionWrap {
                    OptionChip("OpenAI 兼容", !cfg.customApi) { update(cfg.copy(customApi = false)) }
                    OptionChip("自定义接口", cfg.customApi) { update(cfg.copy(customApi = true)) }
                }
                SlideField(cfg.endpoint, "HTTPS API 地址", Modifier.padding(bottom = 8.dp), KeyboardType.Uri,
                    enabled = !busy) { update(cfg.copy(endpoint = it)) }
                if (cfg.customApi) Hint("填写完整的接口地址。自定义接口需接受 Chat Completions 图文请求并返回相同格式。")
                OptionWrap {
                    listOf("vision-small", "vision-large").forEach { model ->
                        OptionChip(model, cfg.model == model) { update(cfg.copy(model = model)) }
                    }
                }
                SlideField(cfg.model, "视觉模型名称，可自行填写", Modifier.padding(bottom = 8.dp),
                    enabled = !busy, description = "视觉模型名称") { update(cfg.copy(model = it)) }
                SlideField(form.secret, if (cfg.encryptedKey.isEmpty()) "API 密钥" else "已加密保存，留空沿用", keyboard = KeyboardType.Password,
                    obscure = true, enabled = !busy, description = "API 密钥") { form.secret = it; error = null }
                Hint("请使用服务商支持的视觉模型名称。测试连接仅发送空白测试图。")
                SlideLabel("保留与归档规则")
                SlideField(cfg.instructions, "填写希望保留或归档的截图", Modifier.padding(bottom = 12.dp), lines = 4,
                    enabled = !busy) { update(cfg.copy(instructions = it)) }
                SlideLabel("归档目标")
                OptionWrap {
                    OptionChip("手机文件夹", !nas) { if (!busy) form.remote = false }
                    OptionChip("远端账号", nas) { if (!busy) access.run { form.remote = true } }
                }
                if (!nas) {
                    DirectoryButton("归档目标目录", Uri.parse(cfg.tree).lastPathSegment ?: "选择本机文件夹", "选择目录") {
                        if (!busy) chooseFolder.launch(cfg.tree.takeIf { it.isNotBlank() }?.let(Uri::parse))
                    }
                    Hint("请选择独立于系统截图相册的文件夹。")
                } else if (access.open) {
                    OptionWrap {
                        accounts.forEach { account ->
                            OptionChip(account.name, account.id == cfg.accountId) {
                                if (account.id != cfg.accountId) update(cfg.copy(accountId = account.id,
                                    remoteDirectory = account.defaultRemoteRoot ?: "/Screenshots"))
                            }
                        }
                        OptionChip("管理同步账号", false) { if (!busy) openAccounts() }
                    }
                    if (selected?.protocol == SyncProtocol.FTP) SlideNotice("FTP 明文传输，仅在可信网络中使用。", true)
                    DirectoryButton("归档目标目录", if (selected == null) "请选择存储账号" else cfg.remoteDirectory, "选择目录") {
                        if (!busy) {
                            if (selected == null) openAccounts() else browsing = true
                        }
                    }
                } else SlideGroup {
                    SlideRow("验证 PIN", "验证后可查看和更改远端目录", SlideIcons.Lock) { access.run { form.remote = true } }
                }
                Hint(if (Build.VERSION.SDK_INT < 30) "Android 10 不支持系统回收站，只复制，不删除。"
                    else "保留的截图留在原相册。分析或归档失败时保留原图，后台处理可能延迟。")
                if (cfg.enabled && !paused && hasPermission) TextLink("立即检查", SlideIcons.Refresh) {
                    ScreenshotScheduler.scan(app)
                    message = "已安排检查开启后新增的截图"
                }
            }
            if (cfg.encryptedKey.isNotEmpty()) item {
                TextLink("关闭并清除 API 配置", danger = true) { if (!busy) clear = true }
            }
            if (recent.isNotEmpty()) item {
                Spacer(Modifier.height(8.dp))
                SlideLabel("最近处理")
            }
            items(recent, key = { "recent-${it.mediaId}" }) { item ->
                val text = when (item.status) {
                    ScreenshotItem.KEPT -> "AI 建议保留 · 原图未移动"
                    ScreenshotItem.TRASHED -> "已归档并移入系统回收站"
                    ScreenshotItem.COPIED -> "已归档 · 原图已保留"
                    else -> item.message
                }
                SlideGroup {
                    ShotRow(item, text, syncDate(item.added * 1000))
                    if (item.status == ScreenshotItem.FAILED && cfg.enabled && !paused &&
                        (item.added > cfg.since || (item.added == cfg.since && item.mediaId > cfg.firstId))) {
                        SlideRow("重试", icon = SlideIcons.Refresh, enabled = !busy) {
                            runAction {
                                dao.retry(item.mediaId)
                                ScreenshotScheduler.scan(app)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShotRow(item: ScreenshotItem, title: String, detail: String) {
    Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (item.status != ScreenshotItem.TRASHED) {
            AsyncImage(item.uri, "截图预览", modifier = Modifier.size(42.dp, 56.dp).clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop)
        } else IconTile(SlideIcons.Trash)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            SlideText(title, 13.5, 600, lines = 4)
            SlideText(detail, 11.5, color = Ink.TextMuted, lines = 3)
        }
    }
}
