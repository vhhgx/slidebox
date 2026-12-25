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
import androidx.compose.ui.unit.Density
import com.local.slidebox.data.screenshots.ScreenshotStore

@Composable
internal fun SyncOverview(
    state: SyncSettingsUiState, vm: SyncSettingsViewModel, work: SyncWorkspace,
    live: LiveTransfer?, trashCount: Int, onBack: (() -> Unit)?
) {
    val accounts = work.page == SyncPage.ACCOUNTS
    val rules = remember(state.rules) { state.rules.filterNot { it.options.archived } }
    val empty = state.accounts.isEmpty()
    val more: @Composable RowScope.() -> Unit = {
        SlideAction(SlideIcons.Tune, "同步设置") { work.push(Panel.GLOBAL) }
        if (!empty && !accounts) SlideAction(SlideIcons.Plus, "新建规则", true) { work.create(state) }
    }
    Column(Modifier.fillMaxSize()) {
        if (onBack != null) SyncSubHeader("存储账号", onBack, more)
        else SlideHeader("多端文件同步", "同步", when {
            empty -> null
            accounts -> "${state.accounts.size} 账号"
            else -> "${rules.size} 规则"
        }, actions = more)
        val context = LocalContext.current
        val aiEnabled by remember(context) { ScreenshotStore(context).enabled }.collectAsState(false)
        val stats = remember(state.rules, state.recentLogs, state.failureCounts, state.backgroundTwoWaySyncEnabled, aiEnabled, live?.current?.ruleId, live?.paused) {
            rules.associate { it.id to it.badge(state, aiEnabled, live) }
        }
        val attention = stats.values.count { it.color == Warning }
        val showEmpty = empty || (!accounts && rules.isEmpty())
        val rulesList = androidx.compose.foundation.lazy.rememberLazyListState()
        val accountsList = androidx.compose.foundation.lazy.rememberLazyListState()
        val tabs: @Composable () -> Unit = {
            if (onBack == null) Row(Modifier.padding(bottom = 12.dp).background(Color(0x0E171717), CircleShape)
                .padding(3.dp), Arrangement.spacedBy(4.dp)) {
                listOf("同步规则", "存储账号").forEachIndexed { index, title ->
                    val on = (index == 1) == accounts
                    val bg = if (on) Modifier.slideSurface(99.dp, Color.White, Color.Transparent, 1.dp) else Modifier
                    SlideText(title, 12, if (on) 650 else 500, if (on) Ink.TextMain else Color(0xFF6E6E73),
                        Modifier.then(bg).semantics { selected = on }.clickable(role = Role.Button) {
                            work.go(if (index == 0) SyncPage.RULES else SyncPage.ACCOUNTS)
                        }.padding(14.dp, 5.dp))
                }
            }
        }
        if (showEmpty) {
            Column(Modifier.fillMaxSize().padding(18.dp, 6.dp, 18.dp, 12.dp)) {
                tabs()
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp,24.dp,16.dp,32.dp),
                    Arrangement.Center, Alignment.CenterHorizontally) {
                    if (!state.isLoading) {
                        Box(Modifier.padding(bottom = 14.dp).size(52.dp).background(Ink.AccentLight, RoundedCornerShape(16.dp)),
                            Alignment.Center) { Icon(SlideIcons.Folder, null, Modifier.size(24.dp), Ink.Accent) }
                        SlideText(when { !empty -> "建立第一条规则"; accounts -> "添加第一个存储账号"; else -> "连接你的存储空间" },
                            16.5, 650, lines = 2, align = TextAlign.Center)
                        SlideText(when {
                            !empty -> "选择相册与目标目录，随时一键立刻同步或定时运行。"
                            accounts -> "连接 NAS 或云盘后，即可可视化选择远端目录。"
                            else -> "添加 SMB、WebDAV 或 FTP 账号，再选择要同步的本地相册。"
                        }, 12.5, color = Ink.TextMuted, modifier = Modifier.widthIn(max = 240.dp).padding(top = 8.dp, bottom = 20.dp),
                            lines = 5, height = 20, align = TextAlign.Center)
                        SlideButton(if (empty) "添加账号" else "新建规则", Modifier.widthIn(min = 120.dp), icon = SlideIcons.Plus) {
                            if (empty) work.newAccount() else work.create(state)
                        }
                    }
                }
                if (!accounts) Utilities(work, trashCount.takeUnless { empty })
            }
        } else LazyColumn(
            Modifier.fillMaxSize(), state = if (accounts) accountsList else rulesList,
            contentPadding = PaddingValues(18.dp, 6.dp, 18.dp, 12.dp),
            verticalArrangement = if (accounts) Arrangement.Top else UtilitiesAtBottom
        ) {
            item(key = "tabs") { tabs() }
            if (accounts) {
                item {
                    Row(Modifier.fillMaxWidth().padding(2.dp, 2.dp, 2.dp, 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        SlideText("${state.accounts.size} 个存储账号", 12, color = Ink.TextMuted)
                        TextLink("添加账号", SlideIcons.Plus) { work.newAccount() }
                    }
                    SlideGroup {
                        state.accounts.forEachIndexed { index, account ->
                            if (index > 0) SlideDivider()
                            val detail = "${account.protocol.label} · 默认 ${account.defaultRemoteRoot ?: "/"} · ${rules.count { it.accountId == account.id }} 条规则"
                            SlideRow(account.name, detail, SlideIcons.Drive) { work.accountInfo(account) }
                        }
                    }
                    Hint("点击「添加账号」或账号详情均通过底部抽屉完成配置与目录选择。")
                }
            } else {
                item {
                    if (live != null) LiveCard(live, rules, work, vm)
                    else {
                        val last = state.recentLogs.firstOrNull()
                        val problem = last?.let { state.failureCounts[it.id] }
                        if (!state.isSyncing && last != null && last.failedRun) {
                            Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).warmSurface(16.dp, true).padding(13.dp, 10.dp),
                                Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                                    SlideText("上次同步 · " + last.failureTitle(), 13, 650, Warning,
                                        modifier = Modifier.weight(1f), lines = 2)
                                    if (rules.batchRules().isNotEmpty()) {
                                        SlideText("同步全部", 11.5, 550, Ink.AccentText,
                                            Modifier.clickable(role = Role.Button, onClick = vm::syncAll).padding(vertical = 4.dp))
                                    } else SlideText(syncDate(last.createdAt), 11, color = Ink.TextMuted)
                                }
                                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                                        if (problem != null) {
                                            SlideText(problem.summary(last.uploads, last.downloads, last.localTrash + last.remoteTrash),
                                                11.5, color = Ink.SoftInk, lines = 3)
                                            SlideText(problem.hint.substringBefore("，"), 11, color = Ink.TextMuted, lines = 2)
                                        } else SlideText(syncFailureHint(last.message), 11.5, color = Ink.SoftInk, lines = 3)
                                    }
                                    SyncPill("失败详情", SlideIcons.Alert, danger = true) {
                                        work.go(SyncPage.LOGS)
                                        vm.openSyncLogDetails(last)
                                    }
                                }
                            }
                        } else PulseBanner(state, vm, rules, attention)
                    }
                }
                items(rules, key = { it.id }, contentType = { "rule" }) { rule ->
                    RuleCard(rule, stats.getValue(rule.id), state, work, live, vm)
                }
                item(key = "tools") { Utilities(work, trashCount) }
            }
        }
    }
}

