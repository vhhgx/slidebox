@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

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
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.ContextCompat
import com.local.slidebox.data.sync.security.EncryptedCopy
import com.local.slidebox.data.sync.security.PasswordCipher
import kotlinx.coroutines.*
import java.time.LocalTime
import java.util.Locale

@Composable
internal fun PlanSheet(work: SyncWorkspace) {
    val editor = work.editor
    val o = editor.options
    val frequency = o.frequency
    val context = LocalContext.current
    fun update(value: SyncRuleOptions) { editor.options = value; work.clearFeedback() }
    fun time(index: Int?) {
        val initial = index?.let { LocalTime.parse(o.times[it]) } ?: LocalTime.now()
        TimePickerDialog(context, { _, h, m ->
            val value = "%02d:%02d".format(Locale.ROOT, h, m)
            val times = o.times.toMutableList()
            if (index != null) times[index] = value else times.add(value)
            update(o.copy(times = times.distinct().sorted()))
        }, initial.hour, initial.minute, true).show()
    }
    SlideSheet("计划与触发条件", work::close, work::pop, dock = {
        SlideButton("应用计划", Modifier.weight(1f), icon = SlideIcons.Check) {
            work.inlineError = o.validate()
            if (work.inlineError == null || editor.mode.moving) work.pop()
        }
    }) {
        if (editor.mode.moving) {
            SlideNotice("移动任务只支持手动确认执行。")
            return@SlideSheet
        }
        SlideLabel("同步频率")
        OptionWrap {
            RuleFrequency.entries.forEach { freq ->
                OptionChip(freq.label, frequency == freq) { update(o.copy(frequency = freq)) }
            }
        }
        if (frequency == RuleFrequency.WEEKLY) {
            SlideLabel("重复日期")
            OptionWrap {
                "一二三四五六日".forEachIndexed { index, day ->
                    val id = index + 1
                    val selected = id in o.days
                    OptionChip("周$day", selected) {
                        if (selected && o.days.size == 1) work.inlineError = "请至少保留一天"
                        else update(o.copy(days = if (selected) o.days - id else o.days + id))
                    }
                }
            }
        }
        if (frequency == RuleFrequency.WEEKLY || frequency == RuleFrequency.DAILY) {
            SlideLabel("执行时间点")
            FlowRow(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                o.times.forEachIndexed { index, value ->
                    Row(Modifier.slideSurface(10.dp, Ink.Background).padding(10.dp, 6.dp),
                        Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                        Row(Modifier.clickable(role = Role.Button) { time(index) }.widthIn(min = 64.dp),
                            Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                            SlideText(value, 12.5, 600)
                            Icon(SlideIcons.Time, null, Modifier.size(12.dp), Ink.TextMain)
                        }
                        if (o.times.size > 1) Icon(SlideIcons.X, "删除 $value", Modifier.size(16.dp).clickable {
                            update(o.copy(times = o.times - value))
                        }, Ink.TextPlaceholder)
                    }
                }
                if (o.times.size < 4) AddOption("添加时间", pill = false) { time(null) }
            }
        }
        if (frequency != RuleFrequency.MANUAL) {
            SlideLabel("网络要求")
            OptionWrap {
                RuleNetwork.entries.forEach { net ->
                    OptionChip(net.label, o.network == net) { update(o.copy(network = net)) }
                }
            }
            if (o.network == RuleNetwork.SSID) WifiName(o.ssid) { update(o.copy(ssid = it)) }
            SlideLabel("运行条件（点亮启用）")
            val instant = !editor.mode.inbound
            OptionsGrid(if (instant) 4 else 3) { i ->
                when (if (instant) i else i + 1) {
                    0 -> ConditionTile("即时同步", "有新图即合并", o.instant) { update(o.copy(instant = it)) }
                    1 -> ConditionTile("仅充电时", "避免后台耗电", o.charging) { update(o.copy(charging = it)) }
                    2 -> ConditionTile("需要 VPN", "安全隧道", o.vpn) { update(o.copy(vpn = it)) }
                    3 -> ConditionTile("允许漫游", "移动网络漫游", o.roaming) { update(o.copy(roaming = it)) }
                }
            }
        }
        FormFeedback(work)
    }
}

