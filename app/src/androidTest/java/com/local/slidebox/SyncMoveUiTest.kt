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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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

    @Test fun oneTapMoveKeepsNewScreenshotsOutOfTheTransferAndSystemRequest() = runMove(false)

    @Test fun backgroundMoveShowsOneDisconnectedFileAndOnlyRequestsVerifiedPhotos() = runMove(true)

    private fun runMove(disconnect: Boolean) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("slideboxLocalFixtures") == "true" && Build.VERSION.SDK_INT >= 30)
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
            path, path, null, folder, SyncMode.PHONE_TO_REMOTE_MOVE, enabled = true, lastSyncAt = null,
            options = SyncRuleOptions(name = "截图"))
        val client = RemoteClientFactory().create(SyncAccount("fixture", "测试服务器", SyncProtocol.SMB, "127.0.0.1",
            18710, "Demo", null, "qa", "qa", "/", 1, 1))
        val checked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val exactLookups = java.util.concurrent.CopyOnWriteArrayList<String>()
        val fullListings = AtomicInteger()
        val blockRecheck = AtomicBoolean(true)
        val allowCheck = CompletableDeferred<Unit>()
        val blockRemaining = AtomicBoolean(false)
        val allowRemaining = CompletableDeferred<Unit>()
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
                    if (active == limit) allActive.complete(Unit)
                    withTimeout(120_000) { allowUpload.await() }
                    if (path.endsWith("/$brokenName") && failedAttempts.get() < 2) {
                        failedAttempts.incrementAndGet()
                        input.read()
                        return Result.failure(java.net.SocketException("Broken pipe"))
                    }
                    return client.upload(path, input, size)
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
                if (blockRemaining.get()) withTimeout(60_000) { allowRemaining.await() }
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
                        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
                            vm.onTrashRequestResult(it.resultCode == android.app.Activity.RESULT_OK)
                        }
                        Box(Modifier.fillMaxSize().linearGridBackground().navigationBarsPadding()) {
                            SyncSettingsScreen(vm, vm.uiState.collectAsState().value, active = true, settingsPage = false,
                                onSubpage = {}, onScopedStorageRequest = { pending, respond ->
                                    check(!requestSeen.getAndSet(true))
                                    if (large || managed) launcher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                                    else respond(false)
                                }, accountsOnly = false, photoReadAccess = PhotoReadAccess.FULL,
                                onRequestPermission = {}, onOpenSettings = {}, onOpenScreenshots = {}, onBack = {},
                                shortcutAlbum = null, onShortcutConsumed = {}, onSafety = {})
                        }
                    }
                }
            }
            waitFor("上传并回收")
            capture("start")
            click("上传并回收")
            waitFor("正在准备同步")
            runBlocking { withTimeout(20_000) { while (checked.isEmpty()) kotlinx.coroutines.delay(40) } }
            assertNull(node("同步预览"))
            assertNull(node("核对原图回收"))
            assertNull(vm.uiState.value.syncPreview)
            assertFalse(requestSeen.get())
            repeat(3) { addImage(count + it) }
            capture("checking")
            allowCheck.complete(Unit)
            if (disconnect) {
                runBlocking { withTimeout(25_000) { allActive.await() } }
                assertEquals(limit, peak.get())
                assertNotNull(app.activeTransfer)
                assertEquals(limit, repo.liveTransfer.value?.activeBytes?.size)
                assertNotice("Slidebox · 同步", progress = true)
                capture("parallel")
                if (background) scenario.moveToState(Lifecycle.State.CREATED)
                allowUpload.complete(Unit)
            }
            val uploadedResult = runBlocking {
                withTimeout(if (large) 720_000 else 45_000) {
                    vm.uiState.first { it.lastSyncResult != null || requestSeen.get() }.lastSyncResult
                }
            }
            if (background) {
                assertFalse(requestSeen.get())
                assertNotNull(uploadedResult?.message, uploadedResult?.pendingTrashIntent)
                assertEquals(successes, uploadedResult?.pendingTrashCount)
                assertNull(app.activeTransfer)
                assertNotice("上传失败 1 项 · 待确认回收")
                scenario.moveToState(Lifecycle.State.RESUMED)
            }
            val end = SystemClock.elapsedRealtime() + 15_000
            while (!requestSeen.get() && SystemClock.elapsedRealtime() < end) SystemClock.sleep(80)
            assertTrue(uploadedResult?.message, requestSeen.get())
            val result = runBlocking {
                withTimeout(120_000) { vm.uiState.first { it.lastSyncResult?.pendingTrashIntent == null &&
                    it.lastSyncResult != null } }.lastSyncResult!!
            }
            val expectedStatus = if (disconnect) SyncRunStatus.FAILED else if (managed) SyncRunStatus.COMPLETED else SyncRunStatus.ORIGINALS_KEPT
            val trashed = if (managed) successes else 0
            assertEquals(result.errors.take(2).toString(), expectedStatus, result.status)
            if (disconnect) {
                assertTrue(result.errors.any { it.contains("Broken pipe") })
                assertEquals(1, result.operationResults.failureCount()?.uploads)
                assertEquals(2, failedAttempts.get())
                assertNotice("同步部分完成 · 上传失败 1 项")
                android.util.Log.i("SlideboxMoveTest", "peak=${peak.get()} uploaded=$successes failed=1 trashed=$trashed " +
                    "attempts=${failedAttempts.get()} deferred=${result.deferredPhotos} background=$background")
            } else assertTrue(result.errors.isEmpty())
            assertEquals(successes, result.summary.uploads)
            val log = runBlocking { repo.logs.first().single() }
            assertEquals(expectedStatus.name, log.status)
            assertEquals(successes, log.uploads)
            assertEquals(0, log.pendingAuthorization)
            assertEquals(trashed, log.localTrash)
            assertTrue(log.pendingAuthorizationResolved)
            assertEquals(0, fullListings.get())
            assertEquals(count, checked.size)
            assertEquals(added.take(count).map { "$folder/${it.displayName}" }.toSet(), checked.toSet())
            assertTrue(exactLookups.all { it in checked })
            assertEquals(trashed, result.summary.localTrash)
            val originals = added.take(count).map { it.displayName }.toSet() - brokenName
            val requests = result.operationResults.filter { it.operation.type == SyncOperationType.TRASH_LOCAL &&
                it.status != SyncOperationStatus.SKIPPED }
            assertEquals(originals, requests.map { it.operation.displayName }.toSet())
            val uploaded = runBlocking { client.listFiles(folder).getOrThrow() }.map { it.name }.filter { "$runId" in it }
            assertEquals(originals, uploaded.toSet())
            val visible = runBlocking { app.mediaRepository.scanAlbumForSync(path).getOrThrow() }
            assertEquals(added.filterNot { managed && it.displayName in originals }.map { it.id }.toSet(), visible.map { it.id }.toSet())
            if (disconnect) {
                assertEquals(limit, peak.get())
                assertEquals(1, runBlocking { repo.failureCounts.first().getValue(log.id).failed })
                assertTrue(log.message.orEmpty().contains("Broken pipe"))
                assertArrayEquals(image, app.contentResolver.openInputStream(added[0].uri)!!.use { it.readBytes() })
                assertFalse(runBlocking { client.listFiles(folder).getOrThrow() }.any { it.name == brokenName })
                waitFor("同步部分完成")
                if (!managed) waitFor("已取消回收，$successes 张原图仍在手机上")
                waitFor("截图 · 2026-11-23 23:19:11")
                capture("result")
                if (!large) runBlocking {
                    // Older versions replaced the real summary after Android's trash result.
                    val legacy = "已核验系统回收状态，部分操作未完成"
                    db.syncLogDao().insert(log.copy(message = legacy))
                    withTimeout(5_000) { vm.uiState.first { it.recentLogs.firstOrNull()?.message == legacy } }
                }
                click("完成")
                waitFor("上次同步 · 部分完成")
                capture("banner")
                click("失败详情")
                waitFor("失败详情 · 1 项")
                waitFor("重试 1 张")
                waitFor("截图 · 2026-11-23 23:19:11")
                capture("detail")
                click("文件与错误详情 ▾")
                waitFor("Broken pipe")
                capture("expanded")
                if (managed) {
                    checked.clear()
                    exactLookups.clear()
                    requestSeen.set(false)
                    blockRemaining.set(true)
                    click("重试 1 张")
                    waitFor("取消")
                    assertNull(vm.uiState.value.syncPreview)
                    allowRemaining.complete(Unit)
                    waitFor("同步完成")
                    waitFor("已上传 1 张照片")
                    assertTrue(requestSeen.get())
                    assertEquals(listOf("$folder/$brokenName"), checked.toList())
                    assertEquals(listOf("$folder/$brokenName"), exactLookups.toList())
                    assertEquals(0, fullListings.get())
                    val logs = runBlocking { repo.logs.first() }
                    assertEquals(2, logs.size)
                    assertEquals(1, logs.first().uploads)
                    assertEquals(1, logs.first().localTrash)
                    assertEquals(SyncRunStatus.COMPLETED.name, logs.first().status)
                    assertEquals(log.id, logs.last().id)
                    assertEquals(SyncRunStatus.FAILED.name, logs.last().status)
                    val untouched = runBlocking { app.mediaRepository.scanAlbumForSync(path).getOrThrow() }
                    assertEquals(added.takeLast(3).map { it.id }.toSet(), untouched.map { it.id }.toSet())
                    android.util.Log.i("SlideboxMoveTest", "retryTargets=${checked.size} verified=${exactLookups.size} " +
                        "folderListings=${fullListings.get()} untouched=${untouched.size}")
                    capture("retried")
                    click("完成")
                    waitFor("测试服务器 · 完成")
                    capture("history")
                    click("返回")
                    waitFor("上传并回收")
                    assertNull(node("失败详情"))
                    capture("clean")
                    click("同步记录")
                } else click("关闭")
                waitFor("同步记录")
                capture("logs")
                return
            }
            waitFor(if (managed) "同步完成" else "已上传，原图已保留")
            waitFor("已上传 $count 张照片")
            capture("result")
            click("查看记录")
            waitFor("同步记录")
            capture("logs")
        } finally {
            allowRemaining.complete(Unit)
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
