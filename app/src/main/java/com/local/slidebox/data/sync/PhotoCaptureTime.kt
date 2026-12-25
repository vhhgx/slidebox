package com.local.slidebox.data.sync

import android.content.Context
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** SAF has no DATE_TAKEN column. Consult metadata only for an image being filed by capture date. */
internal object PhotoCaptureTime {
    private val dateFormat = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT)

    fun read(context: Context, uri: Uri): Long? {
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { file ->
                val exif = ExifInterface(file.fileDescriptor)
                parse(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL), exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL))
            }
        } catch (_: java.io.IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun parse(date: String?, offset: String?, local: ZoneId = ZoneId.systemDefault()): Long? {
        if (date.isNullOrBlank()) return null
        val value = runCatching { LocalDateTime.parse(date.trim(), dateFormat) }.getOrNull() ?: return null
        val zone = offset?.let { runCatching { ZoneOffset.of(it.trim()) }.getOrNull() } ?: local
        return value.atZone(zone).toInstant().toEpochMilli().takeIf { it > 0 }
    }
}
