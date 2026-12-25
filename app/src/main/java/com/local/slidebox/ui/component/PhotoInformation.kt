package com.local.slidebox.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.data.sync.formatBytes
import com.local.slidebox.ui.component.LinearColors as Ink
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PhotoInformation(photo: PhotoItem, onCollapse: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    val path = photo.relativePath?.let { it.trimEnd('/') + "/" + photo.displayName } ?: photo.uri.toString()
    val pixels = photo.width?.toLong()?.times(photo.height ?: 0)?.takeIf { it > 0 }
    val time = photo.takenAtMillis ?: photo.dateModified
    val date = remember(time) {
        if (time > 0) SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.CHINA).format(Date(time)) else "未知"
    }
    val type = (photo.mimeType?.substringAfter('/') ?: photo.displayName.substringAfterLast('.', "未知")).uppercase(Locale.ROOT)
    var copied by remember(photo.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().heightIn(max = LocalConfiguration.current.screenHeightDp.dp * .58f)
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Color.White)
            .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp, 0.dp, 20.dp, 18.dp)
    ) {
        Box(Modifier.fillMaxWidth().height(28.dp).clickable(role = Role.Button, onClickLabel = "收起照片信息", onClick = onCollapse)
            .pointerInput(Unit) {
                var delta = 0f
                detectVerticalDragGestures(onDragStart = { delta = 0f }, onDragEnd = {
                    if (delta > 28.dp.toPx()) onCollapse()
                }) { change, dy -> change.consume(); delta += dy }
            }, Alignment.Center) {
            Spacer(Modifier.size(36.dp, 4.dp).background(Color(0xFFE4E4E7), CircleShape))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            SlideText("照片信息", 16, 650)
            Row(Modifier.clip(CircleShape).background(Ink.AccentLight).clickable(role = Role.Button) {
                clipboard.setText(AnnotatedString(path))
                copied = true
            }.padding(10.dp, 5.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Icon(if (copied) SlideIcons.Check else SlideIcons.Copy, null, Modifier.size(13.dp), Ink.AccentText)
                SlideText(if (copied) "已复制" else "复制路径", 12, 600, Ink.AccentText)
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
            PhotoMetric(if (pixels != null) "${photo.width} × ${photo.height}" else "未知",
                pixels?.let { String.format(Locale.US, "%.1f MP", it / 1_000_000.0) } ?: "分辨率")
            PhotoMetric(formatBytes(photo.size), "文件大小")
            PhotoMetric(if (type == "JPG") "JPEG" else type, "原图格式")
        }
        PhotoAttribute("所属相册", photo.bucketName ?: "未知")
        SlideDivider()
        PhotoAttribute("存储路径", path)
        SlideDivider()
        PhotoAttribute(if (photo.takenAtMillis != null) "拍摄时间" else "修改时间", date)
    }
}

@Composable
private fun RowScope.PhotoMetric(value: String, name: String) {
    Column(Modifier.weight(1f).heightIn(min = 64.dp).slideSurface(12.dp, Ink.Background)
        .padding(horizontal = 4.dp, vertical = 9.dp), Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally) {
        SlideText(value, 13, 650, lines = 2, align = TextAlign.Center)
        SlideText(name, 10.5, color = Ink.TextPlaceholder)
    }
}

@Composable
private fun PhotoAttribute(name: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), Arrangement.spacedBy(14.dp)) {
        SlideText(name, 12.5, color = Ink.TextPlaceholder)
        SlideText(value, 12.5, 500, modifier = Modifier.weight(1f), align = TextAlign.End, lines = Int.MAX_VALUE)
    }
}
