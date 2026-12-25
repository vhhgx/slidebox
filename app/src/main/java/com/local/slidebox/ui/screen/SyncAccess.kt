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
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class PinAction { UNLOCK, CREATE, DISABLE }

internal class SyncAccess {
    var enabled by mutableStateOf<Boolean?>(null)
    private var authenticated by mutableStateOf(false)
    val open: Boolean get() = enabled == false || (enabled == true && authenticated)
    var intention by mutableStateOf<PinAction?>(null)
    val prompt get() = intention != null
    var pickingFile = false
    private var pending: (() -> Unit)? = null

    fun run(action: () -> Unit) {
        if (open) action()
        else {
            pending = action
            if (enabled == true) intention = PinAction.UNLOCK
        }
    }

    fun change(pin: Boolean, show: Boolean) {
        enabled = pin
        if (!pin) {
            authenticated = false
            if (intention == PinAction.UNLOCK) intention = null
            complete()
        } else if (!open && (pending != null || show)) intention = PinAction.UNLOCK
    }

    fun cancel() {
        pending = null
        intention = null
    }

    fun authenticate(action: PinAction) {
        enabled = action != PinAction.DISABLE
        authenticated = enabled == true
        intention = null
        complete()
    }

    private fun complete() {
        val continueWith = pending
        pending = null
        continueWith?.invoke()
    }

    fun lock() {
        authenticated = false
        cancel()
    }
}

@Composable
internal fun rememberSyncAccess(active: Boolean, settings: Boolean): SyncAccess {
    val access = remember { SyncAccess() }
    val context = LocalContext.current.applicationContext
    val pin by remember(context) { SyncPreferences.pinEnabled(context) }.collectAsState(initial = null)
    LaunchedEffect(pin, active, settings) {
        if (!active) access.lock()
        if (pin != null) access.change(pin!!, active && !settings)
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, active) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && active && access.enabled == true && !access.pickingFile) access.lock()
            if (event == Lifecycle.Event.ON_START && active && !settings && access.enabled == true && !access.open) {
                access.intention = PinAction.UNLOCK
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return access
}

@Composable
internal fun LockedSyncScreen(access: SyncAccess, back: (() -> Unit)?) {
    Column(Modifier.fillMaxSize()) {
        if (back != null) SyncSubHeader("存储账号", back) else SlideHeader("多端文件同步", "同步")
        if (access.enabled != null) Column(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally) {
            IconTile(SlideIcons.Lock, true, 52.dp, 24.dp, 16.dp)
            SlideText("同步已锁定", 16.5, 650)
            SlideButton("验证 PIN") { access.intention = PinAction.UNLOCK }
        }
    }
}

@Composable
internal fun SyncPinSheet(access: SyncAccess) {
    val action = access.intention ?: return
    val context = LocalContext.current.applicationContext
    val create = action == PinAction.CREATE
    var first by remember(action) { mutableStateOf("") }
    var repeat by remember(action) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val label = when (action) {
        PinAction.UNLOCK -> "验证 PIN"
        PinAction.CREATE -> "设置访问 PIN"
        PinAction.DISABLE -> "关闭 PIN 锁"
    }
    SlideSheet(label, { if (!busy) access.cancel() }, dock = {
        SlideButton("取消", primary = false, enabled = !busy, onClick = access::cancel)
        SlideButton(if (busy) "请稍候…" else label, Modifier.weight(1f), enabled = !busy && first.length >= 4) {
            if (create && first != repeat) error = "两次输入不一致"
            else {
                busy = true
                scope.launch {
                    try {
                        error = if (create) {
                            SyncPreferences.enablePin(context, first)
                            null
                        } else SyncPreferences.checkPin(context, first, action == PinAction.DISABLE)
                        first = ""
                        repeat = ""
                        if (error == null) access.authenticate(action)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = "验证失败，请重试" }
                    finally { busy = false }
                }
            }
        }
    }) {
        SlideField(first, "输入 4 至 12 位数字 PIN", Modifier.padding(bottom = 10.dp),
            KeyboardType.NumberPassword, obscure = true, enabled = !busy) {
            if (it.length <= 12 && it.all { c -> c in '0'..'9' }) { first = it; error = null }
        }
        if (create) {
            SlideField(repeat, "再次输入 PIN", keyboard = KeyboardType.NumberPassword, obscure = true, enabled = !busy) {
                if (it.length <= 12 && it.all { c -> c in '0'..'9' }) { repeat = it; error = null }
            }
            Hint("再次进入同步时需验证。请妥善保管 PIN，配置备份无法恢复 PIN。")
        }
        error?.let { SlideNotice(it, true) }
    }
}
