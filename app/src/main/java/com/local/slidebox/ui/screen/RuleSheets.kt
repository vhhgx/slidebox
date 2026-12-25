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
import com.local.slidebox.data.albumKey
import com.local.slidebox.data.galleryPath
import com.local.slidebox.data.mediaDestinationPath
import com.local.slidebox.util.PhotoReadAccess
import kotlinx.coroutines.launch

internal val SyncConflictPolicy.title get() = when (this) {
    SyncConflictPolicy.KEEP_BOTH -> "保留两份"
    SyncConflictPolicy.PREFER_LOCAL -> "优先手机"
    SyncConflictPolicy.PREFER_REMOTE -> "优先远端"
    SyncConflictPolicy.SKIP -> "跳过冲突"
}

internal val SyncConflictPolicy.description get() = when (this) {
    SyncConflictPolicy.KEEP_BOTH -> "两个版本都保留，副本自动重命名"
    SyncConflictPolicy.PREFER_LOCAL -> "用手机版本覆盖远端同名文件"
    SyncConflictPolicy.PREFER_REMOTE -> "用远端版本覆盖手机同名文件"
    SyncConflictPolicy.SKIP -> "保持原状，稍后手动处理"
}

private val RuleEditor.description get() = when {
    options.aiOnly -> "归档校验后回收"
    mode.moving -> "校验后移入回收站"
    mode == SyncMode.TWO_WAY -> if (options.propagate) "联动删除" else "不联动"
    options.ignoreRemoved -> "删后不补传"
    else -> "自动补齐"
} + if (mode.moving || options.aiOnly) "" else " · ${policy.title}"

