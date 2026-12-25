package com.local.slidebox.data

import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncTargetType
import java.net.URI
import java.util.Locale

/** Only Android image locations can be moved to with a MediaStore RELATIVE_PATH update. */
internal fun mediaDestinationPath(path: String): String? {
    val segments = path.removeSuffix("/").split('/')
    if (segments.first().lowercase(Locale.ROOT) !in setOf("pictures", "dcim")) return null
    if (segments.any { part ->
            part.isBlank() || part.startsWith('.') || part.any { it.isISOControl() || it in "\\:*?\"<>|" }
        }) return null
    return segments.joinToString("/", postfix = "/")
}

internal fun String.albumKey() = trimEnd('/').lowercase(Locale.ROOT)

internal fun SyncRule.galleryPath(): String? {
    if (targetType == SyncTargetType.ALBUM) return localRelativePath ?: albumId
    return primaryTreePath(localTreeUri)
}

internal fun primaryTreePath(uri: String?): String? {
    if (uri == null) return null
    val tree = runCatching { URI(uri) }.getOrNull() ?: return null
    if (tree.scheme != "content" || tree.authority != "com.android.externalstorage.documents") return null
    val prefix = "/tree/primary:"
    if (tree.path?.startsWith(prefix) != true) return null
    return mediaDestinationPath(tree.path.removePrefix(prefix))
}

/** Separate sorting destinations from the set used to count uncategorized images. */
internal data class AlbumLibrary(
    val created: List<AlbumItem> = emptyList(),
    val residents: Set<String> = emptySet(),
    val excluded: Set<String> = emptySet(),
    val pins: Set<String> = emptySet(),
    val rules: List<SyncRule> = emptyList()
) {
    private val pinKeys = pins.mapTo(hashSetOf()) { it.albumKey() }
    private val residentPaths = buildMap {
        created.forEach { put(it.relativePath.albumKey(), it.relativePath) }
        rules.forEach { rule ->
            if (rule.options.archived || rule.mode == SyncMode.REMOTE_TO_PHONE_MOVE || rule.mode == SyncMode.REMOTE_TO_PHONE_BACKUP) return@forEach
            rule.galleryPath()?.let(::mediaDestinationPath)?.let { put(it.albumKey(), it) }
        }
        residents.forEach { path -> mediaDestinationPath(path)?.let { put(it.albumKey(), it) } }
        excluded.forEach { remove(it.albumKey()) }
    }

    fun merge(media: List<AlbumItem>, forSorting: Boolean = false): List<AlbumItem> {
        val result = LinkedHashMap<String, AlbumItem>()
        media.forEach { album ->
            val key = album.relativePath.albumKey()
            if (forSorting && mediaDestinationPath(album.relativePath) == null) return@forEach
            result[key] = album.copy(resident = key in residentPaths, pinned = key in pinKeys)
        }
        for ((key, path) in residentPaths) {
            if (key !in result) {
                result[key] = AlbumItem(path, path.trimEnd('/').substringAfterLast('/'), path,
                    0, null, resident = true, pinned = key in pinKeys)
            }
        }
        return result.values.sortedWith(
            compareByDescending<AlbumItem> { it.pinned }
                .thenByDescending { forSorting && it.resident }
                .thenByDescending { it.photoCount }
                .thenBy { it.name }
        )
    }
}

internal fun albumNameError(name: String, existing: List<AlbumItem> = emptyList()): String? {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return "相册名称不能为空"
    if (trimmed.startsWith('.') || trimmed.any { it.isISOControl() }) return "请输入可见的相册名称"
    if (trimmed.length > 80) return "相册名称过长"
    if (trimmed.any { it in setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|') }) {
        return "相册名称不能包含路径特殊字符"
    }
    val key = "Pictures/$trimmed/".albumKey()
    if (existing.any { it.relativePath.albumKey() == key }) {
        return "相册已存在"
    }
    return null
}

/** Labels for compact views lacking the full path. Always keep the album ID as the action target. */
internal fun List<AlbumItem>.duplicateAlbumLabels(): Map<String, String> {
    val counts = groupingBy { it.name.lowercase(Locale.ROOT) }.eachCount()
    val duplicates = filter { counts.getValue(it.name.lowercase(Locale.ROOT)) > 1 }
    if (duplicates.isEmpty()) return emptyMap()
    val bySuffix = duplicates.groupBy {
        it.relativePath.trim('/').split('/').takeLast(2).joinToString("/").lowercase(Locale.ROOT)
    }
    return buildMap {
        for (group in bySuffix.values) for (album in group) {
            val path = album.relativePath.trim('/')
            put(album.id, if (group.size == 1) path.split('/').takeLast(2).joinToString("/") else path)
        }
    }
}
