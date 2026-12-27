package com.local.slidebox.ui.screen

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.local.slidebox.util.PermissionHelper
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.screenshots.ScreenshotStore
import com.local.slidebox.data.sync.SyncInterval
import com.local.slidebox.data.sync.SyncSafetySettings
import com.local.slidebox.data.sync.SyncTrashRetention
import com.local.slidebox.ui.component.*
import com.local.slidebox.ui.component.LinearColors as Ink
import com.local.slidebox.util.PhotoReadAccess
import com.local.slidebox.viewmodel.SyncSettingsUiState

@Composable
fun SettingsScreen(
    photoReadAccess: PhotoReadAccess,
    state: SyncSettingsUiState,
    trashCount: Int,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenScreenshots: () -> Unit,
    onOpenAi: () -> Unit,
    onGlobal: () -> Unit,
    onChange: (SyncSafetySettings) -> Unit,
    onTrash: () -> Unit
) {
    val context = LocalContext.current
    var permissionsOpen by rememberSaveable { mutableStateOf(false) }
    val mediaManagementAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val aiEnabled by remember(context) { ScreenshotStore(context).enabled }.collectAsState(false)
    val permission = when (photoReadAccess) {
        PhotoReadAccess.FULL -> "已授权" to "全部照片 ›"
        PhotoReadAccess.PARTIAL -> "部分授权" to "部分照片 ›"
        PhotoReadAccess.NONE -> "未授权" to "点击授权 ›"
    }
    val summary = if (state.backgroundTwoWaySyncEnabled)
        "默认每 ${state.syncScheduleSettings.interval.label}" else "后台已暂停"
    Column(Modifier.fillMaxSize()) {
        SlideHeader("偏好与保护", "设置")
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp, 6.dp, 18.dp, 8.dp),
            Arrangement.spacedBy(12.dp)) {
            val textSize = LocalTextSize.current
            SlideGroup {
                Column(Modifier.padding(12.dp)) {
                    SlideText("界面字号", 14, 600)
                    OptionWrap {
                        listOf("标准", "舒适", "大号", "特大").forEachIndexed { index, title ->
                            OptionChip(title, textSize.intValue == index) { textSize.intValue = index }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                StatusTile(SlideIcons.Gallery, permission.first, "照片权限",
                    if (mediaManagementAvailable && photoReadAccess == PhotoReadAccess.FULL) "访问与回收确认 ›" else permission.second,
                    warm = false, good = photoReadAccess == PhotoReadAccess.FULL,
                    onClick = when {
                        mediaManagementAvailable -> { { permissionsOpen = true } }
                        photoReadAccess == PhotoReadAccess.FULL -> onOpenSettings
                        else -> onRequestPermission
                    })
                StatusTile(SlideIcons.Ai, if (aiEnabled) "已开启" else "已关闭", "AI 截图归档",
                    if (aiEnabled) "自动识别归档 ›" else "分类规则与记录 ›", warm = true, onClick = onOpenScreenshots)
            }
            Row(Modifier.fillMaxWidth().slideSurface(18.dp).clickable(role = Role.Button, onClick = onOpenAi)
                .padding(17.dp, 15.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
                PreferenceTitle(SlideIcons.Ai, "AI 服务", "接口、模型与全局提示词")
                Icon(SlideIcons.Chevron, null, Modifier.size(14.dp), Ink.TextMuted)
            }
            Row(Modifier.fillMaxWidth().slideSurface(18.dp).clickable(role = Role.Button, onClick = onGlobal)
                .padding(17.dp, 15.dp), Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
                PreferenceTitle(SlideIcons.Sync, "同步默认与高级设置", "$summary · 自动化、备份与诊断")
                Icon(SlideIcons.Chevron, null, Modifier.size(14.dp), Color(0xFFB4B4BA))
            }
            SafetyCard(state.syncSafetySettings, trashCount, onChange, onTrash)
        }
    }
    if (permissionsOpen && mediaManagementAvailable) {
        PhotoAccessSheet(photoReadAccess, onRequestPermission, onOpenSettings) { permissionsOpen = false }
    }
}

@Composable
internal fun rememberMediaManagement(): Boolean {
    val context = LocalContext.current
    var managed by remember(context) { mutableStateOf(PermissionHelper.canManageMedia(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        managed = PermissionHelper.canManageMedia(context)
    }
    return managed
}

@Composable
private fun PhotoAccessSheet(access: PhotoReadAccess, request: () -> Unit, settings: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val managed = rememberMediaManagement()
    val full = access == PhotoReadAccess.FULL
    var unavailable by remember { mutableStateOf(false) }
    SlideSheet("照片权限", close) {
        SlideGroup {
            SlideRow("照片访问", when (access) {
                PhotoReadAccess.FULL -> "全部照片"
                PhotoReadAccess.PARTIAL -> "仅选中的照片"
                PhotoReadAccess.NONE -> "未授权"
            }, SlideIcons.Gallery, onClick = if (full) settings else request)
            SlideDivider()
            SlideRow("媒体管理", when {
                managed && !full -> "已开启 · 照片访问受限"
                !full -> "需先允许访问全部照片"
                managed -> "已开启 · 在应用内确认回收"
                else -> "未开启 · 由系统确认回收"
            }, SlideIcons.Bin) {
                if (!full && !managed) request() else unavailable = !PermissionHelper.openMediaManagement(context)
            }
        }
        Hint("开启后，删除单张照片只需在应用内确认，仍可从系统回收站恢复。")
        SlideNotice("此权限对整个应用生效。应用可以修改和删除可访问的媒体。相册上传备份保留手机原图。")
        if (unavailable) SlideNotice("无法直接打开。请在系统设置中搜索「媒体管理应用」。", true)
    }
}

internal val SyncInterval.label: String
    get() = when (this) {
        SyncInterval.EVERY_15_MINUTES -> "15 分钟"
        SyncInterval.EVERY_30_MINUTES -> "30 分钟"
        SyncInterval.EVERY_HOUR -> "1 小时"
        SyncInterval.EVERY_6_HOURS -> "6 小时"
    }

@Composable
private fun RowScope.StatusTile(
    icon: ImageVector, badge: String, title: String, detail: String, warm: Boolean, good: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    val surface = if (warm) Modifier.background(Brush.linearGradient(listOf(Color(0xF5FFFFFF), Color(0xEBFFF6EC))))
        .border(1.dp, Ink.Accent.copy(alpha = .22f), shape)
    else Modifier.slideSurface(18.dp)
    val tone = when { warm -> Ink.AccentText; good -> Ink.SuccessText; else -> Ink.TextMuted }
    Column(Modifier.weight(1f).fillMaxHeight().clip(shape).then(surface).clickable(role = Role.Button, onClick = onClick)
        .padding(15.dp, 15.dp, 15.dp, 14.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).background(if (warm) Ink.AccentLight else Color(0x0D171717), RoundedCornerShape(10.dp)),
                Alignment.Center) {
                Icon(icon, null, Modifier.size(18.dp), if (warm) Ink.AccentText else Color(0xFF27272A))
            }
            SlideText(badge, 10.5, 650, tone, Modifier.background(when {
                warm -> Ink.AccentLight; good -> Ink.SuccessBg; else -> Ink.BadgeBg
            }, CircleShape).padding(8.dp, 3.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SlideText(title, 14, 650, height = 17.5, lines = 2)
            SlideText(detail, 11.5, color = Ink.TextPlaceholder, lines = 2)
        }
    }
}

@Composable
private fun RowScope.PreferenceTitle(icon: ImageVector, label: String, detail: String) {
    Box(Modifier.size(34.dp).background(Ink.Accent.copy(alpha = .09f), RoundedCornerShape(10.dp)), Alignment.Center) {
        Icon(icon, null, Modifier.size(18.dp), Ink.AccentText)
    }
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        SlideText(label, 14, 600, lines = 2)
        SlideText(detail, 11.5, color = Ink.TextPlaceholder, lines = 2)
    }
}

@Composable
private fun SafetyCard(
    settings: SyncSafetySettings,
    count: Int,
    onChange: (SyncSafetySettings) -> Unit,
    onTrash: () -> Unit
) {
    val enabled = settings.deletionGuardEnabled
    Column(Modifier.fillMaxWidth().slideSurface(18.dp).padding(17.dp, 15.dp)) {
        Row(Modifier.fillMaxWidth().toggleable(enabled, role = Role.Switch) {
            onChange(settings.copy(deletionGuardEnabled = it))
        }, Arrangement.spacedBy(11.dp), Alignment.CenterVertically) {
            PreferenceTitle(SlideIcons.Protection, "删除保护与回收", "达到数量或比例上限时暂停并提醒")
            SlideSwitch(enabled)
        }
        if (enabled) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                Stepper("单次回收上限", settings.maxDeleteCount, SyncSafetySettings.MAX_DELETE_COUNT, " 个") {
                    onChange(settings.copy(maxDeleteCount = it))
                }
                Stepper("单相册比例上限", settings.maxDeletePercent, SyncSafetySettings.MAX_DELETE_PERCENT, "%") {
                    onChange(settings.copy(maxDeletePercent = it))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp), Arrangement.SpaceBetween) {
            SlideText("回收内容保留期", 11.5, color = Ink.TextPlaceholder)
            SlideText("NAS / 本地目录", 11.5, color = Ink.TextPlaceholder)
        }
        Row(Modifier.fillMaxWidth().background(Color(0x0C171717), RoundedCornerShape(11.dp)).padding(3.dp),
            Arrangement.spacedBy(3.dp)) {
            SyncTrashRetention.entries.forEach { retention ->
                val selected = settings.trashRetention == retention
                val shape = RoundedCornerShape(8.dp)
                SlideText(retention.displayLabel(), 12, if (selected) 650 else 500, if (selected) Ink.AccentText else Ink.TextMuted,
                    Modifier.weight(1f).shadow(if (selected) 1.dp else 0.dp, shape).clip(shape)
                        .background(if (selected) Color.White else Color.Transparent)
                        .clickable(role = Role.RadioButton) { if (!selected) onChange(settings.copy(trashRetention = retention)) }
                        .semantics { this.selected = selected }.padding(vertical = 6.dp), align = TextAlign.Center)
            }
        }
        SlideDivider(Modifier.padding(top = 12.dp))
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onTrash).padding(top = 11.dp),
            Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Icon(SlideIcons.Bin, null, Modifier.size(15.dp), Ink.TextMuted)
            SlideText("目录与远端回收站", 13, 500, Ink.SoftInk, Modifier.weight(1f))
            SlideText("$count 项", 12, 600, Ink.AccentText)
            Icon(SlideIcons.Chevron, null, Modifier.size(14.dp), Color(0xFFB4B4BA))
        }
    }
}

@Composable
private fun RowScope.Stepper(title: String, value: Int, max: Int, unit: String, change: (Int) -> Unit) {
    Column(Modifier.weight(1f).slideSurface(13.dp, Ink.Background, Ink.CardBorder).padding(11.dp, 11.dp, 11.dp, 10.dp)) {
        SlideText(title, 11, 500, Ink.TextMuted, lines = 2)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            StepButton("−", "减少$title", value > 0) { change((value - 5).coerceAtLeast(0)) }
            SlideText("$value$unit", 14, 650, modifier = Modifier.weight(1f), align = TextAlign.Center)
            StepButton("+", "增加$title", value < max) { change((value + 5).coerceAtMost(max)) }
        }
    }
}

@Composable
private fun StepButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(26.dp).slideSurface(8.dp, Color.White, Color(0x17171717))
        .semantics { contentDescription = description }.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        Alignment.Center) {
        SlideText(label, 15, color = if (enabled) Color(0xFF52525B) else Color.LightGray)
    }
}
