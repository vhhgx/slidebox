package com.local.slidebox.ui.component

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.slidebox.LocalAppContainer
import com.local.slidebox.data.mediaDestinationPath
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.sync.SyncTarget
import com.local.slidebox.data.sync.SyncTargetType
import com.local.slidebox.util.PhotoReadAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LocalDirectoryPicker(
    targets: List<SyncTarget>,
    initial: SyncTarget?,
    access: PhotoReadAccess,
    onRequest: () -> Unit,
    onPick: (SyncTarget) -> Unit,
    back: () -> Unit,
    close: () -> Unit
) {
    val app = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    var folder by remember { mutableStateOf(initial?.relativePath?.trim('/') ?: "Pictures") }
    var newName by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var creationError by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    val albums = remember(targets) {
        targets.filter { it.type == SyncTargetType.ALBUM && !it.relativePath.isNullOrBlank() }
            .associateBy { it.relativePath!!.trim('/') }
    }
    val trees = remember(targets) { targets.filter { it.type == SyncTargetType.LOCAL_DIRECTORY } }
    val shortcuts = remember(albums) {
        albums.values.sortedBy { a ->
            val path = a.relativePath.orEmpty()
            when {
                path.equals("DCIM/Camera/", true) -> 0
                "screenshot" in path.lowercase() || "截图" in path -> 1
                else -> 2
            }
        }.take(5)
    }
    val prefix = if (folder.isBlank()) "" else "$folder/"
    val nested = remember(prefix, albums) {
        val map = mutableMapOf<String, MutableSet<String>>()
        if (prefix.isEmpty()) {
            listOf("DCIM", "Pictures", "Download", "Documents").forEach { map[it] = mutableSetOf() }
        }
        for (key in albums.keys) {
            if (!key.startsWith(prefix)) continue
            val relative = key.removePrefix(prefix)
            val name = relative.substringBefore('/')
            if (name.isBlank() || name.startsWith('.')) continue
            val folders = map.getOrPut(name) { mutableSetOf() }
            val next = relative.substringAfter('/', "").substringBefore('/')
            if (next.isNotBlank() && !next.startsWith('.')) folders.add(next)
        }
        map.mapValues { it.value.size }
    }
    val children = remember(nested) { nested.keys.sortedWith(String.CASE_INSENSITIVE_ORDER) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            try {
                val target = withContext(Dispatchers.IO) {
                    app.contentResolver.takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    app.syncRepository.directoryTarget("", uri).also { app.syncRepository.saveTarget(it) }
                }
                onPick(target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "无法保存目录访问权限，请重新选择"
            }
        }
    }
    fun authorize() {
        val uri = if (folder.isBlank()) null else DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", "primary:$folder"
        )
        launcher.launch(uri)
    }
    val existing = albums[folder]
    val mediaPath = mediaDestinationPath(folder)
    val album = existing ?: mediaPath?.takeIf { '/' in folder }?.let {
        app.syncRepository.albumTarget(AlbumItem(it, folder.substringAfterLast('/'), it, 0, null))
    }
    fun enter(path: String) {
        folder = path
        error = null
        creationError = null
        newName = ""
    }
    SlideSheet("选择手机目录", close, back, scrollable = false, dock = {
        SlideButton("取消", primary = false, onClick = back)
        val label = if (album != null) "选用 /$folder" else "授权选择目录"
        SlideButton(label, Modifier.weight(1f), icon = SlideIcons.Check, enabled = !creating) {
            when {
                album == null -> authorize()
                access != PhotoReadAccess.FULL -> onRequest()
                else -> onPick(album)
            }
        }
    }) {
        val focus = LocalFocusManager.current
        val list = rememberLazyListState()
        LaunchedEffect(folder) { list.scrollToItem(0) }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = list) {
            item {
                SlideLabel("常用相册与目录")
                OptionWrap {
                    shortcuts.forEach { target ->
                        val path = target.relativePath!!.trim('/')
                        val label = if (shortcuts.count { it.name == target.name } > 1) {
                            path.split('/').takeLast(2).joinToString("/")
                        } else target.name
                        OptionChip(label, path == folder) { enter(path) }
                    }
                    OptionChip("系统目录", false) { authorize() }
                }
                error?.let { SlideNotice(it, true) }
                if (access != PhotoReadAccess.FULL) {
                    SlideRow("照片权限", "浏览本地相册需访问全部照片", onClick = onRequest)
                }
                FolderCrumb(("/内部存储/$folder").trimEnd('/'), remote = false,
                    onParent = if (folder.isBlank()) null else ({ enter(folder.substringBeforeLast('/', "")) }))
                if (children.isEmpty()) Hint("当前目录下暂无子文件夹，可直接选用此目录或新建子目录。")
            }
            itemsIndexed(children, key = { _, name -> "folder:$name" }) { i, name ->
                val path = prefix + name
                val count = nested.getValue(name)
                val detail = when {
                    count > 0 -> "$count 个子目录"
                    path in albums -> "本地相册"
                    else -> "点击进入"
                }
                FolderEntry(name, detail, i, children.size) { if (!creating) enter(path) }
            }
            item {
                if (mediaPath == null) TextLink("通过系统选择或新建目录", SlideIcons.FolderPlus) { authorize() }
                if (trees.isNotEmpty()) SlideLabel("已授权目录")
            }
            itemsIndexed(trees, key = { _, target -> target.id }) { _, target ->
                SlideRow(target.name, target.treeUri?.let { Uri.decode(it.substringAfterLast('/')) },
                    icon = SlideIcons.Folder) { onPick(target) }
            }
        }
        if (mediaPath != null) {
            FolderCreator(newName, { newName = it; creationError = null }, creating, enabled = true,
                placeholder = "新建本地文件夹名称") {
                val path = mediaDestinationPath(prefix + newName)
                if (path == null) creationError = "请输入有效的相册名"
                else if (children.any { it.equals(newName, true) }) creationError = "该目录已存在"
                else scope.launch {
                    creating = true
                    try {
                        app.albumRepository.setResident(path, true)
                        focus.clearFocus()
                        enter(path.trimEnd('/'))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        creationError = failure.message ?: "相册创建失败"
                    } finally {
                        creating = false
                    }
                }
            }
            if (creationError != null) Hint(creationError.orEmpty())
            else if (newName.isNotEmpty() && validNewFolder(newName)) {
                Hint("新相册会常驻，移入首张照片时创建目录。包含子目录或其他文件时，请用系统目录。")
            }
        }
    }
}
