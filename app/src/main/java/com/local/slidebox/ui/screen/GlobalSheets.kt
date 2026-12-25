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
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.ContextCompat
import com.local.slidebox.data.sync.security.EncryptedCopy
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun GlobalSheets(work: SyncWorkspace, state: SyncSettingsUiState, vm: SyncSettingsViewModel, access: SyncAccess) {
    val app = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val advanced by remember(app) { SyncPreferences.observe(app) }.collectAsState(SyncAdvanced())
    val schedule = state.syncScheduleSettings
    val enabled = state.backgroundTwoWaySyncEnabled
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) work.inlineError = "通知权限未开启，可在同步记录中查看执行情况"
    }
    fun askNotifications() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    fun change(transform: (SyncAdvanced) -> SyncAdvanced) {
        scope.launch {
            try {
                SyncPreferences.edit(app, transform)
            } catch (error: java.io.IOException) { work.inlineError = "设置写入失败，请重试" }
        }
    }
    suspend fun load() {
        try {
            work.backup = SyncConfigBackup.read(app)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { work.inlineError = "无法在此设备读取配置备份" }
    }
    LaunchedEffect(work.panel) {
        if (work.panel == Panel.GLOBAL || work.panel == Panel.BACKUP) load()
    }
    val backup = work.backup
    when (work.panel) {
        Panel.GLOBAL -> SlideSheet("同步默认与高级设置", work::close, work.backOrNull()) {
            Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).warmSurface(20.dp, elevation = 3.dp)
                .padding(14.dp, 13.dp, 14.dp, 1.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).clickable(role = Role.Switch) {
                    vm.setBackgroundTwoWaySyncEnabled(!enabled)
                    if (!enabled) askNotifications()
                }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SlideText("全局后台同步", 14, 650)
                        SlideText("影响选择「沿用全局」的规则", 11.5, color = Ink.TextMuted, lines = 2)
                    }
                    SlideSwitch(enabled)
                }
                OptionWrap {
                    SyncInterval.entries.forEach { interval ->
                        OptionChip(interval.label, interval == schedule.interval) {
                            vm.setSyncScheduleSettings(schedule.copy(interval = interval))
                        }
                    }
                }
            }
            // Older versions had global restrictions. Keep them visible until the user has
            // removed them, even though new constraints now belong to individual rules.
            var inherited by remember { mutableStateOf(schedule.wifiOnly || schedule.chargingOnly) }
            LaunchedEffect(schedule) {
                if (schedule.wifiOnly || schedule.chargingOnly) inherited = true
            }
            if (inherited) {
                SlideLabel("沿用的全局限制")
                OptionsGrid(2) { i ->
                    if (i == 0) ConditionTile("仅非计费 Wi-Fi", "沿用全局的规则", schedule.wifiOnly) {
                        vm.setSyncScheduleSettings(schedule.copy(wifiOnly = it))
                    } else ConditionTile("仅充电时", "后台同步", schedule.chargingOnly) {
                        vm.setSyncScheduleSettings(schedule.copy(chargingOnly = it))
                    }
                }
                Hint("旧版限制仍然生效。取消后可以在各条规则的计划与条件中单独设置。")
            }
            SyncNotificationSetting()
            SlideLabel("高级工具")
            OptionsGrid(4) { index ->
                when (index) {
                    0 -> ConfigTile("自动化事件", if (advanced.enabled) "已启用 1 条" else "未启用",
                        SlideIcons.Bolt, advanced.enabled) { work.push(Panel.AUTOMATION) }
                    1 -> ConfigTile("配置备份", if (backup == null) "导出或恢复" else "已有加密备份", SlideIcons.Archive) {
                        work.push(Panel.BACKUP)
                    }
                    2 -> ConfigTile("安全与诊断", "并发 · PIN · 日志", SlideIcons.Lock) { work.push(Panel.SECURITY) }
                    3 -> ConfigTile("已存档规则", "${state.rules.count { it.options.archived }} 条规则", SlideIcons.Folder) {
                        work.go(SyncPage.ARCHIVED)
                    }
                }
            }
            Hint("AI 截图归档与删除保护在主「设置」Tab 统一管理，所有改动即时生效。")
            FormFeedback(work)
        }
        Panel.AUTOMATION -> SlideSheet("自动化事件", work::close, work::pop) {
            OptionsGrid(1, columns = 1) {
                ConditionTile("启用自动化事件", "满足触发时机后自动执行", advanced.automation) { on ->
                    change { it.copy(automation = on) }
                    if (on) askNotifications()
                }
            }
            SlideLabel("触发时机")
            OptionWrap {
                EventTrigger.entries.forEach { trigger ->
                    OptionChip(trigger.label, advanced.trigger == trigger) { change { it.copy(trigger = trigger) } }
                }
            }
            if (advanced.trigger == EventTrigger.WIFI) {
                var name by remember { mutableStateOf(advanced.wifi) }
                WifiName(name) { text -> name = text; change { it.copy(wifi = text) } }
                if (advanced.automation && name.isBlank()) Hint("请填写要匹配的 Wi-Fi 名称，填写后自动化才会启用。")
            }
            SlideLabel("执行动作")
            OptionWrap {
                EventAction.entries.forEach { action ->
                    OptionChip(action.label, advanced.action == action) { change { it.copy(action = action) } }
                }
            }
            FormFeedback(work)
        }
        Panel.BACKUP -> SlideSheet("配置备份与恢复", work::close, work::pop) {
            SlideGroup {
                SlideRow("同步规则与全局偏好", "${state.rules.size} 条规则 · ${state.accounts.size} 个账号", SlideIcons.Archive)
                SlideDivider()
                SlideRow(if (work.busy) "正在备份…" else "创建加密备份", "仅保存配置，不含密钥和照片", SlideIcons.Lock,
                    enabled = !work.busy) {
                    work.busy = true
                    work.clearFeedback()
                    scope.launch {
                        try {
                            work.backup = SyncConfigBackup.create(app)
                            work.inlineSuccess = "已创建本机加密备份"
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { work.inlineError = e.message ?: "创建备份失败" }
                        finally { work.busy = false }
                    }
                }
            }
            if (backup != null) SlideGroup {
                SlideRow(syncDate(backup.created, "yyyy-MM-dd HH:mm") + " 的配置",
                    "${backup.rules.size} 条规则 · 点按恢复", SlideIcons.History) { work.push(Panel.RESTORE_CONFIG) }
            } else Hint("创建备份后可在此通过二次确认抽屉恢复。")
            Hint("仅此设备可解密。新备份将更新上一份配置，卸载应用会清除备份。")
            FormFeedback(work)
        }
        Panel.RESTORE_CONFIG -> if (backup != null) {
            SlideSheet("确认恢复配置", work::close, work::pop, dock = {
                SlideButton("取消", primary = false, onClick = work::pop)
                SlideButton(if (work.busy) "正在恢复…" else "确认恢复", Modifier.weight(1f), enabled = !work.busy) {
                    work.busy = true
                    scope.launch {
                        try {
                            SyncConfigBackup.restore(app, backup)
                            work.busy = false
                            work.close()
                            vm.notify("已恢复配置，请核对账号和密钥后重新启用规则")
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { work.inlineError = e.message ?: "无法恢复备份" }
                        finally { work.busy = false }
                    }
                }
            }) {
                SlideNotice("将恢复同步配置，并把备份之外的规则存档。所有规则和自动化先暂停。新账号需重新填写凭据。")
                SlideGroup {
                    backup.rules.forEachIndexed { i, rule ->
                        if (i > 0) SlideDivider()
                        SlideRow(rule.displayName, rule.remotePath)
                    }
                }
                FormFeedback(work)
            }
        }
        Panel.SECURITY -> SecuritySheet(work, access, advanced, ::change)
        Panel.RECOVERY -> RecoverySheet(work, access)
        else -> Unit
    }
}