@Composable
internal fun RuleSheets(work: SyncWorkspace, state: SyncSettingsUiState, vm: SyncSettingsViewModel,
                        access: PhotoReadAccess, request: () -> Unit, safety: () -> Unit) {
    val form = work.editor
    val account = state.accounts.find { it.id == form.accountId }
    val original = form.original
    val app = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val options = form.options
    val busy = work.busy || state.isSyncing
    fun check(): Boolean {
        work.inlineError = form.validation() ?: if (account == null) "请选择有效的存储账号" else null
        return work.inlineError == null
    }
    fun save(run: Boolean) {
        if (busy || !check()) return
        val draft = form.draft()
        work.busy = true
        scope.launch {
            try {
                val saved = vm.saveRule(draft).getOrThrow()
                val path = saved.galleryPath()?.let(::mediaDestinationPath)
                val resident = form.residentOverride
                val applied = if (resident == null || path == null) true else runCatching {
                    app.albumRepository.setResident(path, resident)
                }.isSuccess
                work.busy = false
                work.go(SyncPage.RULES)
                if (!applied) vm.fail("规则已保存，常驻状态未更新，请在相册中重试")
                else if (!run) vm.notify("已保存 ${saved.displayName}")
                if (run) vm.startSync(listOf(saved))
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (e: Exception) {
                work.inlineError = e.message ?: "保存失败，请检查规则"
            } finally { work.busy = false }
        }
    }
    val photoMove = form.mode == SyncMode.PHONE_TO_REMOTE_MOVE && form.target?.type == SyncTargetType.ALBUM
    fun preview() {
        if (check()) vm.previewDraft(form.draft())
    }
    when (work.panel) {
        Panel.RELATED -> {
            val target = work.associatedTarget
            val related = state.rules.filter { !it.options.archived && it.galleryPath()?.albumKey() == target?.relativePath?.albumKey() }
            SlideSheet("关联规则 · ${target?.name}", work::close, dock = {
                SlideButton("新建规则", Modifier.weight(1f), icon = SlideIcons.Plus) { work.create(state, target) }
            }) {
                SlideGroup {
                    related.forEachIndexed { i, rule ->
                        if (i > 0) SlideDivider()
                        val name = state.accounts.find { it.id == rule.accountId }?.name.orEmpty()
                        SlideRow(rule.displayName, "$name · ${rule.remotePath}", rule.kindIcon()) { work.open(rule) }
                    }
                }
            }
        }
        Panel.BASIC, Panel.MODE -> RuleBasics(work, state)
        Panel.LOCAL -> LocalDirectoryPicker(state.targets, form.target, access, request,
            onPick = { form.chooseTarget(it); work.pop() }, back = work::pop, close = work::close)
        Panel.REMOTE -> if (account != null) {
            RemotePathPickerBottomSheet(account, form.remotePath, allowTemplates = true, onConfirm = { form.remotePath = it; work.pop() },
                onDismiss = work::pop, accounts = state.accounts, onAdd = { work.newAccount() },
                onPickAccount = { value, path -> form.selectAccount(value, path); work.pop() }, onClose = work::close)
        } else LaunchedEffect(Unit) { work.pop(); work.newAccount() }
        Panel.DETAIL -> SlideSheet(if (original == null) "新建规则" else "规则详情", work::close, work.backOrNull(), dock = {
            SlideButton(if (photoMove) "上传并回收" else "立刻同步", primary = false, enabled = !busy) {
                if (check()) {
                    if (original == null || form.draft().asRule(original) != original || form.residentOverride != null)
                        work.push(Panel.SAVE_RUN)
                    else {
                        work.go(SyncPage.RULES)
                        vm.startSync(listOf(original))
                    }
                }
            }
            SlideButton(if (work.busy) "保存中…" else "保存规则", Modifier.weight(1f), icon = SlideIcons.Check,
                enabled = !busy) { save(false) }
        }) {
            RuleEndpoints(form.name,
                (if (options.aiOnly) "AI 视觉筛选归档" else form.mode.direction) + " · " + when {
                    !form.enabled -> "已暂停"
                    form.mode.moving || options.frequency == RuleFrequency.MANUAL -> "仅手动"
                    options.frequency == RuleFrequency.GLOBAL && !state.backgroundTwoWaySyncEnabled -> "全局后台已暂停"
                    else -> "自动调度已启用"
                }, form.target?.shortPath ?: "未选择", account?.name ?: "选择账号", form.remotePath, form.mode,
                form.enabled, { form.enabled = it }, { work.push(Panel.MODE) }, { work.push(Panel.LOCAL) }, { work.push(Panel.REMOTE) })
            if (original?.options?.invalid == true) SlideNotice("原规则配置损坏，已停用自动同步。请逐项核对后重新保存。", true)
            OptionsGrid(4) { i ->
                when (i) {
                    0 -> ConfigTile("计划与条件", options.schedule(form.mode, state.syncScheduleSettings.interval), SlideIcons.Clock,
                        !form.mode.moving && options.frequency != RuleFrequency.MANUAL) { work.push(Panel.PLAN) }
                    1 -> ConfigTile("文件过滤", options.filter.kinds.sorted().joinToString("·") { it.label } +
                        if (options.filter.minKb > 0) " ≥${options.filter.minKb}KB" else "", SlideIcons.Filter) { work.push(Panel.FILTER) }
                    2 -> ConfigTile("删除与冲突", form.description, SlideIcons.Shield) { work.push(Panel.POLICY) }
                    3 -> ConfigTile("照片归档", options.archive.label, SlideIcons.Image) { work.push(Panel.SORT) }
                }
            }
            SlideGroup {
                if (form.screenshot && form.mode == SyncMode.PHONE_TO_REMOTE_BACKUP) {
                    SlideRow("AI 截图归档", "只归档 AI 判定无需保留的截图", checked = options.aiOnly) {
                        form.options = options.copy(aiOnly = !options.aiOnly)
                    }
                    SlideDivider()
                }
                SlideRow("高级选项", "优先级、通知、加密与 Webhook", SlideIcons.Tune) { work.push(Panel.EXTRAS) }
            }
            if (original != null) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                RuleAction(Modifier.weight(1f), "复制规则", SlideIcons.Copy, false) {
                    val copy = form.draft().asRule(original)
                    work.close()
                    work.editor = RuleEditor(null, null, null, copyOf = copy)
                    work.push(Panel.BASIC)
                }
                RuleAction(Modifier.weight(1f), "存档规则", SlideIcons.Archive, true) { work.push(Panel.ARCHIVE) }
            }
            FormFeedback(work)
        }
        Panel.PLAN -> PlanSheet(work)
        Panel.FILTER -> FilterSheet(work, busy, ::preview)
        Panel.POLICY -> PolicySheet(work, state.syncSafetySettings, busy, ::preview, safety)
        Panel.SORT -> SortSheet(work)
        Panel.EXTRAS -> ExtraSheet(work)
        Panel.SAVE_RUN -> ConfirmAction("保存并同步", if (photoMove)
            "保存后立即上传。只有上传校验成功的手机原图会进入系统回收站。"
            else "「${form.name}」有未保存的配置。保存后将按新规则开始同步。",
            if (photoMove) "保存、上传并回收" else "保存并同步", work, false) { save(true) }
        Panel.ARCHIVE -> if (original != null) ConfirmAction("存档规则", "暂停「${original.displayName}」并保留已保存的配置和两端文件。可在同步设置中恢复。",
            "存档规则", work, false) { vm.archive(original, true); work.close() }
        Panel.MANAGE_ARCHIVE -> if (original != null) SlideSheet("已存档规则", work::close) {
            SlideGroup {
                SlideRow(original.displayName, "${original.toDraft().target.shortPath} ${original.mode.symbol} ${original.remotePath}", SlideIcons.Archive)
                SlideDivider()
                SlideRow("恢复规则", "恢复配置后仍保持暂停", SlideIcons.Refresh) { vm.archive(original, false); work.close() }
                SlideDivider()
                SlideRow("删除规则", icon = SlideIcons.Trash, danger = true) { work.push(Panel.DELETE_RULE) }
            }
        }
        Panel.DELETE_RULE -> if (original != null) ConfirmAction("删除规则", "删除「${original.displayName}」的配置和比对记录，两端文件保留。此操作无法撤销。",
            "删除规则", work) { vm.removeRule(original.id); work.close() }
        else -> Unit
    }
}


