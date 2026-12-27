package com.local.slidebox.data.sync.remote

import com.local.slidebox.data.sync.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

class WebDavRemoteFileClient(
    private val account: SyncAccount,
    private val client: OkHttpClient = http
) : RemoteFileClient {
    private companion object {
        val http = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS).build()
        val properties = """<propfind xmlns="DAV:"><prop><resourcetype/><getcontentlength/><getlastmodified/></prop></propfind>"""
            .toRequestBody("application/xml; charset=utf-8".toMediaType())
    }

    private val root by lazy { davRoot(account.host, account.port) }

    private fun url(path: String, collection: Boolean = false) = root.newBuilder().apply {
        requireSafeRemotePath(path)
        val relative = normalizeRemotePath(path).trim('/')
        if (relative.isNotEmpty()) {
            relative.split('/').forEach { addPathSegment(it) }
            if (collection) addPathSegment("")
        }
    }.build()

    private fun request(path: String, folder: Boolean = false) = Request.Builder()
        .url(url(path, folder))
        .header("Authorization", Credentials.basic(account.username, account.password, Charsets.UTF_8))

    private fun call(builder: Request.Builder) = client.newCall(builder.build()).execute()

    private fun Response.checkStatus() {
        check(isSuccessful && code != 207) { "WebDAV ${request.method} 失败（HTTP $code）" }
    }

    private fun query(path: String, depth: Int, folder: Boolean): List<RemoteFileEntry>? {
        val req = request(path, folder).header("Depth", depth.toString()).method("PROPFIND", properties)
        return call(req).use { response ->
            if (response.code == 404) return null
            check(response.code == 207) { "WebDAV 查询失败（HTTP ${response.code}）" }
            davEntries(checkNotNull(response.body).string(), response.request.url, path, depth)
        }
    }

    private fun stat(path: String) = query(path, 0, false)?.single()
    private fun mkdir(path: String) {
        requireSafeRemotePath(path)
        var current = ""
        for (part in normalizeRemotePath(path).split('/').filter(String::isNotEmpty)) {
            current += "/$part"
            val exists = query(current, 0, true)?.single()
            if (exists == null) call(request(current, true).method("MKCOL", null)).use { response ->
                // Two uploads may both find a new archive directory missing.
                if (response.code !in setOf(405, 409) || query(current, 0, true)?.singleOrNull()?.isDirectory != true) {
                    response.checkStatus()
                }
            }
            else check(exists.isDirectory) { "同名文件占用了目录" }
        }
    }

    private fun move(from: String, to: String) {
        val req = request(from).header("Destination", url(to).toString())
            .header("Overwrite", "F").method("MOVE", null)
        call(req).use { it.checkStatus() }
    }

    private fun remove(path: String) {
        requireSafeRemoteFilePath(path)
        call(request(path).delete()).use { it.checkStatus() }
    }

    private fun put(path: String, input: InputStream, size: Long) {
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = size
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) { sink.writeAll(input.source()) }
        }
        call(request(path).header("If-None-Match", "*").put(body)).use { it.checkStatus() }
    }

    private fun <T> read(path: String, block: (InputStream) -> T) =
        call(request(path).get()).use { response ->
            check(response.code == 200) { "WebDAV 下载失败（HTTP ${response.code}）" }
            block(checkNotNull(response.body).byteStream())
        }

    private suspend fun <T> io(block: () -> T) = withContext(Dispatchers.IO) { runCatching(block) }

    override suspend fun testConnection() = io {
        check(query("/", 0, true)?.single()?.isDirectory == true) { "WebDAV 根目录不可用" }
    }

    override suspend fun listFiles(path: String) = io {
        query(path, 1, true) ?: error("WebDAV 目录不存在")
    }

    override suspend fun fileEntry(path: String) = io {
        remoteSyncFilePathSafetyError(path)?.let(::error)
        stat(normalizeRemotePath(path))
    }

    override suspend fun ensureDirectory(path: String) = io { mkdir(path) }

    override suspend fun upload(path: String, input: InputStream, size: Long) = store(path, input, size, null)
    override suspend fun uploadReplacing(expected: RemoteFileEntry, input: InputStream, size: Long) =
        store(expected.path, input, size, expected)

    private suspend fun store(path: String, input: InputStream, size: Long, expected: RemoteFileEntry?) = io {
        remoteSyncFilePathSafetyError(path)?.let(::error)
        val target = normalizeRemotePath(path)
        mkdir(target.substringBeforeLast('/'))
        stagedUpload(target, size, expected, ::stat, { put(it, input, size) }, ::move, ::remove)
    }

    override suspend fun download(path: String): Result<InputStream> = download(path) { it }

    override suspend fun download(path: String, monitor: (OutputStream) -> OutputStream): Result<InputStream> = io {
        remoteSyncFilePathSafetyError(path)?.let(::error)
        val file = createRemoteDownloadTempFile()
        try {
            read(path) { stream -> file.outputStream().use { stream.copyTo(monitor(it)) } }
            TempFileInputStream(file)
        } catch (failure: Throwable) {
            file.delete()
            throw failure
        }
    }

    override suspend fun probeTrashDirectory(path: String) = io {
        require(RemoteTrashPath.isTrashPath(path))
        mkdir(path)
        val probe = childRemotePath(path, ".slidebox_probe_${UUID.randomUUID()}.tmp")
        put(probe, byteArrayOf().inputStream(), 0)
        remove(probe)
    }

    private fun trash(path: String): RemoteTrashMoveResult {
        remoteSyncFilePathSafetyError(path)?.let(::error)
        val entry = checkNotNull(stat(path)?.takeUnless { it.isDirectory }) { "回收源文件不可用" }
        val hash = read(path, SyncContentHasher::sha256)
        mkdir(RemoteTrashPath.directoryForSource(path))
        val dest = uniqueRemotePath(RemoteTrashPath.defaultPathForSource(path)) { stat(it) != null }
        check(stat(path) == entry) { "回收源文件已变化" }
        move(path, dest)
        return RemoteTrashMoveResult(entry.path, dest, entry.size, hash)
    }

    override suspend fun moveToTrash(path: String) = moveToTrashTracked(path).map { Unit }
    override suspend fun moveToTrashTracked(path: String) = io { trash(path) }

    override suspend fun restoreFromTrash(
        trashPath: String, destinationPath: String, conflictPolicy: TrashRestoreConflictPolicy
    ) = io {
        remoteTrashFilePathSafetyError(trashPath)?.let(::error)
        remoteSyncFilePathSafetyError(destinationPath)?.let(::error)
        check(stat(trashPath)?.isDirectory == false) { "回收文件不可用" }
        val dest = normalizeRemotePath(destinationPath)
        mkdir(dest.substringBeforeLast('/'))
        val target = planRemoteTrashRestoreTarget(dest, conflictPolicy) { stat(it) != null }
        val restored = target.path ?: return@io RemoteTrashRestoreResult(trashPath, target.status)
        val replaced = if (target.replaceExisting) trash(dest) else null
        try {
            move(trashPath, restored)
        } catch (failure: Throwable) {
            if (replaced != null) runCatching { move(replaced.trashPath, dest) }
                .exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        RemoteTrashRestoreResult(trashPath, target.status, restored, replaced?.trashPath, replaced)
    }

    override suspend fun purgeTrash(path: String, expectation: SyncTrashFileExpectation?) = io {
        remoteTrashFilePathSafetyError(path)?.let(::error)
        val entry = checkNotNull(stat(path)?.takeUnless { it.isDirectory }) { "回收文件不可用" }
        expectation?.let {
            trashFileIdentityError(entry.size, entry.modifiedAt, it)?.let(::error)
            it.verifyHash { read(path, SyncContentHasher::sha256) }
        }
        remove(path)
    }

    override suspend fun delete(path: String) = io {
        remoteSyncFilePathSafetyError(path)?.let(::error)
        check(stat(path)?.isDirectory == false) { "不能删除目录" }
        remove(path)
    }
}
