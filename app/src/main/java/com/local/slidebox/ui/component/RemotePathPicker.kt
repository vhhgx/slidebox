package com.local.slidebox.ui.component

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.sync.*
import com.local.slidebox.data.sync.remote.*
import com.local.slidebox.ui.component.LinearColors as Ink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun validNewFolder(name: String): Boolean =
    name.isNotBlank() && name == name.trim() && name !in listOf(".", "..", ".slidebox_trash") &&
        name.none { it in "/\\{}" || it.isISOControl() }

@Composable
fun RemotePathPickerBottomSheet(
    account: SyncAccount,
    initialPath: String,
    allowTemplates: Boolean = false,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    accounts: List<SyncAccount> = emptyList(),
    onAdd: (() -> Unit)? = null,
    onPickAccount: ((SyncAccount, String) -> Unit)? = null,
    onClose: () -> Unit = onDismiss
) {
    var selected by remember(account) { mutableStateOf(account) }
    val client = remember(selected) { RemoteClientFactory().create(selected) }
    val home = normalizeRemotePath(selected.defaultRemoteRoot.orEmpty()).ifBlank { "/" }
    val initial = initialPath.ifBlank { home }
    var input by remember { mutableStateOf(initial) }
    var manual by remember { mutableStateOf(SyncRemotePathTemplate.hasTemplate(initial)) }
    var folder by remember { mutableStateOf(if (manual) home else normalizeRemotePath(initial)) }
    var folders by remember { mutableStateOf(emptyList<RemoteFileEntry>()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var creating by remember { mutableStateOf(false) }
    var creationError by remember { mutableStateOf<String?>(null) }
    var newName by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val template = SyncRemotePathTemplate.hasTemplate(input)
    val validation = if (!allowTemplates && template) "请选择固定目录" else SyncRuleRemotePathValidator.validate(input)

    fun open(path: String) {
        folder = normalizeRemotePath(path).trimEnd('/').ifEmpty { "/" }
        input = folder
        manual = false
        newName = ""
        creationError = null
        folders = emptyList()
        reload++
    }

    LaunchedEffect(client, folder, reload) {
        loading = true
        error = SyncRuleRemotePathValidator.validate(folder)
        if (error == null) {
            val result = client.listFiles(folder)
            result.onSuccess { entries ->
                folders = entries.filter { it.isDirectory && !RemoteTrashPath.isTrashPath(it.path) }
                    .distinctBy { it.path }.sortedBy { it.name.lowercase() }
            }.onFailure {
                if (it is CancellationException) throw it
                error = it.message ?: "无法读取远端目录"
            }
        }
        loading = false
    }
    SlideSheet("选择远端目录", onClose, onDismiss, scrollable = false, dock = {
        SlideButton("取消", primary = false, onClick = onDismiss)
        SlideButton("选用 $input", Modifier.weight(1f), icon = SlideIcons.Check, enabled = !creating && validation == null) {
            if (onPickAccount != null) onPickAccount(selected, input.trim()) else onConfirm(input.trim())
        }
    }) {
        val focus = LocalFocusManager.current
        val list = rememberLazyListState()
        LaunchedEffect(selected.id, folder) { list.scrollToItem(0) }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = list) {
            if (accounts.isNotEmpty()) item {
                SlideLabel("远端账号")
                OptionWrap {
                    accounts.forEach { item ->
                        OptionChip(item.name, selected.id == item.id) {
                            if (!creating && selected.id != item.id) {
                                selected = item
                                open(item.defaultRemoteRoot.orEmpty().ifBlank { "/" })
                            }
                        }
                    }
                    if (onAdd != null) AddOption("新账号", onClick = onAdd)
                }
            }
            item {
                FolderCrumb("${selected.name} · $folder", remote = true, onParent = if (folder == "/" || creating) null else ({
                    open(folder.trimEnd('/').substringBeforeLast('/', "/").ifEmpty { "/" })
                })) { manual = !manual; input = folder }
                if (manual) {
                    SlideField(input, if (allowTemplates) "远端目录或路径模板" else "远端目录") { input = it }
                    if (validation != null) Hint(validation)
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.SpaceBetween) {
                        TextLink("主目录") { open(home) }
                        if (!template && validation == null) TextLink("打开此路径") { open(input) }
                    }
                    if (allowTemplates) OptionWrap {
                        listOf("{album}", "{account}/{album}", "{account}/{album}/{date}").forEach { pattern ->
                            OptionChip(pattern, false, compact = true) { input = childRemotePath(folder, pattern) }
                        }
                    }
                }
                when {
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = Ink.Accent)
                    error != null -> {
                        SlideNotice(error.orEmpty(), true)
                        TextLink("重新加载", SlideIcons.Refresh) { reload++ }
                    }
                    folders.isEmpty() -> Hint("当前目录下暂无子文件夹，可直接选用或新建子目录。")
                }
            }
            itemsIndexed(folders, key = { _, it -> it.path }) { i, child ->
                FolderEntry(child.name, "点击进入", i, folders.size) { if (!creating) open(child.path) }
            }
        }
        if (!manual) {
            FolderCreator(newName, { newName = it; creationError = null }, creating, !loading && error == null) {
                val candidate = childRemotePath(folder, newName)
                creating = true
                scope.launch {
                    try {
                        client.ensureDirectory(candidate).getOrThrow()
                        focus.clearFocus()
                        open(candidate)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        creationError = failure.message ?: "创建文件夹失败"
                    } finally {
                        creating = false
                    }
                }
            }
            creationError?.let { Hint(it) }
        }
    }
}

