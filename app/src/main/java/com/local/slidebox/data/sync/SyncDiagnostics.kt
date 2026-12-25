package com.local.slidebox.data.sync

import android.net.Uri
import com.local.slidebox.PhotoSorterApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Store only enum codes, numeric measures and counters, never exception messages or file paths. */
internal object SyncDiagnostics {
    private const val LIMIT = 160
    private val lock = Any()
    private fun file(app: PhotoSorterApp) = File(app.noBackupFilesDir, "sync-diagnostics.txt")

    suspend fun record(app: PhotoSorterApp, result: SyncRunResult, elapsed: Long) = withContext(Dispatchers.IO) {
        if (!SyncPreferences.get(app).debug) return@withContext
        synchronized(lock) {
            val file = file(app)
            val prior = if (file.exists()) file.readLines().takeLast(LIMIT - 1) else emptyList()
            val line = with(result.summary) {
                "${System.currentTimeMillis()},${result.status.name},$elapsed,$uploads,$downloads,$localTrash,$remoteTrash,$skipped,${result.errors.size}"
            }
            file.writeText((prior + line).joinToString("\n", postfix = "\n"))
        }
    }

    suspend fun clear(app: PhotoSorterApp) = withContext(Dispatchers.IO) { synchronized(lock) { file(app).delete() } }

    suspend fun export(app: PhotoSorterApp, uri: Uri) = withContext(Dispatchers.IO) {
        val rules = app.syncRepository.rules.first()
        val settings = SyncPreferences.get(app)
        val protocols = app.database.syncAccountDao().getAccounts().groupingBy { it.protocol }.eachCount()
        val logs = app.syncRepository.logs.first()
        val body = buildString {
            appendLine("api=${android.os.Build.VERSION.SDK_INT}")
            appendLine("workers=${settings.workers}")
            appendLine("rules=${rules.size}")
            appendLine("enabled=${rules.count { it.active }}")
            appendLine("background=${SyncScheduler.observeEnabled(app).first()}")
            SyncProtocol.entries.forEach { appendLine("${it.name}=${protocols[it.name] ?: 0}") }
            SyncMode.entries.forEach { mode -> appendLine("${mode.name}=${rules.count { it.mode == mode }}") }
            SyncRunStatus.entries.forEach { status -> appendLine("${status.name}=${logs.count { it.status == status.name }}") }
            appendLine("pending=${logs.count { it.pendingAuthorization != 0 && !it.pendingAuthorizationResolved }}")
        }
        val events = if (settings.debug) synchronized(lock) {
            file(app).takeIf { it.exists() }?.readText()
        } else null
        ZipOutputStream(requireNotNull(app.contentResolver.openOutputStream(uri, "wt"))).use { zip ->
            zip.putNextEntry(ZipEntry("summary.txt"))
            zip.write(body.toByteArray())
            zip.closeEntry()
            if (events != null) {
                zip.putNextEntry(ZipEntry("sync.csv"))
                zip.write("time_ms,status,duration_ms,uploads,downloads,local_trash,remote_trash,skips,errors\n".toByteArray())
                zip.write(events.toByteArray())
                zip.closeEntry()
            }
        }
    }
}
