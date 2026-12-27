package com.local.slidebox

import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.local.slidebox.data.db.AppDatabase
import com.local.slidebox.data.db.SyncAccountEntity
import com.local.slidebox.data.db.toEntity
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.data.sync.*
import com.local.slidebox.data.sync.remote.*
import com.local.slidebox.ui.component.linearGridBackground
import com.local.slidebox.ui.screen.SyncSettingsScreen
import com.local.slidebox.util.PermissionHelper
import com.local.slidebox.util.PhotoReadAccess
import com.local.slidebox.viewmodel.SyncSettingsViewModel
import com.local.slidebox.viewmodel.SyncSettingsViewModelFactory
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Isolated test database and a loopback SMB share. No saved account or existing photo is used. */
class SyncMoveUiTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    // Use the application's real frame clock during the multi-minute SMB transfer.
    private fun node(text: String): AccessibilityNodeInfo? {
        val automation = instrumentation.uiAutomation
        // Replacing the initial loading state in an offscreen list can leave a stale root in UiAutomation.
        if (Build.VERSION.SDK_INT >= 34) automation.clearCache()
        val root = automation.rootInActiveWindow ?: return null
        if (root.packageName?.toString() != instrumentation.targetContext.packageName) return null
        fun visit(item: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (item.text?.toString() == text || item.contentDescription?.toString() == text) return item
            for (i in 0 until item.childCount) {
                val child = item.getChild(i) ?: continue
                visit(child)?.let { return it }
            }
            return null
        }
        return visit(root)
    }

    private fun waitFor(text: String): AccessibilityNodeInfo {
        val end = SystemClock.elapsedRealtime() + 45_000
        while (SystemClock.elapsedRealtime() < end) {
            node(text)?.let { return it }
            SystemClock.sleep(180)
        }
        val active = instrumentation.uiAutomation.rootInActiveWindow
        error("Did not find $text in ${active?.packageName} (${active?.childCount} root children)")
    }

    private fun click(text: String) {
        var item = waitFor(text)
        while (!item.isClickable) item = checkNotNull(item.parent)
        check(item.isEnabled && item.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    @Test fun backupWaitsForConfirmationAndKeepsAllOriginals() = runMove(false)

    @Test fun parallelBackupShowsActiveFilesAndPreservesOriginalsAfterDisconnect() = runMove(true)

    private fun runMove(disconnect: Boolean) {
        val args = InstrumentationRegistry.getArguments()
        val memory = args.getString("slideboxMemory") == "true"
        assumeTrue((memory || args.getString("slideboxLocalFixtures") == "true") && Build.VERSION.SDK_INT >= 30)
        val app = ApplicationProvider.getApplicationContext<PhotoSorterApp>()
        check(app.packageName.endsWith(".qa") && PermissionHelper.photoReadAccess(app) == PhotoReadAccess.FULL)
        val fixture = args.getString("slideboxSmbSample")?.let(UUID::fromString)
        val large = fixture != null && args.getString("slideboxFew") != "true"
        val managed = PermissionHelper.canManageMedia(app)
        if (large || managed) check(Build.PRODUCT.startsWith("sdk"))
        val count = if (disconnect) (if (large) 708 else 4) else (if (large) 706 else 3)
        val successes = if (disconnect) count - 1 else count
        val background = disconnect && Build.PRODUCT.startsWith("sdk")
        val captureScreens = large || args.getString("slideboxCapture") == "true"
        val brokenName = "Screenshot_2026-11-23-23-19-11-29_${UUID.randomUUID()}.png"
        val runId = UUID.randomUUID()
        val folder = if (fixture != null) "/Incoming/load-$fixture" else "/Incoming/run-$runId"
        val path = "Pictures/MoveReview-$runId/"
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val target = SyncRule("review", "fixture", "album:$path", SyncTargetType.ALBUM, "Screenshots",
            path, path, null, folder, SyncMode.PHONE_TO_REMOTE_BACKUP, enabled = true, lastSyncAt = null,
            options = SyncRuleOptions(name = "截图"))
        val client = if (memory) BackupFlowTest.MemoryRemote() else RemoteClientFactory().create(SyncAccount("fixture", "测试服务器", SyncProtocol.SMB, "127.0.0.1",
            18710, "Demo", null, "qa", "qa", "/", 1, 1))
        val checked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val exactLookups = java.util.concurrent.CopyOnWriteArrayList<String>()
        val fullListings = AtomicInteger()
        val blockRecheck = AtomicBoolean(true)
        val allowCheck = CompletableDeferred<Unit>()
        val peak = AtomicInteger()
        val current = AtomicInteger()
        val allActive = CompletableDeferred<Unit>()
        val allowUpload = CompletableDeferred<Unit>()
        val failedAttempts = AtomicInteger()
        val limit = runBlocking { SyncPreferences.get(app).workers }
        args.getString("slideboxExpectWorkers")?.let { assertEquals(it.toInt(), limit) }
        fun assertNotice(heading: String, progress: Boolean = false) {
            if (args.getString("slideboxExpectNotice") != "true") return
            val manager = app.getSystemService(android.app.NotificationManager::class.java)
            val end = SystemClock.elapsedRealtime() + 6_000
            while (SystemClock.elapsedRealtime() < end) {
                val notice = manager.activeNotifications.firstOrNull {
                    it.notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() == heading &&
                        (progress || it.id == SyncNotificationNotifier.MANUAL_ID)
                }?.notification
                if (notice != null) {
                    assertFalse(notice.extras.toString().contains(brokenName))
                    if (progress) assertTrue(notice.flags and android.app.Notification.FLAG_FOREGROUND_SERVICE != 0)
                    return
                }
                SystemClock.sleep(80)
            }
            error("Missing notification: $heading")
        }
        val pausable = object : RemoteFileClient by client {
            override suspend fun upload(path: String, input: java.io.InputStream, size: Long): Result<Unit> {
                if (!disconnect || path.substringAfterLast('/').startsWith(".slidebox")) return client.upload(path, input, size)
                val active = current.incrementAndGet()
                peak.updateAndGet { maxOf(it, active) }
                try {
                    val prefix = if (memory && !allowUpload.isCompleted) {
                        kotlinx.coroutines.delay(550)
                        ByteArray((size * active / (limit + 1)).toInt()).also {
                            java.io.DataInputStream(input).readFully(it)
                        }
                    } else ByteArray(0)
                    if (active == limit) allActive.complete(Unit)
                    withTimeout(120_000) { allowUpload.await() }
                    if (path.endsWith("/$brokenName") && failedAttempts.get() < 2) {
                        failedAttempts.incrementAndGet()
                        input.read()
                        return Result.failure(java.net.SocketException("Broken pipe"))
                    }
                    val stream = if (prefix.isEmpty()) input else java.io.SequenceInputStream(prefix.inputStream(), input)
                    return client.upload(path, stream, size)
                } finally { current.decrementAndGet() }
            }
            override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> {
                fullListings.incrementAndGet()
                error("Upload must not enumerate $path")
            }
            override suspend fun fileEntry(path: String): Result<RemoteFileEntry?> {
                exactLookups += path
                return client.fileEntry(path)
            }
            override suspend fun fileEntries(paths: List<String>): Result<List<RemoteFileEntry>> {
                checked.addAll(paths)
                if (blockRecheck.getAndSet(false)) withTimeout(60_000) { allowCheck.await() }
                return client.fileEntries(paths)
            }
        }
        val repo = SyncRepository(app, app.mediaRepository, db.syncAccountDao(), db.syncTargetDao(),
            db.syncRuleDao(), db.syncFileStateDao(), db.syncLogDao(), db.syncTrashDao(),
            remoteClientFactory = object : RemoteClientProvider {
                override fun create(account: SyncAccount) = pausable
            })
        val image = ByteArrayOutputStream().apply {
            // Opt-in volume test on the disposable emulator. One incompressible image
            // keeps memory bounded while the transfer covers approximately 700 MB.
            val bitmap = if (large && args.getString("slideboxFullImages") == "true") {
                val random = java.util.Random(20261218L)
                Bitmap.createBitmap(432, 760, Bitmap.Config.ARGB_8888).apply {
                    setHasAlpha(false)
                    val pixels = IntArray(width * height) { random.nextInt() or 0xff000000.toInt() }
                    setPixels(pixels, 0, width, 0, 0, width, height)
                }
            } else Bitmap.createBitmap(80, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2688C9.toInt()) }
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, this))
            bitmap.recycle()
        }.toByteArray()
        if (large) {
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(image)
            java.io.File(app.cacheDir, "review-source.sha256").writeText(hash.joinToString("") { "%02x".format(it) })
        }
        val added = mutableListOf<PhotoItem>()
        fun addImage(i: Int) = runBlocking {
            val name = if (disconnect && i == 0) brokenName else "Screenshot_2026-12-18_${i.toString().padStart(4, '0')}_$runId.png"
            added += requireNotNull(app.mediaRepository.insertImage(path, name, image.inputStream(),
                image.size.toLong()).getOrThrow())
        }
        fun capture(name: String) {
            if (!captureScreens) return
            // A pulsing transfer indicator can keep the main loop busy indefinitely.
            // The accessibility waits already check the screen. Allow the sheet to settle.
            SystemClock.sleep(650)
            val screenshot = instrumentation.uiAutomation.takeScreenshot()
            try {
                java.io.File(app.cacheDir, "review-$name.png").outputStream().use {
                    check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                screenshot.recycle()
            }
        }
        val requestSeen = AtomicBoolean()
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        lateinit var vm: SyncSettingsViewModel
        try {
            runBlocking {
                db.syncAccountDao().upsert(SyncAccountEntity("fixture", "测试服务器", "SMB", "127.0.0.1", 18710,
                    "Demo", null, "qa", "", "/", 1, 1))
                db.syncRuleDao().upsert(target.toEntity())
            }
            repeat(count, ::addImage)
            scenario.onActivity { activity ->
                activity.enableEdgeToEdge()
                val factory = SyncSettingsViewModelFactory(repo, app.mediaRepository, app.albumRepository)
                vm = ViewModelProvider(activity, factory)[SyncSettingsViewModel::class.java]
                activity.setContent {
                    CompositionLocalProvider(LocalAppContainer provides app) {
                        Box(Modifier.fillMaxSize().linearGridBackground().navigationBarsPadding()) {
                            SyncSettingsScreen(vm, vm.uiState.collectAsState().value, active = true, settingsPage = false,
                                onSubpage = {}, onScopedStorageRequest = { _, respond ->
                                    requestSeen.set(true)
                                    respond(false)
                                }, accountsOnly = false, photoReadAccess = PhotoReadAccess.FULL,
                                onRequestPermission = {}, onOpenSettings = {}, onOpenScreenshots = {}, onBack = {},
                                shortcutAlbum = null, onShortcutConsumed = {}, onSafety = {})
                        }
                    }
                }
            }
            waitFor("立刻同步")
            assertNull(node("上传并回收"))
            capture("start")
            click("立刻同步")
            waitFor("正在准备同步")
            runBlocking { withTimeout(20_000) { while (checked.isEmpty()) kotlinx.coroutines.delay(40) } }
            assertNull(node("同步预览"))
            assertNull(node("核对原图回收"))
            assertNull(vm.uiState.value.syncPreview)
            assertFalse(requestSeen.get())
            repeat(3) { addImage(count + it) }
            capture("checking")
            allowCheck.complete(Unit)
            waitFor("确认同步")
            waitFor("上传后保留手机原文件")
            assertEquals(count, vm.uiState.value.syncPreview!!.summary.uploads)
            assertEquals(0, vm.uiState.value.syncPreview!!.summary.localTrash)
            assertTrue(runBlocking { client.listFiles(folder).getOrThrow() }.none { it.name.contains(runId.toString()) })
            capture("confirmation")
            click("开始同步")
            if (disconnect) {
                runBlocking { withTimeout(25_000) { allActive.await() } }
                assertEquals(limit, peak.get())
                assertNotNull(app.activeTransfer)
                assertEquals(limit, repo.liveTransfer.value?.activeBytes?.size)
                assertNotice("Slidebox · 同步", progress = true)
                if (memory) runBlocking {
                    val live = withTimeout(5_000) {
                        repo.liveTransfer.first { state -> state != null &&
                            state.fileRates.values.count { it.bytesPerSecond > 0 } == limit }
                    }!!
                    assertTrue(live.percent in 1..99)
                    val now = System.nanoTime()
                    assertEquals(live.fileRates.values.sumOf { it.at(now) }, live.speedAt(now))
                    assertNotNull(live.remainingSeconds(now))
                }
                val active = repo.liveTransfer.value!!.activeFiles
                assertEquals(limit, active.size)
                active.take(3).forEach { waitFor(it.displayName) }
                waitFor("查看队列 ›")
                capture("parallel")
                click("查看队列 ›")
                waitFor("实时同步队列")
                click("关闭")
                click("暂停")
                waitFor("继续")
                click("继续")
                if (background) scenario.moveToState(Lifecycle.State.CREATED)
                allowUpload.complete(Unit)
            }
            val log = runBlocking {
                withTimeout(if (large) 720_000 else 45_000) { repo.logs.first { it.isNotEmpty() }.single() }
            }
            runBlocking { withTimeout(15_000) { vm.uiState.first { !it.isSyncing } } }
            if (background) scenario.moveToState(Lifecycle.State.RESUMED)
            assertFalse(requestSeen.get())
            assertEquals(successes, log.uploads)
            assertEquals(0, log.localTrash)
            assertEquals(0, log.pendingAuthorization)
            assertEquals(0, fullListings.get())
            assertEquals(count, checked.size)
            assertEquals(added.take(count).map { "$folder/${it.displayName}" }.toSet(), checked.toSet())
            assertTrue(exactLookups.all { it in checked })
            val originals = added.take(count).map { it.displayName }.toSet() - brokenName
            val uploaded = runBlocking { client.listFiles(folder).getOrThrow() }.map { it.name }.filter { "$runId" in it }
            assertEquals(originals, uploaded.toSet())
            val visible = runBlocking { app.mediaRepository.scanAlbumForSync(path).getOrThrow() }
            assertEquals(added.map { it.id }.toSet(), visible.map { it.id }.toSet())
            if (disconnect) {
                assertEquals(SyncRunStatus.FAILED.name, log.status)
                assertEquals(2, failedAttempts.get())
                assertEquals(1, runBlocking { repo.failureCounts.first().getValue(log.id).failed })
                assertTrue(log.message.orEmpty().contains("Broken pipe"))
                assertArrayEquals(image, app.contentResolver.openInputStream(added[0].uri)!!.use { it.readBytes() })
                waitFor("同步部分完成")
                waitFor("截图 · 2026-11-23 23:19:11")
                capture("result")
                click("失败详情")
                waitFor("失败详情 · 1 项")
                click("文件与错误详情 ▾")
                waitFor("Broken pipe")
                capture("expanded")
                click("关闭")
                waitFor("同步记录")
            } else {
                assertEquals(SyncRunStatus.COMPLETED.name, log.status)
                waitFor("立刻同步")
                click("立刻同步")
                waitFor("确认同步")
                assertEquals(3, vm.uiState.value.syncPreview!!.summary.uploads)
                click("查看文件明细")
                waitFor("返回确认")
                click("返回确认")
                click("取消")
                waitFor("立刻同步")
                assertEquals(1, runBlocking { repo.logs.first().size })
                assertFalse(requestSeen.get())
            }
        } finally {
            allowCheck.complete(Unit)
            allowUpload.complete(Unit)
            if (app.activeTransfer != null) {
                instrumentation.runOnMainSync { vm.cancelSync() }
                runBlocking { withTimeout(15_000) { repo.manualSync.state.first { it !is ManualState.Running } } }
            }
            scenario.close()
            added.forEach { check(it.relativePath == path); app.contentResolver.delete(it.uri, null, null) }
            db.close()
        }
    }
}