private object UtilitiesAtBottom : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        var y = 0
        sizes.forEachIndexed { i, height ->
            outPositions[i] = if (i == sizes.lastIndex) maxOf(y, totalSize - height) else y
            y += height
        }
    }
}

@Composable
private fun Utilities(work: SyncWorkspace, count: Int?) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(8.dp)) {
        listOf("同步记录", "回收站" + (count?.let { " · $it" } ?: "")).forEachIndexed { i, title ->
            Row(Modifier.weight(1f).heightIn(min = 38.dp).slideSurface(13.dp)
                .clickable(role = Role.Button) { work.go(if (i == 0) SyncPage.LOGS else SyncPage.TRASH) },
                Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Icon(if (i == 0) SlideIcons.History else SlideIcons.Trash, null, Modifier.size(14.dp), Ink.SoftInk)
                SlideText(title, 12, 550, Ink.SoftInk)
            }
        }
    }
}

@Composable
internal fun PulseBanner(state: SyncSettingsUiState, vm: SyncSettingsViewModel, rules: List<SyncRule>, attention: Int) {
    val active = rules.count { it.active }
    val enabled = state.backgroundTwoWaySyncEnabled
    val manualOnly = rules.all { it.mode.moving || it.options.frequency == RuleFrequency.MANUAL }
    val busy = state.isSyncing
    val progress = state.syncProgress
    val scan = progress?.currentFileName?.takeIf { progress.phase == SyncProgressPhase.PLANNING &&
        it.startsWith("扫描远程目录") }?.substringBefore(" · ")
    val targets = progress?.currentFileName?.takeIf {
        progress.phase == SyncProgressPhase.PLANNING && it.startsWith("检查上传目标")
    }
    val checking = busy && state.reviewingConfirmedFiles &&
        (progress == null || progress.phase == SyncProgressPhase.PLANNING)
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp).warmSurface(16.dp, attention > 0).padding(13.dp,11.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
            SlideText(when {
                state.verifyingTrash -> "正在核验原图回收状态"
                checking -> "正在复核已确认的文件"
                busy -> when (progress?.phase) {
                    SyncProgressPhase.UPLOADING -> "正在上传"
                    SyncProgressPhase.DOWNLOADING -> "正在下载"
                    SyncProgressPhase.PLANNING -> if (state.previewOnly) "正在检查规则" else "正在准备同步"
                    else -> "正在同步"
                }
                attention > 0 -> "$attention 条规则需要处理"
                active < rules.size -> "$active 条已启用 · ${rules.size - active} 条已暂停"
                else -> "${rules.size} 条规则运行正常"
            }, 12.5, 600, lines = 2)
            SlideText(when {
                state.verifyingTrash -> "正在检查哪些原图已进入系统回收站"
                checking -> scan?.let { "$it · 复核通过后开始传输" } ?: "正在核对两端文件，复核通过后开始传输"
                busy && targets != null -> targets
                busy && scan != null -> "$scan · 尚未传输"
                busy -> progress?.toDisplayText() ?: state.syncStatusText ?: "正在检查文件"
                manualOnly -> "手动开始同步后，可切到后台继续传输"
                enabled -> "每 ${state.syncScheduleSettings.interval.label}自动检查 · 也可随时立刻同步"
                rules.any { it.active && it.options.frequency !in setOf(RuleFrequency.MANUAL, RuleFrequency.GLOBAL) } -> "按规则计划检查 · 可随时点立刻同步"
                else -> "后台已暂停 · 可随时点立刻同步"
            }, 11, color = Ink.TextMuted, lines = 2)
        }
        if (!state.verifyingTrash && (busy || rules.batchRules().isNotEmpty())) SyncPill(if (busy) "取消" else "同步全部", if (busy) SlideIcons.X else SlideIcons.Play,
            outlined = false) { if (busy) vm.cancelSync() else vm.syncAll() }
    }
}

