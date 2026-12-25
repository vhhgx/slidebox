package com.local.slidebox.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.model.AlbumItem

@Composable
fun AlbumDestinationSheet(
    albums: List<AlbumItem>,
    onDismiss: () -> Unit,
    onNew: (() -> Unit)? = null,
    onChoose: (AlbumItem) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var resident by rememberSaveable { mutableStateOf(false) }
    val filtered = remember(query, resident, albums) {
        albums.filter { (!resident || it.resident) && it.relativePath.contains(query.trim(), ignoreCase = true) }
    }
    SlideSheet("移到其他相册", onDismiss, scrollable = false) {
        SlideField(query, "搜索相册名称或目录") { query = it }
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            SlidePill("全部", !resident) { resident = false }
            SlidePill("常驻", resident) { resident = true }
            Spacer(Modifier.weight(1f))
            if (onNew != null) SlideText("＋ 新相册", 12, 600, LinearColors.AccentText,
                Modifier.clickable(role = Role.Button, onClick = onNew).padding(6.dp))
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            if (filtered.isEmpty()) item { SlideNotice("没有匹配的目标相册") }
            items(filtered, key = { it.id }) { album ->
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { onChoose(album) }.padding(vertical = 8.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    AlbumThumbnail(album, Modifier.size(38.dp))
                    Column(Modifier.weight(1f)) {
                        SlideText(album.name, 13.5, 600)
                        SlideText(album.relativePath, 11.5, color = LinearColors.TextMuted, lines = 3)
                    }
                    if (album.resident) SlideText("常驻", 11, 600, LinearColors.AccentText)
                    Icon(SlideIcons.Chevron, null, Modifier.size(14.dp), LinearColors.TextPlaceholder)
                }
                SlideDivider()
            }
        }
    }
}
