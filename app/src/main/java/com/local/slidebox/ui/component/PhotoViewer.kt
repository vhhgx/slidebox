package com.local.slidebox.ui.component

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import coil.size.Size
import com.local.slidebox.data.model.PhotoItem

internal fun buildPhotoImageRequest(
    context: Context,
    photo: PhotoItem,
    maxWidthPx: Int,
    maxHeightPx: Int
): ImageRequest = ImageRequest.Builder(context)
    .data(photo.uri)
    .size(Size(maxWidthPx.coerceAtLeast(1), maxHeightPx.coerceAtLeast(1)))
    .scale(Scale.FIT)
    .precision(Precision.INEXACT)
    .build()

@Composable
fun PhotoViewer(
    photo: PhotoItem?,
    modifier: Modifier = Modifier,
    drawBackground: Boolean = true,
    cornerRadius: Dp = 0.dp,
    borderColor: Color = Color.Transparent,
    shadowElevation: Dp = 0.dp
) {
    val containerModifier = if (drawBackground) {
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    } else {
        modifier.fillMaxSize()
    }

    if (photo == null) {
        Box(
            modifier = containerModifier,
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator()
        }
        return
    }

    if (cornerRadius <= 0.dp && shadowElevation <= 0.dp) {
        Box(
            modifier = containerModifier,
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = photo.uri,
                contentDescription = photo.displayName,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit
            )
        }
        return
    }

    val context = LocalContext.current
    val shape = RoundedCornerShape(cornerRadius)

    BoxWithConstraints(
        modifier = containerModifier,
        contentAlignment = Alignment.Center
    ) {
        val maxWidthPx = constraints.maxWidth.coerceAtLeast(1)
        val maxHeightPx = constraints.maxHeight.coerceAtLeast(1)
        val request = remember(photo.uri, maxWidthPx, maxHeightPx) {
            buildPhotoImageRequest(context, photo, maxWidthPx, maxHeightPx)
        }
        val painter = rememberAsyncImagePainter(model = request)
        val intrinsic = painter.intrinsicSize
        val hasSize = intrinsic.isSpecified && intrinsic.width > 0f && intrinsic.height > 0f

        if (hasSize && maxWidth > 0.dp && maxHeight > 0.dp) {
            val imageRatio = intrinsic.width / intrinsic.height
            val containerRatio = maxWidth.value / maxHeight.value
            val fittedWidth = if (imageRatio > containerRatio) maxWidth else maxHeight * imageRatio
            val fittedHeight = if (imageRatio > containerRatio) maxWidth / imageRatio else maxHeight

            Box(
                modifier = Modifier
                    .size(width = fittedWidth, height = fittedHeight)
                    .then(
                        if (shadowElevation > 0.dp) {
                            Modifier.shadow(
                                elevation = shadowElevation,
                                shape = shape,
                                ambientColor = Color.Black.copy(alpha = 0.14f),
                                spotColor = Color.Black.copy(alpha = 0.18f)
                            )
                        } else {
                            Modifier
                        }
                    )
                    .clip(shape)
                    .then(
                        if (borderColor != Color.Transparent) {
                            Modifier.border(BorderStroke(1.dp, borderColor), shape)
                        } else {
                            Modifier
                        }
                    )
            ) {
                Image(
                    painter = painter,
                    contentDescription = photo.displayName,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
        } else {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 2.5.dp,
                color = Color(0xFFF97316)
            )
        }
    }
}
