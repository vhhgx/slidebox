package com.local.slidebox.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import com.local.slidebox.data.model.PhotoItem

@Composable
fun PhotoViewer(
    photo: PhotoItem?,
    modifier: Modifier = Modifier,
    drawBackground: Boolean = true
) {
    val containerModifier = if (drawBackground) {
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    } else {
        modifier.fillMaxSize()
    }

    Box(
        modifier = containerModifier,
        contentAlignment = Alignment.Center
    ) {
        if (photo == null) {
            CircularProgressIndicator()
        } else {
            AsyncImage(
                model = photo.uri,
                contentDescription = photo.displayName,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit
            )
        }
    }
}
