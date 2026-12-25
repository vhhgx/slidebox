package com.local.slidebox.data.screenshots

import android.content.ContentUris
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.Images.Media
import com.local.slidebox.PhotoSorterApp
import com.local.slidebox.data.MediaTrashState
import com.local.slidebox.data.db.ScreenshotDao
import com.local.slidebox.data.db.ScreenshotItem
import com.local.slidebox.data.model.MediaOperationResult
import com.local.slidebox.data.sync.LocalTreeFileClient
import com.local.slidebox.data.sync.SyncContentHasher
import com.local.slidebox.data.sync.remote.RemoteClientFactory
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.childRemotePath
import com.local.slidebox.util.PermissionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

val ScreenshotItem.uri get() = ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, mediaId)

class ScreenshotArchive(
    private val app: PhotoSorterApp,
    private val dao: ScreenshotDao = app.database.screenshots(),
    private val settings: () -> ScreenshotConfig = ScreenshotStore(app)::current,
    private val analyze: (ScreenshotConfig, Uri) -> Boolean = VisionClient(app)::analyze,
    private val client: suspend (String) -> RemoteFileClient = { account ->
        RemoteClientFactory().create(app.syncRepository.accounts.first().single { it.id == account })
    }
) {
    private fun original(item: ScreenshotItem) = checkNotNull(app.contentResolver.openInputStream(item.uri))
    private fun hash(item: ScreenshotItem) = original(item).use(SyncContentHasher::sha256)

    private suspend fun verified(item: ScreenshotItem): Boolean {
        if (item.hash.isBlank() || hash(item) != item.hash) return false
        val copyHash = if (item.account.isEmpty()) {
            LocalTreeFileClient(app, item.tree).contentHash(item.path)
        } else {
            client(item.account).download(item.path).getOrThrow().use(SyncContentHasher::sha256)
        }
        return item.hash == copyHash
    }

    suspend fun requestTrash(item: ScreenshotItem): MediaOperationResult = withContext(Dispatchers.IO) {
        check(dao.find(item.mediaId) == item && item.status == ScreenshotItem.PENDING)
        check(verified(item)) { "副本或原图已变化，已停止回收" }
        app.mediaRepository.createTrashRequestForUris(listOf(item.uri))
    }

    suspend fun finishTrash(item: ScreenshotItem) {
        if (app.mediaRepository.queryTrashState(item.uri).getOrNull() == MediaTrashState.TRASHED) {
            dao.save(item.copy(status = ScreenshotItem.TRASHED))
        }
    }

    private suspend fun requireActive(cfg: ScreenshotConfig) {
        currentCoroutineContext().ensureActive()
        check(PermissionHelper.hasPhotoReadPermission(app) && settings() == cfg && cfg.enabled)
    }

    internal suspend fun process(cfg: ScreenshotConfig, item: ScreenshotItem, size: Long, mime: String): ScreenshotItem {
        requireActive(cfg)
        val hash = hash(item)
        val name = ScreenshotPolicy.archiveName(item.mediaId, hash, mime)
        requireActive(cfg)
        if (!analyze(cfg, item.uri)) return item.copy(status = ScreenshotItem.KEPT)
        requireActive(cfg)
        check(hash(item) == hash)
        val target = if (cfg.accountId.isEmpty()) {
            val local = LocalTreeFileClient(app, cfg.tree)
            val path = if (local.contentHash(name) == hash) name
                else checkNotNull(original(item).use { local.writeNewFile(name, it) })
            item.copy(tree = cfg.tree, path = path, hash = hash)
        } else {
            val remote = client(cfg.accountId)
            val dir = cfg.remoteDirectory
            remote.ensureDirectory(dir).getOrThrow()
            val path = childRemotePath(dir, name)
            if (remote.listFiles(dir).getOrThrow().none { it.name == name }) {
                requireActive(cfg)
                original(item).use { remote.upload(path, it, size).getOrThrow() }
            }
            item.copy(account = cfg.accountId, path = path, hash = hash)
        }
        check(verified(target))
        return target.copy(status = if (Build.VERSION.SDK_INT >= 30) ScreenshotItem.PENDING else ScreenshotItem.COPIED)
    }

    suspend fun scan(): Boolean = withContext(Dispatchers.IO) {
        val cfg = settings()
        if (!cfg.enabled || !PermissionHelper.hasPhotoReadPermission(app)) return@withContext false
        val cutoff = System.currentTimeMillis() / 1000 - 7 * 86400
        dao.trim(cutoff)
        val columns = arrayOf(Media._ID, Media.DATE_ADDED, Media.DISPLAY_NAME, Media.RELATIVE_PATH,
            Media.SIZE, Media.MIME_TYPE)
        val where = "${Media.DATE_ADDED} >= ? AND (${Media.DATE_ADDED} > ? OR ${Media._ID} > ?) " +
            "AND ${Media.IS_PENDING} = 0 AND ${Media.SIZE} > 0"
        val args = arrayOf(maxOf(cfg.since, cutoff).toString(), cfg.since.toString(), cfg.firstId.toString())
        var pending = false
        var attempts = 0
        checkNotNull(app.contentResolver.query(Media.EXTERNAL_CONTENT_URI, columns, where, args, "${Media._ID} ASC")).use { cursor ->
            while (cursor.moveToNext()) {
                if (!ScreenshotPolicy.matches(cursor.getString(3), cursor.getString(2).orEmpty())) continue
                val id = cursor.getLong(0)
                if (dao.find(id) != null) continue
                if (attempts++ >= 5) {
                    ScreenshotScheduler.scan(app)
                    break
                }
                val item = ScreenshotItem(id, cursor.getLong(1), ScreenshotItem.FAILED)
                val result = try {
                    process(cfg, item, cursor.getLong(4), cursor.getString(5))
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    requireActive(cfg)
                    val reason = failure.message?.takeIf { it.startsWith("视觉接口返回 HTTP") }
                    item.copy(message = reason ?: "分析或归档失败，原图已保留")
                }
                dao.save(result)
                if (result.status == ScreenshotItem.PENDING) pending = true
            }
        }
        pending
    }
}
