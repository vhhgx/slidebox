package com.local.slidebox.data.screenshots

import android.content.ContentUris
import android.content.ContentValues
import android.provider.MediaStore
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.model.PhotoItem
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.Images.Media
import com.local.slidebox.PhotoSorterApp
import com.local.slidebox.data.MediaTrashState
import com.local.slidebox.data.db.ScreenshotDao
import com.local.slidebox.data.db.ScreenshotItem
import com.local.slidebox.data.model.MediaOperationResult
import com.local.slidebox.data.sync.LocalTreeFileClient
import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncContentHasher
import com.local.slidebox.data.sync.remote.RemoteClientFactory
import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.childRemotePath
import com.local.slidebox.util.PermissionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

val ScreenshotItem.uri get() = ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, mediaId)

internal data class ShotPlan(val item: ScreenshotItem, val size: Long, val mime: String,
    val choice: Int?, val revision: String, val failed: Boolean = false)

class ScreenshotArchive(
    private val app: PhotoSorterApp,
    private val dao: ScreenshotDao = app.database.screenshots(),
    private val settings: () -> ScreenshotConfig = ScreenshotStore(app)::current,
    private val analyze: (ScreenshotConfig, Uri) -> Boolean = VisionClient(app)::analyze,
    private val client: (SyncAccount) -> RemoteFileClient = { RemoteClientFactory().create(it) },
    private val account: suspend (String) -> SyncAccount? = { app.syncRepository.accountById(it) }
) {
    private suspend fun targetAvailable(cfg: ScreenshotConfig): Boolean =
        if (cfg.rules.isEmpty()) cfg.accountId.isEmpty() || cfg.matchesTarget(account(cfg.accountId))
        else cfg.rules.all { it.action != ShotAction.UPLOAD || it.destination(cfg).matchesTarget(account(it.account)) }

    private fun original(item: ScreenshotItem) = checkNotNull(app.contentResolver.openInputStream(item.uri))
    private fun hash(item: ScreenshotItem) = original(item).use(SyncContentHasher::sha256)

    private suspend fun verified(item: ScreenshotItem, remote: RemoteFileClient?): Boolean {
        if (item.hash.isBlank() || hash(item) != item.hash) return false
        val copyHash = if (item.account.isEmpty()) {
            LocalTreeFileClient(app, item.tree).contentHash(item.path)
        } else {
            checkNotNull(remote).download(item.path).getOrThrow().use(SyncContentHasher::sha256)
        }
        return item.hash == copyHash
    }

    private fun now() = System.currentTimeMillis() / 1000

    private fun photo(item: ScreenshotItem): PhotoItem {
        val cols = arrayOf(Media.DISPLAY_NAME, Media.DATE_ADDED, Media.RELATIVE_PATH, Media.SIZE, Media.MIME_TYPE)
        return checkNotNull(app.contentResolver.query(item.uri, cols, null, null, null)).use {
            check(it.moveToFirst() && it.getLong(1) == item.added) { "截图不存在或已变化" }
            PhotoItem(item.mediaId, item.uri, it.getString(0), item.added, 0, it.getLong(3), null, null,
                null, null, it.getString(2), mimeType = it.getString(4))
        }
    }

    private fun unchanged(item: ScreenshotItem, source: String = item.source): PhotoItem {
        val current = photo(item)
        check((source.isEmpty() || current.relativePath == source) && item.hash.isNotEmpty() &&
            hash(item) == item.hash) { "截图已变化，操作已停止" }
        return current
    }

    private suspend fun move(item: ScreenshotItem, undo: Boolean): MediaOperationResult {
        val file = unchanged(item, if (undo) item.path else item.source)
        val folder = if (undo) item.source else item.path
        return app.mediaRepository.movePhotoToAlbum(file, AlbumItem(folder, folder, folder, 0, null))
    }

    suspend fun requestTrash(item: ScreenshotItem) = request(listOf(item))

    suspend fun request(rows: List<ScreenshotItem>): MediaOperationResult = withContext(Dispatchers.IO) {
        val status = rows.first().status
        check(rows.size <= 200 && rows.all { it.status == status && dao.find(it.mediaId) == it })
        when (status) {
            ScreenshotItem.MOVE, ScreenshotItem.MOVED -> {
                val undo = status == ScreenshotItem.MOVED
                val files = rows.map { unchanged(it, if (undo) it.path else it.source) }
                if (Build.VERSION.SDK_INT >= 30) app.mediaRepository.createBatchWriteRequest(files)
                else {
                    check(rows.size == 1)
                    val result = move(rows.first(), undo)
                    if (result == MediaOperationResult.Success) recordMove(rows.first())
                    result
                }
            }
            ScreenshotItem.TRASHED -> {
                check(Build.VERSION.SDK_INT >= 30)
                check(rows.all { app.mediaRepository.queryTrashState(it.uri).getOrNull() == MediaTrashState.TRASHED })
                MediaOperationResult.PermissionRequired(MediaStore.createTrashRequest(app.contentResolver, rows.map { it.uri }, false))
            }
            ScreenshotItem.PENDING, ScreenshotItem.CLEAN -> {
                rows.forEach { item ->
                    unchanged(item)
                    if (status == ScreenshotItem.CLEAN) check(item.due in 1..now())
                    else {
                        val remote = if (item.account.isEmpty()) null else client(checkNotNull(account(item.account)))
                        check(verified(item, remote)) { "副本或原图已变化，已停止回收" }
                    }
                }
                app.mediaRepository.createTrashRequestForUris(rows.map { it.uri })
            }
            else -> error("当前状态不可操作")
        }
    }

    private suspend fun recordMove(item: ScreenshotItem) {
        dao.save(item.copy(status = if (item.status == ScreenshotItem.MOVED) ScreenshotItem.KEPT else ScreenshotItem.MOVED))
    }

    suspend fun finishTrash(item: ScreenshotItem) = withContext(Dispatchers.IO) {
        if (dao.find(item.mediaId) != item) return@withContext
        when (item.status) {
            ScreenshotItem.MOVE, ScreenshotItem.MOVED -> {
                check(move(item, item.status == ScreenshotItem.MOVED) == MediaOperationResult.Success) { "移动失败，请检查相册权限" }
                recordMove(item)
            }
            ScreenshotItem.TRASHED -> {
                if (app.mediaRepository.queryTrashState(item.uri).getOrNull() == MediaTrashState.VISIBLE)
                    dao.save(item.copy(status = ScreenshotItem.KEPT))
            }
            ScreenshotItem.PENDING, ScreenshotItem.CLEAN -> {
                if (app.mediaRepository.queryTrashState(item.uri).getOrNull() == MediaTrashState.TRASHED)
                    dao.save(item.copy(status = ScreenshotItem.TRASHED))
            }
        }
        app.mediaRepository.invalidateAlbums()
    }

    private suspend fun requireActive(cfg: ScreenshotConfig) {
        currentCoroutineContext().ensureActive()
        check(PermissionHelper.hasPhotoReadPermission(app) && settings() == cfg && cfg.enabled) { "设置或权限已变化，请重新分析" }
        if (cfg.wifiOnly) {
            val net = app.getSystemService(android.net.ConnectivityManager::class.java)
            check(!net.isActiveNetworkMetered) { "请连接非计费网络" }
        }
    }

    private suspend fun plan(cfg: ScreenshotConfig, item: ScreenshotItem, size: Long, mime: String): ShotPlan {
        requireActive(cfg)
        check(targetAvailable(cfg)) { "请重新确认截图归档目标" }
        val fingerprint = hash(item)
        val choice = if (cfg.rules.isEmpty()) {
            if (analyze(cfg, item.uri)) 0 else null
        } else VisionClient(app).classify(cfg, item.uri)
        requireActive(cfg)
        check(hash(item) == fingerprint)
        val name = if (choice == null) "保留" else cfg.rules.getOrNull(choice)?.name ?: "默认归档"
        return ShotPlan(item.copy(category = name, hash = fingerprint), size, mime, choice, cfg.revision)
    }

    internal suspend fun process(cfg: ScreenshotConfig, item: ScreenshotItem, size: Long, mime: String) =
        execute(cfg, plan(cfg, item, size, mime))

    private suspend fun execute(cfg: ScreenshotConfig, plan: ShotPlan): ScreenshotItem {
        requireActive(cfg)
        check(plan.revision == cfg.revision && !plan.failed)
        val item = plan.item.copy(handled = now())
        val choice = plan.choice ?: return item.copy(status = ScreenshotItem.KEPT)
        val rule = cfg.rules.getOrNull(choice)
        if (rule?.action == ShotAction.KEEP) return item.copy(status = ScreenshotItem.KEPT)
        unchanged(item)
        if (rule?.action == ShotAction.MOVE) {
            val pending = item.copy(status = ScreenshotItem.MOVE, path = rule.folder)
            return when (move(pending, false)) {
                MediaOperationResult.Success -> pending.copy(status = ScreenshotItem.MOVED)
                is MediaOperationResult.PermissionRequired -> pending
                is MediaOperationResult.Failed -> error("移动失败")
            }
        }
        if (rule?.action == ShotAction.CLEAN) {
            check(Build.VERSION.SDK_INT >= 30)
            return item.copy(status = ScreenshotItem.CLEAN, due = now() + rule.days * 86400L)
        }
        val dest = rule?.destination(cfg) ?: cfg
        val name = ScreenshotPolicy.archiveName(item.mediaId, item.hash, plan.mime)
        val remote = if (dest.accountId.isEmpty()) null else {
            val destination = account(dest.accountId)
            check(destination != null && dest.matchesTarget(destination)) { "请重新确认截图归档目标" }
            requireActive(cfg)
            client(destination)
        }
        val target = if (remote == null) {
            val local = LocalTreeFileClient(app, dest.tree)
            val path = if (local.contentHash(name) == item.hash) name
                else checkNotNull(original(item).use { local.writeNewFile(name, it) })
            item.copy(tree = dest.tree, path = path)
        } else {
            val dir = dest.remoteDirectory
            remote.ensureDirectory(dir).getOrThrow()
            val path = childRemotePath(dir, name)
            if (remote.listFiles(dir).getOrThrow().none { it.name == name }) {
                requireActive(cfg)
                original(item).use { remote.upload(path, it, plan.size).getOrThrow() }
            }
            item.copy(account = dest.accountId, path = path)
        }
        check(verified(target, remote))
        val policy = rule?.original ?: cfg.original
        if (Build.VERSION.SDK_INT < 30 || policy == OriginalPolicy.KEEP) return target.copy(status = ScreenshotItem.COPIED)
        if (policy == OriginalPolicy.TRASH) {
            requireActive(cfg)
            unchanged(target)
            val changed = try {
                app.contentResolver.update(item.uri, ContentValues().apply { put(Media.IS_TRASHED, 1) }, null, null)
            } catch (_: Exception) { 0 }
            if (changed > 0) {
                app.mediaRepository.invalidateAlbums()
                return target.copy(status = ScreenshotItem.TRASHED)
            }
        }
        return target.copy(status = ScreenshotItem.PENDING)
    }

    private suspend fun candidates(cfg: ScreenshotConfig, history: Boolean, limit: Int): List<Triple<ScreenshotItem, Long, String>> {
        val columns = arrayOf(Media._ID, Media.DATE_ADDED, Media.DISPLAY_NAME, Media.RELATIVE_PATH, Media.SIZE, Media.MIME_TYPE)
        val after = "(${Media.DATE_ADDED} > ? OR (${Media.DATE_ADDED} = ? AND ${Media._ID} > ?))"
        val where = "${Media.IS_PENDING} = 0 AND ${Media.SIZE} > 0 AND " + if (history) "NOT $after" else after
        val args = arrayOf(cfg.since.toString(), cfg.since.toString(), cfg.firstId.toString())
        val sort = "${Media.DATE_ADDED} " + if (history) "DESC" else "ASC"
        val rows = mutableListOf<Triple<ScreenshotItem, Long, String>>()
        checkNotNull(app.contentResolver.query(Media.EXTERNAL_CONTENT_URI, columns, where, args, sort)).use { c ->
            while (c.moveToNext() && rows.size < limit) {
                currentCoroutineContext().ensureActive()
                val path = c.getString(3) ?: continue
                if (!ScreenshotPolicy.matches(path, c.getString(2).orEmpty())) continue
                val id = c.getLong(0)
                val added = c.getLong(1)
                val old = dao.find(id)
                if (old != null && !(history && old.status == ScreenshotItem.FAILED)) continue
                if (!history) {
                    val wait = ArchiveTiming.due(added, cfg.delayMinutes) - now()
                    if (wait > 0) {
                        ScreenshotScheduler.later(app, wait)
                        break
                    }
                }
                rows.add(Triple(ScreenshotItem(id, added, ScreenshotItem.FAILED, source = path),
                    c.getLong(4), c.getString(5).orEmpty()))
            }
        }
        return rows
    }

    internal suspend fun preview(cfg: ScreenshotConfig, limit: Int, progress: (Int, Int) -> Unit) = withContext(Dispatchers.IO) {
        requireActive(cfg)
        val rows = candidates(cfg, true, limit)
        rows.mapIndexed { i, (item, size, mime) ->
            progress(i + 1, rows.size)
            try {
                plan(cfg, item, size, mime)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                requireActive(cfg)
                ShotPlan(item.copy(category = "分析失败"), size, mime, null, cfg.revision, failed = true)
            }
        }
    }

    internal suspend fun applyPreview(cfg: ScreenshotConfig, rows: List<ShotPlan>, progress: (Int, Int) -> Unit) =
        withContext(Dispatchers.IO) {
            var failures = 0
            rows.forEachIndexed { i, plan ->
                requireActive(cfg)
                progress(i + 1, rows.size)
                val old = dao.find(plan.item.mediaId)
                if (old == null || old.status == ScreenshotItem.FAILED) {
                    try {
                        unchanged(plan.item)
                        dao.save(execute(cfg, plan))
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failures++ }
                } else failures++
            }
            failures
        }

    suspend fun scan(): Boolean = withContext(Dispatchers.IO) {
        val cfg = settings()
        if (!cfg.canSchedule || !PermissionHelper.hasPhotoReadPermission(app) || !targetAvailable(cfg)) {
            return@withContext false
        }
        requireActive(cfg)
        var pending = false
        val rows = candidates(cfg, false, 6)
        for ((item, size, mime) in rows.take(5)) {
            val result = try {
                process(cfg, item, size, mime)
            } catch (e: CancellationException) { throw e }
            catch (failure: Exception) {
                requireActive(cfg)
                val reason = failure.message?.takeIf { it.startsWith("视觉接口返回 HTTP") }
                item.copy(handled = now(), message = reason ?: "分析或归档失败，原图已保留")
            }
            dao.save(result)
            if (result.status in setOf(ScreenshotItem.PENDING, ScreenshotItem.MOVE)) pending = true
        }
        if (rows.size > 5) ScreenshotScheduler.scan(app)
        pending
    }
}