@Composable
private fun RuleBasics(work: SyncWorkspace, state: SyncSettingsUiState) {
    val form = work.editor
    val isNew = work.panel == Panel.BASIC
    val edit = form.options
    SlideSheet(if (isNew) "新建同步规则" else "规则名称与同步方向", work::close, work.backOrNull(), dock = {
        SlideButton(if (isNew) "下一步 · 配置规则" else "完成", Modifier.weight(1f), icon = SlideIcons.Check) {
            work.inlineError = when {
                edit.name.isBlank() -> "请填写规则名称"
                form.target == null -> "请选择手机目录"
                else -> SyncRuleRemotePathValidator.validate(form.remotePath)
            }
            if (work.inlineError == null) {
                if (isNew) work.push(Panel.DETAIL) else work.pop()
            }
        }
    }) {
        SlideLabel("规则名称")
        SlideField(edit.name, "例如 相机备份", Modifier.fillMaxWidth().padding(bottom = 12.dp), description = "规则名称") {
            form.options = edit.copy(name = it)
            work.clearFeedback()
        }
        SlideLabel("同步方向")
        OptionWrap {
            listOf(SyncMode.PHONE_TO_REMOTE_BACKUP, SyncMode.REMOTE_TO_PHONE_BACKUP, SyncMode.TWO_WAY,
                SyncMode.PHONE_TO_REMOTE_MOVE, SyncMode.REMOTE_TO_PHONE_MOVE).forEach { mode ->
                OptionChip(mode.direction, form.mode == mode) {
                    if (mode != SyncMode.PHONE_TO_REMOTE_BACKUP && edit.encryptionKey.isNotBlank()) {
                        work.inlineError = "切换方向前，请在高级选项中保存恢复密钥并关闭加密备份"
                    } else {
                        form.chooseMode(mode)
                        work.clearFeedback()
                    }
                }
            }
        }
        when (form.mode) {
            SyncMode.PHONE_TO_REMOTE_MOVE -> SlideNotice(
                if (form.target?.type == SyncTargetType.LOCAL_DIRECTORY) "手动上传并校验后，源文件将移入手机目录的同步回收站。"
                else "点「上传并回收」后，校验成功的手机原图将移入系统回收站。要保留原图，请选「手机 → 远端」。", true)
            SyncMode.REMOTE_TO_PHONE_MOVE -> SlideNotice("手动下载并校验后，源文件将移入远端回收目录。", true)
            SyncMode.PHONE_TO_REMOTE_BACKUP -> Hint("备份到远端，保留手机原文件。")
            SyncMode.REMOTE_TO_PHONE_BACKUP -> Hint("下载到手机，保留远端原文件。")
            SyncMode.TWO_WAY -> Hint("两端都可能发生更改，执行前请核对冲突和回收项。")
        }
        if (isNew) {
            SlideLabel("手机端目录")
            DirectoryButton("本地路径", form.target?.shortPath?.let { "/内部存储$it" } ?: "请选择手机目录",
                "选择路径", SlideIcons.Phone) { work.push(Panel.LOCAL) }
            Spacer(Modifier.height(12.dp))
            SlideLabel("远端账号与目录")
            OptionWrap {
                state.accounts.forEach { account ->
                    OptionChip(account.name, form.accountId == account.id) {
                        if (form.accountId != account.id) form.selectAccount(account)
                    }
                }
                AddOption("新账号") { work.newAccount() }
            }
            DirectoryButton("远端目标目录", form.remotePath, "浏览选择") { work.push(Panel.REMOTE) }
            if (form.copyOf != null) Hint("已复制规则配置，请改选路径后再保存。")
        } else {
            val path = form.target?.let { form.draft().asRule().galleryPath()?.let(::mediaDestinationPath) }
            if (path != null) {
                val repo = LocalAppContainer.current.albumRepository
                val library by repo.library.collectAsState(initial = null)
                val persistent = form.residentOverride ?: library?.let { value ->
                    when {
                        value.excluded.any { it.albumKey() == path.albumKey() } -> false
                        !form.mode.inbound -> true
                        else -> value.merge(emptyList()).any { it.relativePath.albumKey() == path.albumKey() }
                    }
                } ?: !form.mode.inbound
                SlideGroup {
                    SlideRow("常驻相册", "相册清空后，仍可在整理时选用此目录", checked = persistent) {
                        form.residentOverride = !persistent
                    }
                }
            }
        }
        FormFeedback(work)
    }
}