internal val Warning = Color(0xFFB8322C)
internal val Success = Color(0xFF047857)
private data class RuleBadge(val title: String, val detail: String, val icon: ImageVector = SlideIcons.Clock, val color: Color = Ink.TextMuted)
private fun SyncRule.badge(state: SyncSettingsUiState, ai: Boolean, live: LiveTransfer?): RuleBadge {
    val log = state.recentLogs.firstOrNull { it.accountId == accountId && it.targetId == targetId }
    return when {
        live?.current?.ruleId == id -> RuleBadge(if (live.paused) "已暂停" else "同步中", "", SlideIcons.Sync, Ink.AccentText)
        options.invalid -> RuleBadge("配置异常", "请重新配置", SlideIcons.Alert, Warning)
        options.aiOnly && !ai -> RuleBadge("待启用", "AI 截图分析已关闭")
        !active -> RuleBadge("已暂停", "已暂停自动同步")
        log != null && log.pendingAuthorization > 0 && !log.pendingAuthorizationResolved ->
            RuleBadge("待核验", "在同步记录中检查原图回收情况", SlideIcons.Clock, Warning)
        log?.status == SyncRunStatus.ORIGINALS_KEPT.name ->
            RuleBadge("已保留原图", "上次已取消回收", SlideIcons.Ok, Success)
        log?.message?.startsWith("同步已取消") == true -> RuleBadge("已取消", "可以继续同步")
        log != null && log.conflicts > 0 && log.status != SyncRunStatus.COMPLETED.name ->
            RuleBadge("${log.conflicts} 项冲突", "两端均已修改", SlideIcons.Alert, Warning)
        log?.message?.startsWith("同步未开始 · ") == true -> RuleBadge("未开始", "请检查规则后重试", SlideIcons.Alert, Warning)
        log?.failedRun == true -> RuleBadge(log.failureTitle(), state.failureCounts[log.id]?.label ?: "检查同步记录",
            SlideIcons.Alert, Warning)
        mode == SyncMode.PHONE_TO_REMOTE_MOVE -> RuleBadge("仅手动", if (targetType == SyncTargetType.ALBUM)
            "上传并校验后回收原图" else "上传后回收手机文件")
        mode == SyncMode.REMOTE_TO_PHONE_MOVE -> RuleBadge("仅手动", "下载后回收远端文件")
        options.frequency == RuleFrequency.MANUAL -> RuleBadge("仅手动", "随时点击立刻同步")
        options.frequency == RuleFrequency.GLOBAL && !state.backgroundTwoWaySyncEnabled -> RuleBadge("后台暂停", "可点立刻同步")
        lastSyncAt != null -> RuleBadge("已同步", syncDate(lastSyncAt), SlideIcons.Ok, Success)
        options.network == RuleNetwork.SSID -> RuleBadge("待执行", "限 ${options.ssid}", SlideIcons.Wifi, Ink.AccentText)
        else -> RuleBadge("待执行", if (options.charging) "仅充电时" else options.network.label, color = Ink.AccentText)
    }
}

