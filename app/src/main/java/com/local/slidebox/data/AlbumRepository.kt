package com.local.slidebox.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.local.slidebox.data.model.AlbumItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.albumDataStore by preferencesDataStore("albums")

class AlbumRepository(
    private val context: Context
) {
    private val targetAlbumKey = stringSetPreferencesKey("target_albums")

    val targetAlbums: Flow<List<AlbumItem>> =
        context.albumDataStore.data.map { preferences ->
            preferences[targetAlbumKey]
                .orEmpty()
                .mapNotNull { encoded -> decodeAlbum(encoded) }
                .sortedBy { it.name.lowercase() }
        }

    suspend fun createAlbum(name: String): Result<AlbumItem> = runCatching {
        val normalized = name.trim()
        validateAlbumName(normalized)?.let { throw IllegalArgumentException(it) }

        val relativePath = "Pictures/$normalized/"
        val album = AlbumItem(
            id = relativePath,
            name = normalized,
            relativePath = relativePath,
            photoCount = 0,
            coverUri = null
        )

        context.albumDataStore.edit { preferences ->
            val current = preferences[targetAlbumKey].orEmpty()
            if (current.mapNotNull(::decodeAlbum).any { it.name.equals(normalized, ignoreCase = true) }) {
                throw IllegalArgumentException("相册已存在")
            }
            preferences[targetAlbumKey] = current + encodeAlbum(album)
        }
        album
    }

    fun validateAlbumName(name: String, existing: List<AlbumItem> = emptyList()): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "相册名称不能为空"
        if (trimmed.length > 80) return "相册名称过长"
        if (trimmed.any { it in setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|') }) {
            return "相册名称不能包含路径特殊字符"
        }
        if (existing.any { it.name.equals(trimmed, ignoreCase = true) }) {
            return "相册已存在"
        }
        return null
    }

    private fun encodeAlbum(album: AlbumItem): String =
        "${album.name}\u001F${album.relativePath}"

    private fun decodeAlbum(value: String): AlbumItem? {
        val parts = value.split('\u001F')
        if (parts.size != 2) return null
        return AlbumItem(
            id = parts[1],
            name = parts[0],
            relativePath = parts[1],
            photoCount = 0,
            coverUri = null
        )
    }
}
