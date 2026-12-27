package com.local.slidebox.ui.screen

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.local.slidebox.LocalAppContainer
import com.local.slidebox.data.mediaDestinationPath
import com.local.slidebox.data.screenshots.*
import com.local.slidebox.data.sync.*
import com.local.slidebox.ui.component.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun ArchiveRule.summary(unlocked: Boolean) = when (action) {
    ShotAction.KEEP -> "留在截图相册"
    ShotAction.MOVE -> "移到 ${folder.trimEnd('/').substringAfterLast('/')}"
    ShotAction.COPY -> "复制到 ${Uri.parse(folder).lastPathSegment.orEmpty().substringAfterLast('/')}"
    ShotAction.UPLOAD -> if (unlocked) "上传到 $folder" else "上传至远端"
    ShotAction.CLEAN -> "$days 天后提醒清理"
}

@Composable
internal fun RuleEditor(form: ScreenshotDraft, accounts: List<SyncAccount>, access: SyncAccess,
    busy: Boolean, error: String?, close: () -> Unit, openAccounts: () -> Unit, save: (ArchiveRule?) -> Unit) {
    val app = LocalAppContainer.current
    val rule = form.editing ?: return
    var browsing by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    val account = accounts.find { it.id == rule.account }
    fun update(r: ArchiveRule) { if (!busy) { form.editing = r; localError = null } }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching {
            app.contentResolver.takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            update(rule.copy(folder = uri.toString()))
        }.onFailure { localError = "无法保存文件夹权限" }
    }
    if (browsing && access.open && account != null) {
        RemotePathPickerBottomSheet(account = account, initialPath = rule.folder,
            onConfirm = { update(rule.copy(folder = it)); browsing = false },
            onDismiss = { browsing = false }, accounts = accounts, onAdd = { browsing = false; openAccounts() },
            onPickAccount = { a, path -> update(rule.copy(account = a.id, folder = path)); browsing = false })
        return
    }
    SlideSheet(if (form.editIndex < 0) "添加分类规则" else "编辑分类规则", close, dock = {
        if (form.editIndex >= 0) TextLink("移除规则", danger = true) { if (!busy) save(null) }
        SlideButton("保存规则", Modifier.weight(1f), enabled = !busy) {
            val path = rule.folder.trim()
            val r = rule.copy(name = rule.name.trim(), prompt = rule.prompt.trim(), folder = path)
            localError = when {
                r.name.isEmpty() || r.prompt.isEmpty() -> "请填写分类名称和识别条件"
                r.action == ShotAction.MOVE && (mediaDestinationPath(path) == null || ScreenshotPolicy.isScreenshotFolder(path)) ->
                    "请选择截图目录以外的 Pictures 或 DCIM 相册"
                r.action == ShotAction.UPLOAD && (!access.open || account == null) -> "请先解锁并选择账号"
                r.action == ShotAction.UPLOAD && SyncRuleRemotePathValidator.validate(path) != null -> "请选择有效的远端目录"
                r.action == ShotAction.COPY && path.isBlank() -> "请选择文件夹"
                r.action == ShotAction.CLEAN && r.days !in 1..90 -> "保留天数应为 1 至 90"
                else -> null
            }
            if (localError == null) save(if (r.action == ShotAction.UPLOAD)
                r.copy(target = ScreenshotPolicy.targetKey(checkNotNull(account), path)) else r)
        }
    }) {
        (localError ?: error)?.let { SlideNotice(it, true) }
        if (form.editIndex < 0) {
            SlideLabel("从示例开始")
            OptionWrap {
                listOf("聊天记录", "支付凭证", "学习资料", "表情包", "临时截图").forEach { name ->
                    OptionChip(name, rule.name == name) {
                        update(ArchiveRule(name, "截图内容属于$name", if (name == "临时截图") ShotAction.CLEAN
                            else ShotAction.MOVE, "Pictures/$name/"))
                    }
                }
            }
        }
        SlideField(rule.name, "分类名称") { update(rule.copy(name = it)) }
        Spacer(Modifier.height(10.dp))
        SlideField(rule.prompt, "识别条件，例如包含付款金额和交易时间", lines = 3) { update(rule.copy(prompt = it)) }
        Spacer(Modifier.height(16.dp))
        SlideLabel("匹配后")
        OptionWrap {
            ShotAction.entries.filter { it != ShotAction.CLEAN || Build.VERSION.SDK_INT >= 30 }.forEach { action ->
                OptionChip(action.label, action == rule.action) {
                    val change = { if (action != rule.action) update(rule.copy(action = action, account = "", target = "",
                        folder = if (action == ShotAction.MOVE) "Pictures/${rule.name}/" else "")) }
                    if (action == ShotAction.UPLOAD) access.run(change) else change()
                }
            }
        }
        when (rule.action) {
            ShotAction.MOVE -> {
                var pick by remember { mutableStateOf(false) }
                SlideField(rule.folder, "Pictures/相册名称/") { update(rule.copy(folder = it)) }
                TextLink("选择已有相册", SlideIcons.Folder) { pick = !pick }
                if (pick) {
                    val albums by produceState<List<String>>(emptyList()) {
                        value = withContext(Dispatchers.IO) {
                            app.mediaRepository.loadAlbums().getOrNull().orEmpty().mapNotNull { mediaDestinationPath(it.relativePath) }
                                .filterNot(ScreenshotPolicy::isScreenshotFolder).distinct()
                        }
                    }
                    albums.forEach { path -> SlideChoice(path, selected = path == rule.folder) {
                        update(rule.copy(folder = path)); pick = false
                    } }
                }
                Hint("直接移动原图。可输入新相册路径，系统要求授权时可批量确认。")
            }
            ShotAction.COPY -> DirectoryButton("手机文件夹", Uri.parse(rule.folder).lastPathSegment ?: "未选择", "选择目录") {
                folderPicker.launch(null)
            }
            ShotAction.UPLOAD -> if (access.open) {
                OptionWrap {
                    accounts.forEach { a -> OptionChip(a.name, a.id == rule.account) {
                        if (a.id != rule.account) update(rule.copy(account = a.id, folder = a.defaultRemoteRoot ?: "/Screenshots"))
                    } }
                    OptionChip("管理账号", false) { openAccounts() }
                }
                if (account?.protocol == SyncProtocol.FTP) SlideNotice("FTP 明文传输，请仅在可信网络中使用。", true)
                DirectoryButton("远端目录", rule.folder.ifBlank { "请选择账号" }, "选择目录") {
                    if (account == null) openAccounts() else browsing = true
                }
            } else SlideRow("验证 PIN", icon = SlideIcons.Lock) { access.run {} }
            ShotAction.CLEAN -> {
                SlideField(if (rule.days == 0) "" else rule.days.toString(), "保留天数", keyboard = KeyboardType.Number) {
                    update(rule.copy(days = it.toIntOrNull() ?: 0))
                }
                Hint("分类后保留 1 至 90 天，到期后集中确认移入系统回收站，不会永久删除。")
            }
            ShotAction.KEEP -> Hint("保留在原相册，不复制、不上传原图。")
        }
        if (rule.action in setOf(ShotAction.UPLOAD, ShotAction.COPY) && Build.VERSION.SDK_INT >= 30) {
            Spacer(Modifier.height(14.dp))
            SlideLabel("副本校验成功后")
            OptionWrap {
                OriginalPolicy.entries.forEach { option ->
                    OptionChip(option.label, rule.original == option) { update(rule.copy(original = option)) }
                }
            }
            if (rule.original == OriginalPolicy.TRASH) Hint("移入系统回收站。系统不允许直接回收时会等待授权。")
        }
    }
}
