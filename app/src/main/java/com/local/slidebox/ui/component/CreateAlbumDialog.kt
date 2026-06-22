package com.local.slidebox.ui.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.local.slidebox.data.model.AlbumItem

@Composable
fun CreateAlbumDialog(
    existingAlbums: List<AlbumItem>,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    val trimmed = name.trim()
    val error = when {
        trimmed.isEmpty() -> null
        trimmed.any { it in setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|') } -> "不能包含路径特殊字符"
        existingAlbums.any { it.name.equals(trimmed, ignoreCase = true) } -> "相册已存在"
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建相册") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("相册名称") },
                isError = error != null,
                supportingText = { if (error != null) Text(error) }
            )
        },
        confirmButton = {
            Button(
                enabled = trimmed.isNotEmpty() && error == null,
                onClick = {
                    onCreate(trimmed)
                    onDismiss()
                }
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