@Composable
internal fun WifiName(value: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    var precise by remember { mutableStateOf(granted()) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { precise = granted() }
    SlideField(value, "Wi-Fi 名称，如 家庭 Wi-Fi", Modifier.padding(bottom = 8.dp), onChange = onChange)
    if (!precise) SlideGroup {
        SlideRow("允许识别 Wi-Fi", "Android 读取网络名需要精确位置权限。无法识别时将暂停自动执行。", SlideIcons.Wifi) {
            request.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        }
    } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
        SlideGroup {
            SlideRow("后台识别 Wi-Fi", "需开启系统定位并在权限设置中允许后台访问位置。仅用于匹配网络名。", SlideIcons.Wifi) {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
            }
        }
    }
}

@Composable
private fun rememberSource(form: RuleEditor): Result<List<SourceFile>>? {
    val repo = LocalAppContainer.current.syncRepository
    val source by produceState<Result<List<SourceFile>>?>(null, form.target, form.accountId, form.remotePath,
        form.mode, form.options.archive == ArchiveMode.TAKEN) {
        value = null
        value = try { Result.success(repo.filterSource(form.draft().asRule(form.original))) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { Result.failure(e) }
    }
    return source
}

@Composable
internal fun FilterSheet(work: SyncWorkspace, busy: Boolean, preview: () -> Unit) {
    val form = work.editor
    val f = form.options.filter
    val source = rememberSource(form)
    val files = source?.getOrNull()
    val now = remember { System.currentTimeMillis() }
    var count by remember(files, f) { mutableStateOf<Int?>(null) }
    LaunchedEffect(files, f) {
        if (files != null) {
            count = withContext(Dispatchers.Default) {
                files.count { f.accepts(it.key, it.size, it.modified, now) }
            }
        }
    }
    var size by remember { mutableStateOf(f.minKb.toString()) }
    fun update(value: RuleFilter) {
        work.clearFeedback()
        form.options = form.options.copy(filter = value)
    }
    SlideSheet("文件过滤", work::close, work::pop, dock = {
        SlideButton("预览命中", primary = false, enabled = !busy, onClick = preview)
        SlideButton("应用过滤", Modifier.weight(1f), icon = SlideIcons.Check) {
            when {
                f.kinds.isEmpty() -> work.inlineError = "请至少选择一种文件类型"
                form.target?.type == SyncTargetType.ALBUM && FileKind.IMAGE !in f.kinds ->
                    work.inlineError = "手机相册仅支持照片，请包含照片或改用系统目录"
                else -> work.pop()
            }
        }
    }) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).warmSurface(13.dp).padding(12.dp,10.dp),
            Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                SlideText(when {
                    source?.isFailure == true -> "暂时无法统计"
                    files == null || count == null -> "正在统计文件…"
                    else -> "命中 $count / ${files.size} 个文件"
                }, 12, 600, Color(0xFF9A3412), Modifier.weight(1f))
                TextLink("预览明细", SlideIcons.Eye) { if (!busy) preview() }
            }
            Box(Modifier.fillMaxWidth().height(5.dp).background(Ink.AccentBorder, CircleShape)) {
                Spacer(Modifier.fillMaxHeight().fillMaxWidth(((count ?: 0).toFloat() / (files?.size ?: 0).coerceAtLeast(1)).coerceAtMost(1f))
                    .background(Ink.Accent, CircleShape))
            }
        }
        SlideLabel("包含的文件类型")
        OptionsGrid(4, 7.dp, 4) { i ->
            val kind = FileKind.entries[i]
            val enabled = kind in f.kinds
            val color = if (enabled) Ink.AccentText else Color(0xFF52525B)
            val icon = when (kind) {
                FileKind.IMAGE -> SlideIcons.Image
                FileKind.VIDEO -> SlideIcons.Video
                FileKind.DOCUMENT -> SlideIcons.Doc
                FileKind.OTHER -> SlideIcons.File
            }
            Column(Modifier.fillMaxWidth().slideSurface(13.dp, if (enabled) Color(0xFFFFF2E7) else Ink.Background,
                if (enabled) Ink.AccentBorder else Line)
                .toggleable(enabled, role = Role.Checkbox) {
                    if (!it && f.kinds.size == 1) work.inlineError = "请至少保留一种文件类型"
                    else update(f.copy(kinds = if (it) f.kinds + kind else f.kinds - kind))
                }.padding(4.dp, 10.dp), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
                Icon(icon, null, Modifier.size(17.dp), color)
                SlideText(kind.label, 11.5, if (enabled) 650 else 550, color)
            }
        }
        if (form.target?.type == SyncTargetType.ALBUM && f.kinds.any { it != FileKind.IMAGE }) {
            Hint("相册只读取照片。同步视频或文档时，请在手机目录中选择「系统目录」。")
        }
        SlideLabel("体积与时间限制")
        OptionsGrid(2) { i ->
            Column(Modifier.fillMaxSize().slideSurface(13.dp, Ink.Background).padding(10.dp,10.dp,10.dp,9.dp),
                Arrangement.spacedBy(6.dp)) {
                if (i == 0) {
                    SlideText("最小体积 (KB)", 11, 500, Ink.TextMuted)
                    SlideField(size, "0", keyboard = KeyboardType.Number, description = "最小体积") {
                        if (it.length <= 6 && it.all { c -> c in '0'..'9' }) {
                            size = it
                            update(f.copy(minKb = it.toIntOrNull() ?: 0))
                        }
                    }
                } else {
                    SlideText("修改时间范围", 11, 500, Ink.TextMuted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(0, 7, 30).forEach { days ->
                            OptionChip(if (days == 0) "不限" else "${days}天", f.ageDays == days, true) {
                                update(f.copy(ageDays = days))
                            }
                        }
                    }
                }
            }
        }
        SlideLabel("排除目录与后缀（逗号分隔）")
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
            SlideField(f.excludes, "排除目录，如 缓存", Modifier.weight(1f)) { update(f.copy(excludes = it)) }
            SlideField(f.suffixes, "排除后缀，如 tmp, gif", Modifier.weight(1f)) { update(f.copy(suffixes = it)) }
        }
        FormFeedback(work)
    }
}

