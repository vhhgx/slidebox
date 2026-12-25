package com.local.slidebox.ui.component

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.albumNameError
import com.local.slidebox.data.model.AlbumItem

@Composable
fun CreateAlbumDialog(
    existingAlbums: List<AlbumItem>,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    val trimmed = name.trim()
    val error = remember(trimmed, existingAlbums) { albumNameError(trimmed, existingAlbums) }
    SlideSheet("新建相册", onDismiss, dock = {
        SlideButton("取消", primary = false, onClick = onDismiss)
        SlideButton("创建", Modifier.weight(1f), enabled = error == null, icon = SlideIcons.FolderPlus) {
            onCreate(trimmed)
            onDismiss()
        }
    }) {
        SlideLabel("相册名称")
        SlideField(name, "输入相册名称", description = "相册名称") { name = it }
        Spacer(Modifier.height(12.dp))
        if (trimmed.isNotBlank() && error != null) SlideNotice(error, true)
        else SlideNotice("新相册默认常驻。第一次移入照片时，会在 Pictures 目录下创建文件夹。")
    }
}
