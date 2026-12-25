package com.local.slidebox.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.local.slidebox.data.duplicateAlbumLabels
import com.local.slidebox.data.model.AlbumItem

private val AlbumCardBg = Color.White.copy(alpha = 0.78f)
private val AlbumCardBorder = Color.Black.copy(alpha = 0.06f)
private val AlbumTextMain = Color(0xFF171717)
private val AlbumTextMuted = Color(0xFF737373)
private val AlbumAccent = Color(0xFFF97316)

@Composable
fun AlbumBottomBar(
    albums: List<AlbumItem>,
    onAlbumClick: (AlbumItem) -> Unit,
    onCreateAlbumClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlightedAlbumId: String? = null
) {
    val labels = remember(albums) { albums.duplicateAlbumLabels() }
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "create_new_album") {
            AlbumTransferItem(
                name = "新相册",
                isAdd = true,
                onClick = onCreateAlbumClick
            )
        }
        items(albums, key = { it.id }) { album ->
            AlbumTransferItem(
                name = labels[album.id] ?: album.name,
                album = album,
                isActive = album.id == highlightedAlbumId,
                onClick = { onAlbumClick(album) }
            )
        }
    }
}

@Composable
private fun AlbumTransferItem(
    name: String,
    album: AlbumItem? = null,
    isAdd: Boolean = false,
    isActive: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = Modifier
            .widthIn(min = 56.dp, max = if (album != null && name != album.name) 138.dp else 72.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .shadow(
                    elevation = if (isActive) 8.dp else 4.dp,
                    shape = shape,
                    ambientColor = if (isActive) AlbumAccent.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.05f),
                    spotColor = if (isActive) AlbumAccent.copy(alpha = 0.28f) else Color.Black.copy(alpha = 0.06f)
                )
                .clip(shape)
                .background(if (isActive) Color.White else AlbumCardBg)
                .border(
                    border = BorderStroke(
                        width = if (isActive) 1.5.dp else 1.dp,
                        color = if (isActive) AlbumAccent else AlbumCardBorder
                    ),
                    shape = shape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (album != null) AlbumThumbnail(album, Modifier.size(46.dp), 13.dp) else Icon(
                imageVector = SlideIcons.Plus,
                contentDescription = name,
                modifier = Modifier.size(20.dp),
                tint = when {
                    isActive -> AlbumAccent
                    isAdd -> AlbumTextMuted
                    else -> AlbumTextMain
                }
            )
        }
        Text(
            text = name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (isActive) AlbumTextMain else AlbumTextMuted
        )
    }
}