@Composable
internal fun FolderCrumb(label: String, remote: Boolean, onParent: (() -> Unit)?, onEdit: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp).slideSurface(11.dp, Ink.Background)
        .padding(12.dp, 9.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(if (remote) SlideIcons.Drive else SlideIcons.Phone, null, Modifier.size(14.dp), Ink.SoftInk)
        SlideText(label, 12, 600, modifier = Modifier.weight(1f).then(
            if (onEdit != null) Modifier.clickable(onClickLabel = "手动输入路径", onClick = onEdit) else Modifier
        ), lines = 3)
        if (onEdit != null) Icon(SlideIcons.Edit, "编辑路径", Modifier.size(14.dp).clickable(onClick = onEdit), Ink.AccentText)
        if (onParent != null) TextLink("上一级", SlideIcons.Back, onClick = onParent)
    }
}

@Composable
internal fun FolderEntry(name: String, subtitle: String, index: Int, count: Int, onClick: () -> Unit) {
    val start = if (index == 0) 16.dp else 0.dp
    val end = if (index == count - 1) 16.dp else 0.dp
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(start, start, end, end)
    Column(Modifier.fillMaxWidth().clip(shape).background(Ink.Background)) {
        if (index > 0) SlideDivider()
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(13.dp, 11.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(SlideIcons.Folder, null, Modifier.size(17.dp), Ink.SoftInk)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                SlideText(name, 13.5, 600, lines = 2)
                SlideText(subtitle, 11.5, color = Ink.TextMuted, lines = 2)
            }
            Icon(SlideIcons.Right, null, Modifier.size(14.dp), Ink.TextPlaceholder)
        }
    }
}

@Composable
internal fun FolderCreator(
    value: String,
    onChange: (String) -> Unit,
    busy: Boolean,
    enabled: Boolean,
    placeholder: String = "输入新文件夹名称，例如 2026-旅行",
    onCreate: () -> Unit
) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        SlideField(value, placeholder, modifier = Modifier.weight(1f), enabled = !busy, onChange = onChange)
        Row(Modifier.slideSurface(12.dp, MutedTile).clickable(enabled = enabled && !busy && validNewFolder(value),
            onClick = onCreate).padding(12.dp, 9.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(SlideIcons.FolderPlus, null, Modifier.size(14.dp), Ink.SoftInk)
            SlideText(if (busy) "创建中" else "新建", 12, 600, Ink.SoftInk)
        }
    }
    if (value.isNotEmpty() && !validNewFolder(value)) Hint("请输入合法的文件夹名称")
}
