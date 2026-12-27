package com.local.slidebox

import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.local.slidebox.data.AlbumRepository
import com.local.slidebox.data.MediaTrashState
import com.local.slidebox.data.SortHistoryRepository
import com.local.slidebox.data.db.*
import com.local.slidebox.data.model.MediaOperationResult
import com.local.slidebox.data.model.PhotoItem
import com.local.slidebox.data.screenshots.ScreenshotArchive
import com.local.slidebox.data.screenshots.ScreenshotConfig
import com.local.slidebox.data.screenshots.ScreenshotPolicy
import com.local.slidebox.data.sync.*
import com.local.slidebox.data.sync.remote.*
import com.local.slidebox.data.sync.security.EncryptedCopy
import com.local.slidebox.data.sync.security.PasswordCipher
import com.local.slidebox.util.PermissionHelper
import com.local.slidebox.data.model.PhotoSourceType
import com.local.slidebox.viewmodel.PendingOperationType
import com.local.slidebox.viewmodel.SortViewModel
import com.local.slidebox.viewmodel.SortViewModelFactory
import com.local.slidebox.viewmodel.SyncSettingsViewModel
import com.local.slidebox.viewmodel.SyncSettingsViewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A separate in-memory database, an isolated MediaStore folder and no network or actual API key. */
class BackupFlowTest {
    private val app = ApplicationProvider.getApplicationContext<PhotoSorterApp>()
    private val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
    private val remote = MemoryRemote()
    private val path = "Pictures/SlideboxTest-${UUID.randomUUID()}/"
    private var aiEnabled = true
    private val repo by lazy {
        SyncRepository(app, app.mediaRepository, db.syncAccountDao(), db.syncTargetDao(), db.syncRuleDao(),
            db.syncFileStateDao(), db.syncLogDao(), db.syncTrashDao(),
            remoteClientFactory = object : RemoteClientProvider {
                override fun create(account: SyncAccount): RemoteFileClient = remote
            }, screenshotDao = db.screenshots(), screenshotEnabled = { aiEnabled })
    }
    private val image by lazy {
        val bitmap = Bitmap.createBitmap(32, 26, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.eraseColor(0xFFFF7711.toInt())
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        bitmap.recycle()
        out.toByteArray()
    }
    private val rule = SyncRule("r", "qa", "album:$path", SyncTargetType.ALBUM, "QA", path, path, null, "/qa",
        SyncMode.PHONE_TO_REMOTE_BACKUP, enabled = true, lastSyncAt = null)
    private suspend fun add(name: String): PhotoItem = requireNotNull(app.mediaRepository.insertImage(
        path, name, image.inputStream(), image.size.toLong()).getOrThrow())
    private suspend fun preview(r: SyncRule) =
        repo.previewSelection(listOf(r), emptyMap(), System.currentTimeMillis()).also {
            assertTrue(it.errors.toString(), it.errors.isEmpty())
        }
    private suspend fun run(r: SyncRule) = repo.executeSelection(listOf(r), fingerprint = preview(r).planFingerprint)

    @Before fun setup() {
        Assume.assumeTrue("Full image access is required by album sync", PermissionHelper.hasPhotoReadPermission(app))
        runBlocking {
            db.syncAccountDao().upsert(SyncAccountEntity("qa", "Local mock", "WEBDAV", "https://example.invalid",
                443, null, null, "qa", "", "/qa", 1, 1))
        }
    }

    @After fun cleanup() {
        try {
            if (PermissionHelper.hasPhotoReadPermission(app)) runBlocking {
                app.mediaRepository.scanAlbumForSync(path, path).getOrThrow().forEach {
                    check(it.relativePath?.startsWith(path) == true)
                    app.contentResolver.delete(it.uri, null, null)
                }
            }
        } finally { db.close() }
    }

    @Test fun pausedRuleAcceptsFirstPictureInAnEmptyNestedAlbumAndSurvivesClearing() = runBlocking {
        val folder = path + "同名/旅途/"
        val saved = rule.copy(targetId = "album:$folder", localRelativePath = folder, albumId = folder, enabled = false)
        val library = AlbumRepository(app, flowOf(listOf(saved))).library.first()
        suspend fun destination() = library.merge(app.mediaRepository.refresh().getOrThrow(), forSorting = true)
            .single { it.relativePath == folder }

        val photo = add("QA-photo.png")
        val empty = destination()
        assertTrue(empty.resident)
        assertEquals(0, empty.photoCount)
        assertEquals(MediaOperationResult.Success, app.mediaRepository.movePhotoToAlbum(photo, empty))
        val first = destination()
        assertEquals(1, first.photoCount)
        assertNotNull(first.coverUri)
        val moved = app.mediaRepository.scanAlbumForSync(folder).getOrThrow().single()
        assertEquals(photo.id, moved.id)
        assertEquals("QA-photo.png", moved.displayName)
        assertEquals(1, app.contentResolver.delete(moved.uri, null, null))
        assertEquals(empty, destination())
    }

    @Test fun keptAndArchivedShotsAreSeparatedAndSameFolderIsNotUploadedTwice() = runBlocking {
        val keep = add("Screenshot_01.png")
        val copy = add("Screenshot_02.png")
        val destination = requireNotNull(repo.accountById("qa"))
        var cfg = ScreenshotConfig(enabled = true, accountId = destination.id, remoteDirectory = "/qa")
        val dao = db.screenshots()
        val archive = ScreenshotArchive(
            app, dao, { cfg }, { _, uri -> uri.lastPathSegment == copy.id.toString() },
            client = { remote }, account = repo::accountById
        )
        suspend fun analyze(p: PhotoItem) = archive.process(cfg,
            ScreenshotItem(p.id, p.dateAdded, ScreenshotItem.FAILED), p.size, "image/png").also { dao.save(it) }
        val denied = runCatching { analyze(copy) }.exceptionOrNull()
        assertTrue(denied is IllegalStateException && denied.message?.contains("重新确认") == true)
        assertTrue(remote.files.isEmpty())
        cfg = cfg.copy(confirmedTarget = ScreenshotPolicy.targetKey(destination, cfg.remoteDirectory))
        assertEquals(ScreenshotItem.KEPT, analyze(keep).status)
        assertTrue(remote.files.isEmpty())
        val copied = analyze(copy)
        assertEquals(if (Build.VERSION.SDK_INT >= 30) ScreenshotItem.PENDING else ScreenshotItem.COPIED, copied.status)
        assertArrayEquals(image, remote.files.getValue(copied.path))
        val selected = rule.copy(options = SyncRuleOptions(aiOnly = true))
        val same = preview(selected)
        assertEquals(0, same.summary.uploads)
        assertEquals(2, same.skippedFiles.size)
        assertEquals(if (Build.VERSION.SDK_INT >= 30) 1 else 0, same.screenshotsToReview)
        assertTrue(same.skippedFiles.any { it.reason == "AI 判定保留在相册" })
        val other = selected.copy(remotePath = "/second")
        val only = preview(other).operations.single { it.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE }
        assertEquals(copy.displayName, only.sourcePath)
        aiEnabled = false
        assertEquals(0, preview(other).summary.uploads)
        assertEquals(1, remote.files.size)
        remote.files[copied.path] = image.copyOf().apply { this[0] = 0 }
        if (copied.status == ScreenshotItem.PENDING) {
            assertTrue(runCatching { archive.requestTrash(copied) }.exceptionOrNull()?.message?.contains("原图已变化") == true)
        }
        assertEquals(2, app.mediaRepository.scanAlbumForSync(path).getOrThrow().size)
    }

    @Test fun nestedAlbumDownloadIsFoundOnTheSecondPassAndNeverExpandsAnUploadSource() = runBlocking {
        remote.files["/qa/photo.png"] = image
        val target = rule.copy(mode = SyncMode.REMOTE_TO_PHONE_BACKUP, options = SyncRuleOptions(archive = ArchiveMode.TYPE))
        db.syncRuleDao().upsert(target.toEntity())
        val first = run(target)
        assertEquals(first.message, SyncRunStatus.COMPLETED, first.status)
        val local = app.mediaRepository.scanAlbumForSync(path, path).getOrThrow().single()
        assertEquals("${path}PNG/", local.relativePath)
        assertEquals("photo.png", local.displayName)
        assertArrayEquals(image, app.contentResolver.openInputStream(local.uri)!!.use { it.readBytes() })
        assertTrue(app.mediaRepository.scanAlbumForSync(path).getOrThrow().isEmpty())
        val again = preview(target)
        assertEquals(0, again.summary.downloads)
        assertEquals(1, again.skippedFiles.size)
        assertEquals(0, again.summary.localTrash)
    }

    @Test fun inboundReplacementKeepsBothPhotosUntilAndroidApprovesTheExactDestination() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 30)
        val existing = add("photo.png")
        val source = image + byteArrayOf(1, 2, 3)
        remote.files["/qa/photo.png"] = source
        val target = rule.copy(mode = SyncMode.REMOTE_TO_PHONE_BACKUP, conflictPolicy = SyncConflictPolicy.PREFER_REMOTE)
        db.syncRuleDao().upsert(target.toEntity())
        val check = preview(target)
        assertTrue(check.requiresReview)
        assertEquals(1, check.conflictItems.size)
        val copy = check.operations.single { it.type == SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL }
        val trash = check.operations.single { it.type == SyncOperationType.TRASH_LOCAL }
        assertEquals("photo.png", copy.replacedAlbumKey)
        assertNotEquals(copy.destinationPath, trash.sourcePath)
        assertEquals(setOf(copy.id), trash.prerequisiteOperationIds)
        assertEquals(0, check.summary.remoteTrash)
        val result = repo.executeSelection(listOf(target), approval = check.deletionGuard.approval(),
            fingerprint = check.planFingerprint)
        assertNotNull(result.message, result.pendingTrashIntent)
        assertEquals(1, result.pendingTrashCount)
        val photos = app.mediaRepository.scanAlbumForSync(path).getOrThrow()
        assertEquals(2, photos.size)
        val replacement = photos.single { it.id != existing.id }
        assertArrayEquals(image, app.contentResolver.openInputStream(existing.uri)!!.use { it.readBytes() })
        assertArrayEquals(source, app.contentResolver.openInputStream(replacement.uri)!!.use { it.readBytes() })
        // Never launch the system confirmation from this test. Rejecting it must keep the original.
        repo.resolvePendingMediaTrash(setOf(trash.id), false)
        assertEquals(2, app.mediaRepository.scanAlbumForSync(path).getOrThrow().size)
        assertArrayEquals(source, remote.files["/qa/photo.png"])
    }

    @Test fun onlySelectedIdenticalRemotePhotosCanEnterTheMovePlan() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 30)
        val target = rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE)
        db.syncRuleDao().upsert(target.toEntity())
        val same = add("same.png")
        val conflict = add("conflict.png")
        add("outside.png")
        fun bytes(item: PhotoItem) = requireNotNull(app.contentResolver.openInputStream(item.uri)).use { it.readBytes() }
        remote.files["/qa/same.png"] = bytes(same)
        remote.files["/qa/conflict.png"] = bytes(conflict).apply { this[0] = (this[0].toInt() xor 1).toByte() }
        val chosen = ReviewedAlbum(listOf(same, conflict).associate { it.displayName to it.id }, selectedOnly = true)
        val preview = repo.previewSelection(listOf(target), emptyMap(), 100L, mapOf(target.id to chosen))
        assertTrue(preview.errors.toString(), preview.errors.isEmpty())
        assertEquals(0, preview.summary.uploads)
        assertEquals("same.png", preview.operations.single { it.type == SyncOperationType.TRASH_LOCAL }.sourcePath)
        assertEquals("conflict.png", preview.conflictItems.single().displayName)
        assertEquals(2, remote.files.size)
        assertEquals(3, app.mediaRepository.scanAlbumForSync(path).getOrThrow().size)
    }

    @Test fun takingScreenshotsWhileReviewingAMoveDoesNotExtendOrCancelIt() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@runBlocking
        val target = rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE)
        db.syncRuleDao().upsert(target.toEntity())
        val selected = listOf(add("Screenshot_1.png"), add("Screenshot_2.png"))
        val store = ViewModelStore()
        try {
            withContext(Dispatchers.Main) {
                val factory = SyncSettingsViewModelFactory(repo, app.mediaRepository, app.albumRepository)
                val vm = ViewModelProvider(store, factory)[SyncSettingsViewModel::class.java]
                repo.manualSync.start(ManualRequest(listOf(target), System.currentTimeMillis()))
                val check = withTimeout(10_000) { vm.uiState.first { it.syncPreview != null } }.syncPreview!!
                assertEquals(2, check.summary.uploads)
                assertEquals(2, check.summary.localTrash)
                assertTrue(remote.files.isEmpty())
                repeat(3) { add("Screenshot_review_$it.png") }
                vm.syncSelectedTarget(check.deletionGuard.approval())
                val result = withTimeout(15_000) { vm.uiState.first { it.lastSyncResult != null } }.lastSyncResult!!
                assertEquals(result.message, 2, result.summary.uploads)
                assertEquals(3, result.deferredPhotos)
                assertEquals(result.message, selected.map { "/qa/${it.displayName}" }.toSet(), remote.files.keys)
                assertEquals(2, result.pendingTrashCount)
                assertNotNull(result.pendingTrashIntent)
                val pending = result.operationResults.filter { it.status == SyncOperationStatus.PENDING_AUTHORIZATION }
                assertEquals(selected.map { it.displayName }.toSet(), pending.map { it.operation.displayName }.toSet())
                // No system confirmation is granted here.
                vm.onTrashRequestResult(false)
                val returned = withTimeout(10_000) { vm.uiState.first {
                    !it.verifyingTrash && it.lastSyncResult?.pendingTrashCount == 0
                } }.lastSyncResult!!
                assertEquals(returned.errors.toString(), SyncRunStatus.ORIGINALS_KEPT, returned.status)
                assertNull(returned.retryPlan)
                val log = repo.logs.first().single()
                assertEquals(SyncRunStatus.ORIGINALS_KEPT.name, log.status)
                assertEquals(0, log.pendingAuthorization)
                assertEquals(0, log.localTrash)
                assertEquals(2, repo.logDetailsFor(log.id).count { it.status == SyncOperationStatus.CANCELLED.name })
                assertEquals(5, app.mediaRepository.scanAlbumForSync(path).getOrThrow().size)
                Unit
            }
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
        }
    }

    @Test fun aMediaQueryDistinguishesTrashedAndRetainedPhotosInTheSameAlbum() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 30)
        if (Build.VERSION.SDK_INT < 30) return@runBlocking
        val media = app.mediaRepository
        val keep = add("keep.png")
        val other = add("other.png")
        val move = add("move.png")
        val selected = listOf(move.uri, keep.uri)
        assertEquals(selected.associateWith { MediaTrashState.VISIBLE }, media.knownTrashStates(selected))
        check(move.relativePath == path)
        try {
            val trash = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }
            assertEquals(1, app.contentResolver.update(move.uri, trash, null, null))
            val states = media.knownTrashStates(selected)
            assertEquals(mapOf(move.uri to MediaTrashState.TRASHED, keep.uri to MediaTrashState.VISIBLE), states)
            assertFalse(states.containsKey(other.uri))
        } finally {
            val restore = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 0) }
            if (media.queryTrashState(move.uri).getOrNull() == MediaTrashState.TRASHED) {
                assertEquals(1, app.contentResolver.update(move.uri, restore, null, null))
            }
        }
    }

    @Test fun onlyVerifiedTrashedPhotosAreCountedOnceAndUnverifiedOnesStayResumable() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@runBlocking
        val target = rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE)
        db.syncRuleDao().upsert(target.toEntity())
        val original = add("confirmed.png")
        val check = preview(target)
        val pending = repo.executeSelection(listOf(target), approval = check.deletionGuard.approval(),
            fingerprint = check.planFingerprint, reviewedAlbums = check.reviewedAlbums)
        val id = pending.pendingTrashRequests.single().operationIds.single()
        val logId = requireNotNull(repo.authorizationLogId(pending))
        val unresolved = SyncTrashPermissionResultHandler.applyResolution(pending,
            SyncMediaTrashResolution(unresolvedOperationMessages = mapOf(id to "媒体库暂时不可读"))).result
        assertNull(unresolved.pendingTrashIntent)
        assertEquals(1, unresolved.pendingTrashCount)
        repo.updateAuthorizationLog(logId, unresolved)
        assertEquals(1, repo.logs.first().single().pendingAuthorization)
        assertEquals(1, repo.resumePendingMediaTrashAuthorization(logId).pendingTrashCount)
        try {
            check(original.relativePath == path)
            val trash = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }
            assertEquals(1, app.contentResolver.update(original.uri, trash, null, null))
            val verified = repo.resolvePendingMediaTrash(setOf(id), granted = true)
            val done = SyncTrashPermissionResultHandler.applyResolution(pending, verified).result
            assertEquals(done.errors.toString(), SyncRunStatus.COMPLETED, done.status)
            assertEquals(1, done.summary.uploads)
            assertEquals(1, done.summary.localTrash)
            repeat(2) { repo.updateAuthorizationLog(logId, done) }
            val log = repo.logs.first().single()
            assertTrue(log.pendingAuthorizationResolved)
            assertEquals(0, log.pendingAuthorization)
            assertEquals(1, log.localTrash)
            assertEquals(SyncRunStatus.COMPLETED.name, log.status)
            assertEquals(SyncOperationStatus.SUCCESS.name, repo.logDetailsFor(logId).single { it.operationId == id }.status)
        } finally {
            val restore = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 0) }
            if (app.mediaRepository.queryTrashState(original.uri).getOrNull() == MediaTrashState.TRASHED) {
                assertEquals(1, app.contentResolver.update(original.uri, restore, null, null))
            }
        }
    }

    @Test fun replacedPhotoCannotInheritOldApprovalEvenWithTheSameNameAndBytes() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@runBlocking
        val target = rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE)
        db.syncRuleDao().upsert(target.toEntity())
        val original = add("original.png")
        add("untouched.png")
        val check = preview(target)
        assertEquals(1, app.contentResolver.delete(original.uri, null, null))
        val replacement = add(original.displayName)
        assertNotEquals(original.id, replacement.id)
        val result = repo.executeSelection(listOf(target), approval = check.deletionGuard.approval(),
            fingerprint = check.planFingerprint, reviewedAlbums = check.reviewedAlbums)
        assertEquals(SyncRunStatus.FAILED, result.status)
        assertEquals(setOf(target.id), result.recheckRuleIds)
        assertEquals(SyncPlanSummary(), result.summary)
        assertNull(result.pendingTrashIntent)
        assertTrue(remote.files.isEmpty())
        val log = repo.logs.first().single()
        assertTrue(log.message.orEmpty().contains("被替换"))
        assertEquals(0, log.uploads + log.localTrash + log.pendingAuthorization)
        assertEquals(2, app.mediaRepository.scanAlbumForSync(path).getOrThrow().size)
    }

    @Test fun changedDestinationBlocksTheWholeBatchAndRecheckRequiresNewConsent() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@runBlocking
        val target = rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE)
        db.syncRuleDao().upsert(target.toEntity())
        add("photo.png")
        val store = ViewModelStore()
        try {
            withContext(Dispatchers.Main) {
                val factory = SyncSettingsViewModelFactory(repo, app.mediaRepository, app.albumRepository)
                val vm = ViewModelProvider(store, factory)[SyncSettingsViewModel::class.java]
                repo.manualSync.start(ManualRequest(listOf(target), System.currentTimeMillis()))
                val state = withTimeout(10_000) { vm.uiState.first { it.syncPreview != null && it.rules.isNotEmpty() } }
                val collision = byteArrayOf(1, 2, 3, 4)
                remote.files["/qa/photo.png"] = collision
                vm.syncSelectedTarget(state.syncPreview!!.deletionGuard.approval())
                val result = withTimeout(15_000) { vm.uiState.first { it.lastSyncResult != null } }.lastSyncResult!!
                assertEquals(setOf(target.id), result.recheckRuleIds)
                assertEquals(SyncPlanSummary(), result.summary)
                assertEquals(0, repo.logs.first().single().uploads)
                assertNull(result.pendingTrashIntent)
                vm.clearSyncResult()
                repo.manualSync.start(ManualRequest(listOf(target), System.currentTimeMillis()))
                val updated = withTimeout(10_000) { vm.uiState.first { it.syncPreview != null } }
                assertTrue(updated.syncPreview!!.conflictItems.isNotEmpty())
                assertNull(updated.lastSyncResult)
                assertEquals(1, remote.files.size)
                assertArrayEquals(collision, remote.files["/qa/photo.png"])
                assertEquals(1, app.mediaRepository.scanAlbumForSync(path).getOrThrow().size)
            }
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
        }
    }

    @Test fun newPhotosDuringBackupAreDeferredUntilNextPreview() = runBlocking {
        db.syncRuleDao().upsert(rule.toEntity())
        add("first.png")
        val check = preview(rule)
        add("second.png")
        val result = repo.executeSelection(listOf(rule), fingerprint = check.planFingerprint,
            reviewedAlbums = check.reviewedAlbums)
        assertEquals(SyncRunStatus.COMPLETED, result.status)
        assertEquals(1, result.summary.uploads)
        assertEquals(1, result.deferredPhotos)
        assertNull(result.pendingTrashIntent)
        assertEquals(setOf("/qa/first.png"), remote.files.keys)
        val refreshed = db.syncRuleDao().getRuleById(rule.id)!!.toModel()
        val upload = preview(refreshed).operations.single { it.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE }
        assertEquals("second.png", upload.sourcePath)
    }

    private suspend fun runWithDisconnect(target: SyncRule, name: String): SyncRunResult {
        db.syncRuleDao().upsert(target.toEntity())
        remote.disconnect = "/qa/$name"
        val check = preview(target)
        return repo.executeSelection(listOf(target), approval = check.deletionGuard.approval(),
            fingerprint = check.planFingerprint, reviewedAlbums = check.reviewedAlbums)
    }

    @Test fun aSingleReconnectReopensTheOriginalStreamAndCommitsOnlyOneCopy() = runBlocking {
        add("first.png")
        val result = runWithDisconnect(rule, "first.png")
        assertEquals(result.errors.toString(), SyncRunStatus.COMPLETED, result.status)
        assertEquals(2, remote.attempts)
        assertEquals(1, result.summary.uploads)
        assertArrayEquals(image, remote.files.getValue("/qa/first.png"))
        assertEquals(1, result.operationResults.count { it.operation.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE })
        assertEquals(0, preview(rule).summary.uploads)
    }

    @Test fun ambiguousMoveCannotReplayTheUploadOrAuthorizeLocalTrash() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        val original = add("ack.png")
        remote.loseReply = true
        val result = runWithDisconnect(rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE), "ack.png")
        assertEquals(SyncRunStatus.FAILED, result.status)
        assertEquals(1, remote.attempts)
        assertEquals(0, result.summary.uploads)
        assertEquals(0, result.summary.localTrash)
        assertTrue(result.errors.any { "Broken pipe" in it })
        assertNull(result.pendingTrashIntent)
        assertArrayEquals(image, remote.files.getValue("/qa/ack.png"))
        assertEquals(original.id, app.mediaRepository.scanAlbumForSync(path).getOrThrow().single().id)
    }

    @Test fun failedDestinationLookupNeverAuthorizesASecondUpload() = runBlocking {
        add("uncertain.png")
        remote.statError = true
        val result = runWithDisconnect(rule, "uncertain.png")
        assertEquals(SyncRunStatus.FAILED, result.status)
        assertEquals(1, remote.attempts)
        assertTrue(remote.files.isEmpty())
        assertTrue(result.errors.any { "Broken pipe" in it })
    }

    @Test fun doNotReopenAnOriginalRenamedDuringReconnection() = runBlocking {
        val photo = add("rename.png")
        remote.beforeDisconnect = {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "changed.png")
            }
            assertEquals(1, app.contentResolver.update(photo.uri, values, null, null))
        }
        val result = runWithDisconnect(rule, "rename.png")
        assertEquals(SyncRunStatus.FAILED, result.status)
        assertEquals(1, remote.attempts)
        assertTrue(remote.files.isEmpty())
        assertEquals("changed.png", app.mediaRepository.scanAlbumForSync(path).getOrThrow().single().displayName)
    }

    @Test fun cancelAfterDisconnectDoesNotStartAnotherAttempt() = runBlocking {
        add("cancel.png")
        remote.beforeDisconnect = { repo.cancelCurrentSync() }
        val result = runWithDisconnect(rule, "cancel.png")
        assertEquals(1, remote.attempts)
        assertEquals(0, result.summary.uploads)
        assertNull(result.pendingTrashIntent)
        assertTrue(remote.files.isEmpty())
    }

    @Test fun resumingAMoveRetainsTheEarlierUploadFailureAndAllCounts() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        val target = rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE)
        db.syncRuleDao().upsert(target.toEntity())
        add("first.png")
        val retained = add("retained.png")
        remote.fail = "/qa/retained.png"
        val check = preview(target)
        val first = repo.executeSelection(listOf(target), approval = check.deletionGuard.approval(),
            fingerprint = check.planFingerprint, reviewedAlbums = check.reviewedAlbums)
        val id = requireNotNull(first.logId)
        assertEquals(1, first.pendingTrashCount)
        val resumed = repo.resumePendingMediaTrashAuthorization(id)
        assertEquals(id, resumed.logId)
        assertEquals(1, resumed.summary.uploads)
        assertEquals(1, resumed.pendingTrashCount)
        assertEquals(1, resumed.operationResults.failureCount()?.uploads)
        val held = resumed.pendingTrashRequests.single().operationIds
        val answer = SyncTrashPermissionResultHandler.applyResolution(resumed,
            SyncMediaTrashResolution(keptOperationIds = held)).result
        repo.updateAuthorizationLog(id, answer)
        assertEquals(SyncRunStatus.FAILED, answer.status)
        assertTrue(answer.message.orEmpty().contains("上传失败 1 项"))
        assertEquals(1, repo.failureCounts.first().getValue(id).uploads)
        val log = repo.logs.first().single()
        assertEquals(1, log.uploads)
        assertEquals(0, log.localTrash)
        assertTrue(log.pendingAuthorizationResolved)
        assertTrue(app.mediaRepository.scanAlbumForSync(path).getOrThrow().any { it.id == retained.id })
    }

    @Test fun manualMovesUseOneTargetCheckAndOnlyRetryTheFailedUpload() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 30)
        val target = rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE)
        db.syncRuleDao().upsert(target.toEntity())
        val failed = add("only.png")
        remote.fail = "/qa/only.png"
        val first = repo.runManual(ManualRequest(listOf(target), 100L, moveRuleId = target.id)) as ManualState.Finished
        assertEquals(SyncRunStatus.FAILED, first.result.status)
        assertEquals(listOf(listOf("/qa/only.png")), remote.batches)
        assertNull(first.result.pendingTrashIntent)
        add("added.png")
        remote.fail = null
        val retry = ManualRequest(listOf(target), 101L, moveRuleId = target.id, failedUploadLogId = first.result.logId!!)
        val result = (repo.runManual(retry) as ManualState.Finished).result
        assertEquals(1, result.summary.uploads)
        assertEquals(1, result.pendingTrashCount)
        assertEquals(setOf("/qa/only.png"), remote.files.keys)
        assertEquals(listOf(listOf("/qa/only.png"), listOf("/qa/only.png")), remote.batches)
        assertEquals(failed.displayName, result.operationResults.single {
            it.operation.type == SyncOperationType.TRASH_LOCAL }.operation.displayName)
        repo.resolvePendingMediaTrash(result.pendingTrashRequests.single().operationIds, false)
        Unit
    }

    @Test fun scopedRetryStopsOnChangedTargetOrChangedOriginalWithoutFallingBackToFullAlbum() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 30)
        val target = rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE)
        db.syncRuleDao().upsert(target.toEntity())
        val failed = add("failed.png")
        remote.fail = "/qa/failed.png"
        val request = ManualRequest(listOf(target), 100L, moveRuleId = target.id)
        val first = repo.runManual(request) as ManualState.Finished
        val retry = request.copy(failedUploadLogId = first.result.logId!!)
        remote.fail = null
        add("unrelated.png")
        suspend fun rejected() {
            val result = (repo.runManual(retry) as ManualState.Finished).result
            assertEquals(SyncRunStatus.FAILED, result.status)
            assertNull(result.pendingTrashIntent)
            assertEquals(0, result.summary.uploads)
            assertTrue(result.recheckRuleIds.isEmpty())
            assertFalse(remote.files.containsKey("/qa/unrelated.png"))
        }
        remote.files["/qa/failed.png"] = image
        rejected()
        assertEquals(setOf("/qa/failed.png"), remote.files.keys)
        remote.files.clear()
        val updated = target.copy(remotePath = "/changed")
        db.syncRuleDao().upsert(updated.toEntity())
        val changed = (repo.runManual(retry.copy(rules = listOf(updated))) as ManualState.Finished).result
        assertEquals(SyncRunStatus.FAILED, changed.status)
        assertNull(changed.pendingTrashIntent)
        db.syncRuleDao().upsert(target.toEntity())
        assertEquals(1, app.contentResolver.delete(failed.uri, null, null))
        rejected()
        assertTrue(remote.files.isEmpty())
    }

    @Test fun manualMoveCannotSilentlyOverwriteAndARegularCopyWaitsForConfirmation() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 30)
        val target = rule.copy(mode = SyncMode.PHONE_TO_REMOTE_MOVE, conflictPolicy = SyncConflictPolicy.PREFER_LOCAL)
        db.syncRuleDao().upsert(target.toEntity())
        add("conflict.png")
        val existing = byteArrayOf(1, 3, 5)
        remote.files["/qa/conflict.png"] = existing
        val outcome = repo.runManual(ManualRequest(listOf(target), 100L, moveRuleId = target.id))
        assertTrue(outcome is ManualState.Review)
        assertArrayEquals(existing, remote.files["/qa/conflict.png"])
        assertTrue(repo.logs.first().isEmpty())
        remote.files.clear()
        remote.batches.clear()
        db.syncRuleDao().upsert(rule.toEntity())
        val review = repo.runManual(ManualRequest(listOf(rule), 101L)) as ManualState.Review
        assertTrue(remote.files.isEmpty())
        assertTrue(repo.logs.first().isEmpty())
        val copied = repo.runManual(review.request.copy(confirmed = review.preview)) as ManualState.Finished
        assertEquals(1, copied.result.summary.uploads)
        assertEquals(0, copied.result.summary.localTrash)
        assertNull(copied.result.pendingTrashIntent)
        assertEquals(listOf(listOf("/qa/conflict.png")), remote.batches)
    }

    @Test fun unreachableAccountFailsBeforeTransferAndPersistsARecheckableLog() = runBlocking {
        db.syncRuleDao().upsert(rule.toEntity())
        add("offline.png")
        remote.offline = true
        withContext(Dispatchers.Main) {
            repo.manualSync.start(ManualRequest(listOf(rule), System.currentTimeMillis()))
            val response = withTimeout(20_000) { repo.manualSync.state.first { it is ManualState.Finished } }
            val result = (response as ManualState.Finished).result
            assertEquals(SyncRunStatus.FAILED, result.status)
            assertEquals(setOf(rule.id), result.recheckRuleIds)
            assertTrue(result.message.orEmpty().startsWith("同步未开始"))
            assertTrue(result.errors.toString(), result.errors.any { it.contains("Connection refused") })
            assertEquals(SyncPlanSummary(), result.summary)
            assertTrue(remote.files.isEmpty())
            val log = repo.logs.first().single()
            assertEquals(result.logId, log.id)
            assertEquals("未开始", log.failureTitle())
            assertTrue(log.message.orEmpty().contains("Connection refused"))
            repo.manualSync.dismiss()
        }
    }

    @Test fun failedCopyKeepsCompletedCheckpointsAndRetryCopiesOnlyChangedFiles() = runBlocking {
        add("a.png")
        add("b.png")
        db.syncRuleDao().upsert(rule.toEntity())
        remote.fail = "/qa/b.png"
        val first = run(rule)
        assertEquals(SyncRunStatus.FAILED, first.status)
        assertEquals(setOf("/qa/a.png"), remote.files.keys)
        assertNull(db.syncRuleDao().getRuleById("r")!!.lastSyncAt)
        remote.fail = null
        val again = preview(rule)
        assertEquals(1, again.summary.uploads)
        assertEquals(1, again.skippedFiles.size)
        assertEquals(0, again.conflictItems.size)
        val retry = requireNotNull(first.retryPlan)
        assertFalse(retry.needsFreshPreview(listOf(rule)))
        val retried = repo.executeRetryPlan(retry)
        assertEquals(retried.message, SyncRunStatus.COMPLETED, retried.status)
        assertEquals(0, preview(rule).summary.uploads)
        assertEquals(2, remote.files.size)
        remote.stamp++
        assertEquals(2, preview(rule).conflictItems.size)
    }

    @Test fun encryptedBackupAndStaleEditsNeverSendAPlainCopy() = runBlocking {
        add("a.png")
        val key = EncryptedCopy.generateKey()
        val secured = rule.copy(options = SyncRuleOptions(encryptionKey = PasswordCipher().encrypt(key)))
        db.syncRuleDao().upsert(secured.toEntity())
        val stale = repo.executeSelection(listOf(rule))
        assertEquals(SyncRunStatus.FAILED, stale.status)
        assertTrue(remote.files.isEmpty())
        val first = run(secured)
        assertEquals(first.message, SyncRunStatus.COMPLETED, first.status)
        val ciphertext = remote.files.getValue("/qa/a.png.sbx")
        assertEquals(image.size + EncryptedCopy.OVERHEAD, ciphertext.size)
        val plain = ByteArrayOutputStream()
        EncryptedCopy.restore(ciphertext.inputStream(), plain, key)
        assertArrayEquals(image, plain.toByteArray())
        assertEquals(0, preview(secured).summary.uploads)
        assertEquals(1, remote.files.size)
    }

    @Test fun rejectedBatchTrashKeepsBothPhotosAndHistoryChangesOnlyAfterApproval() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@runBlocking
        val pictures = listOf(add("first.png"), add("second.png"))
        val media = app.mediaRepository
        val history = SortHistoryRepository(db.sortActionDao())
        val store = ViewModelStore()
        media.invalidateAlbums()
        try {
            withContext(Dispatchers.Main) {
                val factory = SortViewModelFactory(media, app.albumRepository, history, PhotoSourceType.ALBUM, path)
                val model = ViewModelProvider(store, factory)[SortViewModel::class.java]
                val ready = withTimeout(10_000) { model.uiState.first { !it.isLoading } }
                assertEquals(2, ready.photos.size)
                repeat(2) { model.deleteCurrentPhoto() }
                suspend fun requestTrash() {
                    model.confirmPendingActions()
                    val state = withTimeout(10_000) { model.uiState.first { it.pendingPermissionRequest != null || it.error != null } }
                    assertEquals(state.error, PendingOperationType.BATCH_TRASH, state.pendingPermissionRequest?.type)
                }
                requestTrash()
                model.onScopedStorageResult(false)
                assertEquals(2, model.uiState.value.queuedDeleteCount)
                assertTrue(history.recentActions().first().isEmpty())
                for (photo in pictures) {
                    assertTrue(media.deleteLegacyPhoto(photo) is MediaOperationResult.Failed)
                    assertEquals(MediaTrashState.VISIBLE, media.queryTrashState(photo.uri).getOrThrow())
                }
                requestTrash()
                // Simulate the system result only on the two test-owned rows. Never approve arbitrary dialogs.
                withContext(Dispatchers.IO) {
                    val trash = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }
                    pictures.forEach { photo ->
                        assertEquals(1, app.contentResolver.update(photo.uri, trash, null, null))
                        assertEquals(MediaTrashState.TRASHED, media.queryTrashState(photo.uri).getOrThrow())
                    }
                }
                model.onScopedStorageResult(true)
                val finished = withTimeout(10_000) { model.uiState.first { !it.isApplying } }
                assertEquals(2, finished.appliedCount)
                assertTrue(finished.queuedActions.isEmpty())
                assertEquals(pictures.map { it.id }.toSet(), history.recentActions().first().map { it.photoId }.toSet())
                for (photo in pictures) assertEquals(MediaTrashState.TRASHED, media.queryTrashState(photo.uri).getOrThrow())
            }
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
            val restore = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 0) }
            pictures.forEach { photo ->
                if (media.queryTrashState(photo.uri).getOrNull() == MediaTrashState.TRASHED) {
                    assertEquals(1, app.contentResolver.update(photo.uri, restore, null, null))
                }
            }
        }
        for (photo in pictures) {
            assertEquals(MediaTrashState.VISIBLE, media.queryTrashState(photo.uri).getOrThrow())
            assertArrayEquals(image, app.contentResolver.openInputStream(photo.uri)!!.use { it.readBytes() })
        }
    }

    @Test fun sortingCrossesThePageBoundaryWithoutLosingQueuedItemsOrMixingSources() = runBlocking {
        val expected = (1..253).map { add("page_$it.png").id }.reversed()
        app.mediaRepository.invalidateAlbums()
        val store = ViewModelStore()
        try {
            withContext(Dispatchers.Main) {
                val factory = SortViewModelFactory(app.mediaRepository, app.albumRepository, app.sortHistoryRepository,
                    PhotoSourceType.UNCATEGORIZED, null)
                val model = ViewModelProvider(store, factory)[SortViewModel::class.java]
                model.selectSource(PhotoSourceType.ALL)
                model.selectSource(PhotoSourceType.ALBUM, path)
                val first = withTimeout(10_000) { model.uiState.first { !it.isLoading } }
                assertNull(first.error)
                assertEquals(path, first.selectedAlbumId)
                assertEquals(253, first.totalCount)
                assertEquals(expected.take(250), first.photos.map { it.id })
                // Only stage actions. No device operation or permission request is issued.
                repeat(242) { model.deleteCurrentPhoto() }
                model.undoLastQueuedAction()
                val paged = withTimeout(10_000) { model.uiState.first { !it.isLoading } }
                assertNull(paged.error)
                assertEquals(expected.take(241), paged.queuedActions.map { it.photo.id })
                assertEquals(expected.drop(241), paged.photos.map { it.id })
                assertEquals(253, paged.totalCount)
                model.selectSource(PhotoSourceType.RECENT)
                val recent = withTimeout(10_000) { model.uiState.first { !it.isLoading } }
                assertEquals(250, recent.photos.size)
                assertTrue(recent.queuedActions.isEmpty())
            }
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
        }
    }

    internal class MemoryRemote : RemoteFileClient {
        val files = ConcurrentHashMap<String, ByteArray>()
        var stamp = 1_700_000_000_000L
        var fail: String? = null
        var disconnect: String? = null
        var beforeDisconnect: (() -> Unit)? = null
        var loseReply = false
        var statError = false
        var offline = false
        var attempts = 0
        val batches = mutableListOf<List<String>>()
        override suspend fun fileEntries(paths: List<String>): Result<List<RemoteFileEntry>> {
            batches += paths
            return super.fileEntries(paths)
        }
        override suspend fun fileEntry(path: String): Result<RemoteFileEntry?> =
            if (statError && path == disconnect && attempts > 0)
                Result.failure(java.io.IOException("Lookup unavailable"))
            else super.fileEntry(path)
        override suspend fun testConnection() = Result.success(Unit)
        override suspend fun listFiles(path: String): Result<List<RemoteFileEntry>> =
            if (offline) Result.failure(java.net.ConnectException("Connection refused")) else Result.success(
            files.entries.filter { it.key.substringBeforeLast('/') == path }.map { (k, bytes) ->
                RemoteFileEntry(k, k.substringAfterLast('/'), false, bytes.size.toLong(), stamp)
            })
        override suspend fun upload(path: String, input: InputStream, size: Long) = runCatching {
            check(path != fail) { "Simulated connection loss" }
            if (path == disconnect && ++attempts == 1 && !loseReply) {
                input.read()
                beforeDisconnect?.invoke()
                throw java.net.SocketException("Broken pipe")
            }
            val bytes = input.readBytes()
            check(bytes.size.toLong() == size)
            check(files.putIfAbsent(path, bytes) == null)
            if (path == disconnect && loseReply) throw java.net.SocketException("Broken pipe")
        }
        override suspend fun download(path: String): Result<InputStream> = runCatching { files.getValue(path).inputStream() }
        override suspend fun ensureDirectory(path: String) = Result.success(Unit)
        override suspend fun moveToTrash(path: String): Result<Unit> = error("Forbidden source deletion")
        override suspend fun delete(path: String) = runCatching {
            check(path.substringAfterLast('/').startsWith(".slidebox_probe_"))
            check(files.remove(path) != null)
        }
    }
}