@Composable
private fun SecuritySheet(work: SyncWorkspace, access: SyncAccess, value: SyncAdvanced,
                          change: ((SyncAdvanced) -> SyncAdvanced) -> Unit) {
    val app = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        access.pickingFile = false
        if (uri != null) scope.launch {
            work.busy = true
            work.clearFeedback()
            try {
                SyncDiagnostics.export(app, uri)
                work.inlineSuccess = "诊断包已导出"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { work.inlineError = "导出失败，请重新选择可写的位置" }
            finally { work.busy = false }
        }
    }
    SlideSheet("安全与诊断", work::close, work::pop) {
        OptionsGrid(2) { index ->
            if (index == 0) ConditionTile("访问 PIN 锁", "进入同步需验证", access.enabled == true) {
                access.intention = if (it) PinAction.CREATE else PinAction.DISABLE
            } else ConditionTile("调试日志", "排查连接问题", value.debug) { on ->
                change { it.copy(debug = on) }
                if (!on) scope.launch { SyncDiagnostics.clear(app) }
            }
        }
        SlideLabel("同时传输文件数")
        OptionWrap {
            transferCounts.forEach { n ->
                OptionChip("$n 个文件", n == value.workers) { change { it.copy(workers = n) } }
            }
        }
        Hint("相册移至远端及单向备份可同时传输多个文件。覆盖和有先后顺序的操作会逐项执行。下次同步生效。")
        SlideGroup {
            SlideRow("导出脱敏诊断包", "自动隐藏服务器地址、账号与密钥", SlideIcons.Archive, enabled = !work.busy) {
                access.pickingFile = true
                export.launch("Slidebox-diagnostics-${syncDate(System.currentTimeMillis(), "yyyyMMdd")}.zip")
            }
            SlideDivider()
            SlideRow("解密远端副本", "用恢复密钥打开已下载的 .sbx 文件", SlideIcons.Lock) { work.push(Panel.RECOVERY) }
        }
        FormFeedback(work)
    }
}

