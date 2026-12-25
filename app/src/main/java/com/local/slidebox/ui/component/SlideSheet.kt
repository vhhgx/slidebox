package com.local.slidebox.ui.component

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.local.slidebox.ui.component.LinearColors as Ink

/** The app supplies its own handle, close action and dock. Only the middle pane scrolls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlideSheet(
    title: String,
    onClose: () -> Unit,
    onBack: (() -> Unit)? = null,
    closeLabel: String = "关闭",
    scrollable: Boolean = true,
    dock: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val screen = LocalConfiguration.current.screenHeightDp.dp
    val topInset = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val ime = with(density) { WindowInsets.ime.getBottom(this).toDp() }
    val height = minOf(screen * .88f, (screen - ime - topInset - 4.dp).coerceAtLeast(178.dp))
    ModalBottomSheet(
        onDismissRequest = onBack ?: onClose,
        sheetState = sheet, dragHandle = null,
        containerColor = Color.White, contentColor = Ink.TextMain,
        scrimColor = Color(0x6B0F0F12), shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = height)) {
            Spacer(Modifier.align(Alignment.CenterHorizontally).padding(top = 9.dp, bottom = 4.dp)
                .size(36.dp, 4.dp).background(Color(0xFFE4E4E7), CircleShape))
            Row(Modifier.fillMaxWidth().padding(18.dp, 6.dp, 18.dp, 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                if (onBack != null) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(Color(0xFFF4F4F5))
                        .clickable(role = Role.Button, onClick = onBack), Alignment.Center) {
                        Icon(SlideIcons.Back, "返回", Modifier.size(16.dp), Ink.SoftInk)
                    }
                }
                SlideText(title, 15.5, 650, modifier = Modifier.weight(1f))
                SlideText(closeLabel, 13, 500, Ink.TextMuted,
                    Modifier.clickable(role = Role.Button, onClick = onClose).padding(2.dp, 4.dp))
            }
            SlideDivider()
            val vertical = if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().then(vertical).padding(18.dp, 14.dp), content = content)
            if (dock != null) {
                SlideDivider()
                Row(Modifier.fillMaxWidth().padding(18.dp, 10.dp, 18.dp, 14.dp), Arrangement.spacedBy(10.dp),
                    Alignment.CenterVertically, content = dock)
            }
        }
    }
}

@Composable
fun SlideDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier, thickness = 1.dp, color = Color(0x10171717))
}

@Composable
fun SlideButton(
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    danger: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val color = when {
        !primary -> Color(0xFFF4F4F5)
        danger -> Color(0xFFDC2626)
        else -> Ink.Accent
    }
    val text = when { primary -> Color.White; danger -> Color(0xFFDC2626); else -> Ink.SoftInk }
    Row(
        modifier.heightIn(min = 42.dp).alpha(if (enabled) 1f else .44f)
            .shadow(if (primary) 4.dp else 0.dp, shape, ambientColor = color.copy(alpha = .25f),
                spotColor = color.copy(alpha = .55f))
            .clip(shape).background(color).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(16.dp), text)
        SlideText(label, 13.5, 600, text)
    }
}

@Composable
fun SlideGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(bottom = 10.dp).slideSurface(16.dp, Ink.Background), content = content)
}

@Composable
fun SlideLabel(label: String) {
    SlideText(label, 11.5, 600, Ink.TextMuted, Modifier.padding(2.dp, 2.dp, 2.dp, 7.dp))
}

@Composable
fun SlideNotice(text: String, danger: Boolean = false) {
    SlideText(text, 12, color = if (danger) Color(0xFFAC3126) else Color(0xFF933E0A),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .background(if (danger) Color(0xFFFEF2F2) else Color(0xFFFFF5EA), RoundedCornerShape(12.dp))
            .padding(12.dp, 10.dp), height = 18, lines = Int.MAX_VALUE)
}

@Composable
fun SlideSwitch(checked: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.size(40.dp, 22.dp).background(if (checked) Ink.Accent else Color(0xFFD4D4D8), CircleShape)
        .padding(2.dp), if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
        Spacer(Modifier.size(18.dp).shadow(1.dp, CircleShape).background(Color.White))
    }
}

@Composable
fun SlideRow(
    title: String,
    detail: String? = null,
    icon: ImageVector? = null,
    checked: Boolean? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val interact = when {
        onClick == null -> Modifier
        checked != null -> Modifier.toggleable(checked, enabled, Role.Switch) { onClick() }
        else -> Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).alpha(if (enabled) 1f else .5f)
        .then(interact).padding(horizontal = 13.dp, vertical = 11.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (icon != null) {
            Box(Modifier.size(36.dp).background(Color(0xFFF4F4F5), RoundedCornerShape(11.dp)), Alignment.Center) {
                Icon(icon, null, Modifier.size(17.dp), if (danger) Ink.Danger else Ink.SoftInk)
            }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            SlideText(title, 13.5, 600, if (danger) Color(0xFFDC2626) else Ink.TextMain, lines = 2)
            if (!detail.isNullOrBlank()) SlideText(detail, 11.5, color = Ink.TextMuted, lines = 5)
        }
        when {
            trailing != null -> trailing()
            checked != null -> SlideSwitch(checked)
            onClick != null -> Icon(SlideIcons.Chevron, null, Modifier.size(14.dp), Color(0xFFB4B4BA))
        }
    }
}

@Composable
fun SlideChoice(title: String, detail: String? = null, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    SlideRow(title, detail, enabled = enabled, trailing = {
        if (selected) Icon(SlideIcons.Check, "已选择", Modifier.size(17.dp), Ink.AccentText)
    }, onClick = onClick)
}

@Composable
fun SlideField(
    value: String,
    hint: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Text,
    obscure: Boolean = false,
    lines: Int = 1,
    enabled: Boolean = true,
    description: String = hint,
    onChange: (String) -> Unit
) {
    BasicTextField(
        value = value, onValueChange = onChange,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = description }
            .slideSurface(10.dp, Ink.Background, Color(0xFFE4E4E7)).padding(10.dp, 8.dp),
        textStyle = TextStyle(color = Ink.TextMain, fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 19.sp),
        enabled = enabled, singleLine = lines == 1, maxLines = lines, cursorBrush = SolidColor(Ink.Accent),
        visualTransformation = if (obscure) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        decorationBox = { input ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) SlideText(hint, color = Ink.TextPlaceholder)
                input()
            }
        }
    )
}