internal fun SyncRule.kindIcon() = when {
    options.aiOnly -> SlideIcons.Spark
    targetType == SyncTargetType.LOCAL_DIRECTORY -> SlideIcons.Folder
    localRelativePath.equals("DCIM/Camera/", true) -> SlideIcons.Camera
    else -> SlideIcons.Gallery
}

@Composable
private fun RuleCard(rule: SyncRule, badge: RuleBadge, state: SyncSettingsUiState, work: SyncWorkspace,
                     live: LiveTransfer?, vm: SyncSettingsViewModel) {
    val warning = badge.color == Warning
    val active = rule.id == live?.current?.ruleId
    val account = state.accounts.find { it.id == rule.accountId }
    val layer = if (warning) Modifier.warmSurface(error = true) else Modifier.slideSurface(18.dp, elevation = 1.dp)
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).then(layer).padding(14.dp,13.dp,14.dp,12.dp)) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { work.open(rule) },
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            IconTile(rule.kindIcon(), rule.options.aiOnly)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    SlideText(rule.displayName, 13.5, 600, modifier = Modifier.weight(1f))
                    StatusPill(badge.title, badge.icon, badge.color)
                }
                SlideText("${rule.toDraft().target.shortPath} ${rule.mode.symbol} ${account?.name ?: "账号不可用"} · ${rule.remotePath}",
                    11.5, color = Ink.TextMuted)
            }
        }
        SlideDivider(Modifier.padding(top = 10.dp, bottom = 9.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Icon(SlideIcons.Clock, null, Modifier.size(14.dp), Ink.TextPlaceholder)
            val status = when {
                active -> if (live?.paused == true) "已暂停传输" else "传输中 · ${live?.percent}%"
                rule.movesPhotos && warning -> "校验成功后回收原图"
                else -> badge.detail
            }
            val schedule = if (rule.mode.moving) rule.mode.direction
                else rule.options.schedule(rule.mode, state.syncScheduleSettings.interval)
            SlideText("$schedule · $status", 11.5,
                color = Ink.TextPlaceholder, modifier = Modifier.weight(1f), lines = 2)
            val last = state.recentLogs.firstOrNull { it.accountId == rule.accountId && it.targetId == rule.targetId }
            val retry = last?.takeIf { rule.movesPhotos && it.failedRun }?.let { state.failureCounts[it.id] }
                ?.takeIf { it.ruleId == rule.id && it.uploads > 0 && it.uploads == it.failed }
            SyncPill(when {
                active -> "查看进度"
                rule.options.invalid -> "调整规则"
                retry != null -> "重试 ${retry.uploads} 张"
                rule.movesPhotos -> "上传并回收"
                warning -> "重新同步"
                else -> "立刻同步"
            }, when { active -> SlideIcons.Eye; retry != null -> SlideIcons.Refresh; else -> SlideIcons.Play },
                warning, enabled = active || (!state.isSyncing && live == null)) {
                when {
                    active -> work.push(Panel.LIVE)
                    rule.options.invalid -> work.open(rule)
                    else -> vm.startSync(listOf(rule), retry?.logId)
                }
            }
        }
    }
}

@Composable
internal fun StatusPill(title: String, icon: ImageVector, color: Color = Ink.TextMuted) {
    val bg = when (color) { Success -> Color(0x1A10B981); Ink.AccentText -> Ink.AccentLight; Warning -> Color(0x1ADC2626); else -> Color(0x0D171717) }
    Row(Modifier.background(bg, CircleShape).padding(8.dp, 3.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(13.dp), color)
        SlideText(title, 11, 600, color)
    }
}

@Composable
internal fun SyncPill(title: String, icon: ImageVector, danger: Boolean = false, outlined: Boolean = true,
                      enabled: Boolean = true, onClick: () -> Unit) {
    val fg = if (!enabled) Ink.TextPlaceholder else if (danger) Warning else Ink.AccentText
    val base = if (!enabled) Ink.TextMuted else if (danger) ErrorInk else Ink.Accent
    Row(Modifier.slideSurface(99.dp, base.copy(.10f), if (outlined) base.copy(.22f) else Color.Transparent)
        .clickable(enabled, role = Role.Button, onClick = onClick).padding(11.dp, 6.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), fg)
        SlideText(title, 11.5, 600, fg)
    }
}

