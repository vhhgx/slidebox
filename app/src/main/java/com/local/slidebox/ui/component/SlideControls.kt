package com.local.slidebox.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.ui.component.LinearColors as Ink

@Composable
fun SlideText(
    text: String,
    size: Number = 13,
    weight: Int = 400,
    color: Color = Ink.TextMain,
    modifier: Modifier = Modifier,
    lines: Int = 1,
    height: Number = size.toFloat() * 1.42f,
    spacing: Number = 0,
    align: TextAlign? = null
) {
    Text(
        text, modifier, color, fontSize = size.toFloat().sp, fontWeight = FontWeight(weight),
        lineHeight = height.toFloat().sp, letterSpacing = spacing.toFloat().sp, textAlign = align,
        maxLines = lines, overflow = TextOverflow.Ellipsis
    )
}

@Composable
fun SlideHeader(
    kicker: String,
    title: String,
    meta: String? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(20.dp, 6.dp, 20.dp, 10.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            SlideText(kicker, 11, 500, Ink.TextPlaceholder, height = 14, spacing = .11)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                SlideText(title, 22, 700, modifier = Modifier.alignByBaseline(), height = 25.3, spacing = -.66)
                if (meta != null) SlideText(meta, 12, 550, Ink.TextPlaceholder, Modifier.alignByBaseline())
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

@Composable
fun SlideAction(
    icon: ImageVector,
    description: String,
    orange: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 34.dp,
    iconSize: Dp = 18.dp,
    onClick: () -> Unit
) {
    val shade = if (orange) Ink.Accent else Color(0x69171717)
    Box(
        Modifier.size(size).alpha(if (enabled) 1f else .45f)
            .shadow(if (orange) 5.dp else 2.dp, CircleShape, ambientColor = shade, spotColor = shade)
            .background(if (orange) Ink.Accent else Color.White.copy(alpha = .88f))
            .then(if (orange) Modifier else Modifier.border(1.dp, Color(0x14171717), CircleShape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, description, Modifier.size(iconSize), if (orange) Color.White else Ink.SoftInk)
    }
}

fun Modifier.slideSurface(
    radius: Dp = 16.dp,
    background: Color = Color.White.copy(alpha = .9f),
    border: Color = Color(0x12171717),
    elevation: Dp = 0.dp
): Modifier {
    val shape = RoundedCornerShape(radius)
    val shade = Color(0x6A171717)
    return (if (elevation > 0.dp) shadow(elevation, shape, ambientColor = shade, spotColor = shade) else clip(shape))
        .background(background)
        .then(if (border.alpha > 0f) Modifier.border(1.dp, border, shape) else Modifier)
}

@Composable
fun AlbumThumbnail(album: AlbumItem, modifier: Modifier, radius: Dp = 10.dp, elevation: Dp = 0.dp,
                   pixels: Int = if (radius == 10.dp) 144 else 384) {
    Box(
        modifier.slideSurface(radius, Color(0xFFFFEDD5), Color.Transparent, elevation),
        contentAlignment = Alignment.Center
    ) {
        if (album.coverUri != null) {
            PhotoThumbnail(album.coverUri, null, Modifier.fillMaxSize(), pixels, album.coverModified)
        } else {
            Icon(SlideIcons.Folder, null, Modifier.fillMaxSize(.48f), Ink.AccentText)
        }
    }
}

@Composable
fun SlideSection(title: String, meta: String?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        SlideText(title, 12, 600, Ink.TextMuted, Modifier.weight(1f))
        if (meta != null) SlideText(meta, 12, 500, Color(0xFF9A9AA0))
    }
}

@Composable
fun SlidePill(label: String, selected: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    SlideText(
        label, 12, if (selected) 600 else 500, if (selected) Color.White else Color(0xFF6E6E73),
        Modifier.slideSurface(100.dp, if (selected) Ink.TextMain else Color.White.copy(alpha = .85f))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = if (compact) 7.dp else 12.dp, vertical = 7.dp)
    )
}
