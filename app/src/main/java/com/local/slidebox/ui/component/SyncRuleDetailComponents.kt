package com.local.slidebox.ui.component

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.inbound
import com.local.slidebox.ui.component.LinearColors as Ink

@Composable
internal fun RuleEndpoints(
    title: String, subtitle: String, localPath: String, account: String, remotePath: String,
    mode: SyncMode, enabled: Boolean, changeEnabled: (Boolean) -> Unit,
    edit: () -> Unit, pickLocal: () -> Unit, pickRemote: () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).warmSurface(20.dp, elevation = 3.dp).padding(15.dp),
        Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(role = Role.Button, onClick = edit)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    SlideText(title, 16, 700, modifier = Modifier.weight(1f, false), spacing = -.32)
                    Icon(SlideIcons.Edit, "编辑名称和方向", Modifier.size(14.dp), Ink.AccentText)
                }
                SlideText(subtitle, 11.5, color = Ink.TextPlaceholder, lines = 2)
            }
            SlideSwitch(enabled, Modifier.semantics { contentDescription = "启用规则" }
                .toggleable(enabled, role = Role.Switch, onValueChange = changeEnabled))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Endpoint(Modifier.weight(1f), SlideIcons.Phone, "手机目录", localPath, "选择路径 ›", pickLocal)
            Box(Modifier.size(30.dp).slideSurface(99.dp, Ink.Accent, Color.Transparent, 4.dp)
                .clickable(role = Role.Button, onClick = edit), Alignment.Center) {
                Icon(if (mode == SyncMode.TWO_WAY) SlideIcons.Both else SlideIcons.Arrow, "修改同步方向",
                    Modifier.size(14.dp).rotate(if (mode.inbound) 180f else 0f), Color.White)
            }
            Endpoint(Modifier.weight(1f), SlideIcons.Drive, account, remotePath, "选择目录 ›", pickRemote)
        }
    }
}

@Composable
private fun Endpoint(modifier: Modifier, icon: ImageVector, title: String, path: String, link: String, open: () -> Unit) {
    Column(modifier.slideSurface(14.dp, Color.White.copy(.94f), Ink.AccentBorder)
        .clickable(role = Role.Button, onClick = open).padding(11.dp, 10.dp), Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(14.dp), Ink.TextPlaceholder)
            SlideText(title, 10, 600, Ink.TextPlaceholder)
        }
        SlideText(path, 12, 650)
        SlideText(link, 11, 550, Ink.AccentText)
    }
}

@Composable
internal fun RuleAction(modifier: Modifier, label: String, icon: ImageVector, archive: Boolean, onClick: () -> Unit) {
    val color = if (archive) ErrorInk else Ink.SoftInk
    Row(modifier.heightIn(min = 38.dp)
        .slideSurface(12.dp, if (archive) Color(0xFFFFF7F7) else Ink.Background, if (archive) ErrorInk.copy(.17f) else Line)
        .clickable(role = Role.Button, onClick = onClick), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(14.dp), color)
        SlideText(label, 12, 550, color)
    }
}