@Composable
private fun RecoverySheet(work: SyncWorkspace, access: SyncAccess) {
    val app = LocalAppContainer.current
    val resolver = app.contentResolver
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf<Uri?>(null) }
    var name by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf("") }
    var verified by remember { mutableStateOf<File?>(null) }
    DisposableEffect(Unit) { onDispose { verified?.delete() } }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        access.pickingFile = false
        if (uri != null) {
            work.clearFeedback()
            source = uri
            scope.launch {
                name = withContext(Dispatchers.IO) {
                    val column = android.provider.OpenableColumns.DISPLAY_NAME
                    runCatching {
                        resolver.query(uri, arrayOf(column), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        }
                    }.getOrNull() ?: "file.sbx"
                }
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        access.pickingFile = false
        val staging = verified
        if (uri == null || staging == null) {
            staging?.delete()
            verified = null
            work.busy = false
        } else scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    check(uri != source)
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { out -> staging.inputStream().use { it.copyTo(out) } }
                }
                recovery = ""
                work.inlineSuccess = "已解密并保存副本"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { work.inlineError = "无法写入副本，请检查存储空间" }
            finally {
                staging.delete()
                verified = null
                work.busy = false
            }
        }
    }
    SlideSheet("解密远端副本", work::close, work::pop, dock = {
        SlideButton(if (work.busy) "正在处理…" else "验证并另存", Modifier.weight(1f), icon = SlideIcons.Lock,
            enabled = !work.busy && source != null && recovery.isNotBlank()) {
            val from = source ?: return@SlideButton
            work.busy = true
            work.clearFeedback()
            scope.launch {
                val temp = File.createTempFile("sbx-verified-", ".tmp", app.cacheDir)
                try {
                    withContext(Dispatchers.IO) {
                        requireNotNull(resolver.openInputStream(from)).use { input ->
                            temp.outputStream().use { out -> EncryptedCopy.restore(input, out, recovery.trim()) }
                        }
                    }
                    verified = temp
                    access.pickingFile = true
                    save.launch(name.removeSuffix(".sbx").ifBlank { "Slidebox-file" })
                } catch (e: CancellationException) {
                    temp.delete()
                    throw e
                } catch (_: Exception) {
                    access.pickingFile = false
                    temp.delete()
                    work.inlineError = "无法解密，请检查文件、恢复密钥和可用空间"
                    work.busy = false
                }
            }
        }
    }) {
        SlideGroup {
            SlideRow("选择加密文件", name.ifBlank { "从系统目录打开 .sbx 副本" }, SlideIcons.Folder, enabled = !work.busy) {
                access.pickingFile = true
                open.launch(arrayOf("*/*"))
            }
        }
        SlideField(recovery, "粘贴恢复密钥", keyboard = KeyboardType.Password, obscure = true, enabled = !work.busy) {
            recovery = it
            work.clearFeedback()
        }
        Hint("校验文件完整性后再选择保存位置。原加密文件会保留。")
        FormFeedback(work)
    }
}

@Composable
internal fun SyncNotificationSetting(onlyIfOff: Boolean = false) {
    val context = LocalContext.current
    val manager = remember(context) { NotificationManagerCompat.from(context) }
    fun enabled() = manager.areNotificationsEnabled() &&
        listOf(SyncNotificationNotifier.CHANNEL_ID, SyncNotificationNotifier.SAFETY_CHANNEL_ID, ManualSyncService.CHANNEL)
            .none { manager.getNotificationChannel(it)?.importance == android.app.NotificationManager.IMPORTANCE_NONE }
    var available by remember { mutableStateOf(enabled()) }
    var declined by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        declined = !granted
        available = enabled()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { available = enabled() }
    if (available && onlyIfOff) return
    SlideGroup {
        SlideRow(when {
            available -> "同步通知"
            declined -> "前往系统设置开启通知"
            else -> "开启同步通知"
        }, if (available) "后台显示进度，按每条规则的设置通知结果" else "同步通知未完全开启，传输进度和失败原因可在应用内查看",
            SlideIcons.Clock) {
            if (!declined && Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                runCatching { context.startActivity(intent) }.onFailure {
                    context.startActivity(com.local.slidebox.util.PermissionHelper.appSettingsIntent(context))
                }
            }
        }
    }
}