@Composable
internal fun PolicySheet(work: SyncWorkspace, safetySettings: SyncSafetySettings, busy: Boolean, preview: () -> Unit, safety: () -> Unit) {
    val form = work.editor
    val o = form.options
    SlideSheet("删除与冲突策略", work::close, work::pop, dock = {
        SlideButton("预览变化", primary = false, enabled = !busy, onClick = preview)
        SlideButton("确定", Modifier.weight(1f), icon = SlideIcons.Check, onClick = work::pop)
    }) {
        SlideLabel("删除行为 · ${form.mode.direction}")
        when {
            o.aiOnly -> SlideNotice("AI 判定保留的截图留在相册。归档副本校验成功后，需再次确认才回收原图。")
            form.mode.moving -> SlideNotice("校验副本无误后再将源文件移入回收站，移动需手动确认。", true)
            form.mode == SyncMode.TWO_WAY -> OptionsGrid(1, columns = 1) {
                ConditionTile("两端联动删除", "一端删除时，同步回收另一端未修改的副本", o.propagate) {
                    form.options = o.copy(propagate = it)
                }
            }
            else -> OptionsGrid(1, columns = 1) {
                ConditionTile("目标删除后不补传", "在目标端手动删掉后，只要原文件没变就不再重复传输", o.ignoreRemoved) {
                    form.options = o.copy(ignoreRemoved = it)
                }
            }
        }
        SlideLabel("同名冲突处理")
        OptionsGrid(4) { i ->
            val policy = SyncConflictPolicy.entries[i]
            val detail = when {
                form.mode == SyncMode.TWO_WAY -> policy.description
                policy == SyncConflictPolicy.PREFER_LOCAL && form.mode.inbound -> "保留手机文件，跳过下载"
                policy == SyncConflictPolicy.PREFER_REMOTE && !form.mode.inbound -> "保留远端文件，跳过上传"
                else -> policy.description
            }
            ConfigTile(policy.title, detail, on = form.policy == policy) { form.policy = policy }
        }
        SlideGroup {
            SlideRow("全局批量删除保护", if (form.mode == SyncMode.PHONE_TO_REMOTE_MOVE && form.target?.type == SyncTargetType.ALBUM)
                "手动上传并回收时只处理校验成功的原图，不重复确认"
            else if (safetySettings.deletionGuardEnabled)
                "超过 ${safetySettings.maxDeleteCount} 项或 ${safetySettings.maxDeletePercent}% 时暂停 · 去设置修改"
            else "已关闭 · 去设置开启", SlideIcons.Shield, onClick = safety)
        }
        FormFeedback(work)
    }
}

