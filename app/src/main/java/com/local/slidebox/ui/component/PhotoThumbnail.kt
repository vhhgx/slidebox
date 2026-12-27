package com.local.slidebox.ui.component

import android.net.Uri
import android.util.Size
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.Fetcher
import coil.request.ImageRequest
import coil.request.Options
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.CancellationException

private val thumbnailSlots = Semaphore(3)
private object MediaThumb : Fetcher.Factory<Uri> {
    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        if (data.authority != "media") return null
        return Fetcher {
            thumbnailSlots.withPermit {
                try {
                    val size = (options.size.width as? coil.size.Dimension.Pixels)?.px ?: 384
                    val bitmap = options.context.contentResolver.loadThumbnail(data, Size(size, size), null)
                    DrawableResult(BitmapDrawable(options.context.resources, bitmap), true, DataSource.DISK)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null } // Coil can still decode providers without thumbnails.
            }
        }
    }
}

@Composable
internal fun PhotoThumbnail(uri: Uri, label: String?, modifier: Modifier, pixels: Int, version: Long = 0) {
    val context = LocalContext.current
    val request = remember(context, uri, pixels, version) {
        ImageRequest.Builder(context).data(uri).size(pixels)
            .memoryCacheKey("thumb:$uri:$pixels:$version")
            .fetcherFactory(MediaThumb).build()
    }
    AsyncImage(request, label, modifier, contentScale = ContentScale.Crop)
}
