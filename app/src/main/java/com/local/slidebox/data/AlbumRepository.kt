package com.local.slidebox.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.sync.SyncRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.albumDataStore by preferencesDataStore("albums")

class AlbumRepository internal constructor(
    private val store: DataStore<Preferences>,
    rules: Flow<List<SyncRule>>
) {
    constructor(context: Context, rules: Flow<List<SyncRule>>) : this(context.albumDataStore, rules)

    private val targetAlbumKey = stringSetPreferencesKey("target_albums")

    private val residentKey = stringSetPreferencesKey("resident_paths")
    private val excludedKey = stringSetPreferencesKey("hidden_empty_paths")
    private val pinsKey = stringSetPreferencesKey("pinned_paths")

    private val preferences = store.data.map { data ->
        AlbumLibrary(
            created = data[targetAlbumKey].orEmpty().mapNotNull(::decodeAlbum).sortedBy { it.name.lowercase() },
            residents = data[residentKey].orEmpty(), excluded = data[excludedKey].orEmpty(),
            pins = data[pinsKey].orEmpty()
        )
    }

    val targetAlbums: Flow<List<AlbumItem>> = preferences.map { it.created }.distinctUntilChanged()

    internal val library = combine(preferences, rules) { prefs, savedRules -> prefs.copy(rules = savedRules) }

    suspend fun setResident(path: String, enabled: Boolean) {
        val normalized = requireNotNull(mediaDestinationPath(path)) { "此目录无法直接移入照片" }
        store.edit { data ->
            data[residentKey] = data[residentKey].orEmpty().togglePath(normalized, enabled)
            data[excludedKey] = data[excludedKey].orEmpty().togglePath(normalized, !enabled)
        }
    }

    suspend fun setPinned(path: String, enabled: Boolean) {
        store.edit { data ->
            data[pinsKey] = data[pinsKey].orEmpty().togglePath(path, enabled)
        }
    }

    private fun Set<String>.togglePath(path: String, enabled: Boolean): Set<String> =
        filterNotTo(linkedSetOf()) { it.albumKey() == path.albumKey() }.apply { if (enabled) add(path) }

    suspend fun createAlbum(name: String): Result<AlbumItem> = runCatching {
        val normalized = name.trim()
        albumNameError(normalized)?.let { throw IllegalArgumentException(it) }

        val relativePath = "Pictures/$normalized/"
        // Reuse a previously hidden empty album, preserving the directory spelling used by its rules.
        val key = relativePath.albumKey()
        val saved = store.edit { data ->
            val current = data[targetAlbumKey].orEmpty()
            val hidden = data[excludedKey].orEmpty()
            val hiddenPath = hidden.firstOrNull { it.albumKey() == key }
            val exists = current.any { decodeAlbum(it)?.relativePath?.albumKey() == key }
            require(!exists || hiddenPath != null) { "相册已存在" }
            if (!exists) {
                val path = hiddenPath ?: relativePath
                val album = AlbumItem(path, path.trimEnd('/').substringAfterLast('/'), path, 0, null)
                data[targetAlbumKey] = current + encodeAlbum(album)
            }
            data[excludedKey] = hidden.togglePath(relativePath, false)
        }
        saved[targetAlbumKey].orEmpty().asSequence().mapNotNull(::decodeAlbum)
            .first { it.relativePath.albumKey() == key }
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