@Composable
internal fun SortSheet(work: SyncWorkspace) {
    val form = work.editor
    val o = form.options
    SlideSheet("照片归档方式", work::close, work::pop, dock = {
        SlideButton("确定", Modifier.weight(1f), icon = SlideIcons.Check, onClick = work::pop)
    }) {
        if (form.mode == SyncMode.TWO_WAY) {
            SlideNotice("双向同步需保持两端目录一致。切换为单向备份后可选归档方式。")
        } else {
            SlideGroup {
                ArchiveMode.entries.forEachIndexed { i, mode ->
                    if (i != 0) SlideDivider()
                    val detail = if (mode == ArchiveMode.TAKEN && form.mode.inbound) {
                        "远端列表没有拍摄时间，将使用修改时间"
                    } else mode.detail
                    SlideChoice(mode.label, detail, mode == o.archive) { form.options = o.copy(archive = mode) }
                }
            }
            SlideLabel("目标路径预览")
            val sample = rememberSource(form)?.getOrNull()?.firstOrNull()
            val now = remember { System.currentTimeMillis() }
            val path = o.archive.target(sample?.key ?: "照片.jpg", sample?.modified ?: now, sample?.taken, now)
            val root = if (form.mode.inbound) form.target?.shortPath.orEmpty() else form.remotePath
            val suffix = if (o.encryptionKey.isBlank()) "" else ".sbx"
            SlideNotice((if (sample == null) "示例 · " else "") + "${root.trimEnd('/')}/$path$suffix")
        }
    }
}

@Composable
internal fun ExtraSheet(work: SyncWorkspace) {
    val form = work.editor
    val o = form.options
    var encrypted by remember { mutableStateOf(o.encryptionKey.isNotBlank()) }
    var hook by remember { mutableStateOf(o.encryptedHook.isNotBlank()) }
    var endpoint by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var confirmed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val initialized = o.encryptionKey.isNotBlank()
    val canEncrypt = form.mode == SyncMode.PHONE_TO_REMOTE_BACKUP
    val hasHook = o.encryptedHook.isNotBlank()
    var needsKey by remember { mutableStateOf(o.encryptionKey == SyncConfigSnapshot.KEY_REQUIRED) }
    var checkedKey by remember { mutableStateOf(!initialized || needsKey) }
    var allowPlain by remember { mutableStateOf(false) }
    val askKey = encrypted && (!initialized || reveal)
    val canBatch = !form.mode.moving
    LaunchedEffect(encrypted, reveal) {
        if (!encrypted || needsKey) return@LaunchedEffect
        if (initialized && (!checkedKey || reveal)) {
            val stored = withContext(Dispatchers.IO) {
                runCatching { PasswordCipher().decrypt(o.encryptionKey) }.getOrDefault("")
            }
            needsKey = !EncryptedCopy.validKey(stored)
            checkedKey = true
            if (reveal && !needsKey) key = stored
        } else if (!initialized && key.isEmpty()) {
            key = withContext(Dispatchers.Default) { EncryptedCopy.generateKey() }
        }
    }
    fun applyChanges() {
        val url = endpoint.trim()
        if (hook && (!hasHook || url.isNotEmpty()) && SyncFeedback.endpoint(url) == null) {
            work.inlineError = "请填写有效的 HTTPS Webhook 地址"
            return
        }
        if (encrypted && needsKey && !EncryptedCopy.validKey(key)) {
            work.inlineError = "请填写原有的 32 字节 Base64 恢复密钥"
            return
        }
        if (initialized && !encrypted && !allowPlain) {
            work.inlineError = "请先确认改为明文备份"
            return
        }
        if (encrypted && !initialized && (!confirmed || !EncryptedCopy.validKey(key))) {
            work.inlineError = "请先保存恢复密钥并勾选确认"
            return
        }
        work.busy = true
        scope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    val cipher = PasswordCipher()
                    o.copy(
                        encryptedHook = when { !hook -> ""; url.isBlank() -> o.encryptedHook; else -> cipher.encrypt(url) },
                        encryptionKey = when {
                            !encrypted -> ""
                            initialized && !needsKey -> o.encryptionKey
                            else -> cipher.encrypt(key.trim())
                        }
                    )
                }
                form.options = updated
                work.busy = false
                work.pop()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { work.inlineError = "设备密钥暂时不可用，请重试" }
            finally { work.busy = false }
        }
    }
    SlideSheet("高级选项", work::close, work::pop, dock = {
        SlideButton("确定", Modifier.weight(1f), icon = SlideIcons.Check, enabled = !work.busy && (!encrypted || checkedKey), onClick = ::applyChanges)
    }) {
        SlideLabel("传输优先级")
        OptionWrap {
            RulePriority.entries.forEach { p ->
                OptionChip(p.label, o.priority == p) { form.options = o.copy(priority = p) }
            }
        }
        SlideLabel("开关选项")
        OptionsGrid(1 + (if (canBatch) 1 else 0) + (if (canEncrypt) 1 else 0)) { i ->
            when {
                i == 0 && canBatch -> ConditionTile("参与全部同步", "点「同步全部」时包含", o.batch) {
                    form.options = o.copy(batch = it)
                }
                i == 1 && canEncrypt -> ConditionTile("加密远端副本", "需保存恢复密钥", encrypted) {
                    encrypted = it
                    allowPlain = false
                    work.clearFeedback()
                }
                else -> ConditionTile("Webhook 回调", "推送同步结果", hook) { hook = it; work.clearFeedback() }
            }
        }
        if (encrypted && needsKey) {
            SlideNotice("本机无法读取原密钥。请粘贴之前保存的恢复密钥，再继续加密备份。", true)
            SlideField(key, "粘贴原恢复密钥", keyboard = KeyboardType.Password, obscure = true) {
                key = it
                work.clearFeedback()
            }
        } else if (encrypted && initialized && !reveal) {
            TextLink("查看恢复密钥", SlideIcons.Lock) { reveal = true }
        }
        if (askKey && !needsKey && key.isNotEmpty()) {
            SlideNotice("请长按并将密钥保存到安全位置。更换设备或删除规则后，需要它来解密 .sbx 副本。")
            SelectionContainer {
                SlideText(key, 12, 600, modifier = Modifier.fillMaxWidth().slideSurface(12.dp, Ink.Background)
                    .padding(12.dp), lines = 4)
            }
            if (!initialized) SlideRow("已安全保存恢复密钥", checked = confirmed) {
                confirmed = !confirmed
                work.clearFeedback()
            }
        }
        if (initialized && !encrypted) {
            SlideNotice("关闭后将使用明文备份，已有加密文件仍需要原恢复密钥。", true)
            SlideRow("确认改为明文备份", checked = allowPlain) {
                allowPlain = !allowPlain
                work.clearFeedback()
            }
        }
        if (hook) {
            SlideField(endpoint, if (hasHook) "已配置，留空保持不变" else "HTTPS Webhook 地址",
                keyboard = KeyboardType.Uri, obscure = true, description = "Webhook 地址") { endpoint = it; work.clearFeedback() }
            Hint("仅发送执行状态与文件数量，不包含文件名、路径、账号和照片。")
        }
        SlideLabel("结果通知")
        OptionWrap {
            RuleNotice.entries.forEach { notice ->
                OptionChip(notice.label, o.notify == notice) { form.options = o.copy(notify = notice) }
            }
        }
        FormFeedback(work)
    }
}
