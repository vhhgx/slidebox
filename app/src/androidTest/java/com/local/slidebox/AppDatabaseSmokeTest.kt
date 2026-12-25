package com.local.slidebox

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.local.slidebox.data.db.AppDatabase
import com.local.slidebox.data.db.SyncAccountEntity
import com.local.slidebox.data.db.SyncLogDetailEntity
import com.local.slidebox.data.db.SyncLogEntity
import com.local.slidebox.data.db.SyncRuleEntity
import com.local.slidebox.data.db.SyncTargetEntity
import com.local.slidebox.data.db.SyncTrashRecordEntity
import com.local.slidebox.data.sync.SyncConflictPolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseSmokeTest {
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun currentSchemaSupportsSyncConfigurationAndConflictPolicy() = runBlocking {
        val account = SyncAccountEntity(
            id = "account-1",
            name = "测试 SMB",
            protocol = "SMB",
            host = "192.0.2.10",
            port = 445,
            share = "photos",
            domain = null,
            username = "user",
            encryptedPassword = "encrypted",
            defaultRemoteRoot = "/slidebox",
            createdAt = 1L,
            updatedAt = 1L
        )
        val target = SyncTargetEntity(
            id = "target-1",
            type = "ALBUM",
            name = "相机",
            albumId = "album-1",
            relativePath = "DCIM/Camera/",
            treeUri = null,
            createdAt = 1L
        )
        val rule = SyncRuleEntity(
            id = "rule-1",
            accountId = account.id,
            targetId = target.id,
            targetType = target.type,
            targetName = target.name,
            albumId = target.albumId,
            localRelativePath = target.relativePath,
            localTreeUri = target.treeUri,
            remotePath = "/slidebox/camera",
            mode = "TWO_WAY",
            conflictPolicy = SyncConflictPolicy.PREFER_LOCAL.name,
            enabled = true,
            lastSyncAt = null
        )

        database.syncAccountDao().upsert(account)
        database.syncTargetDao().upsert(target)
        database.syncRuleDao().upsert(rule)

        val stored = database.syncRuleDao().getRule(account.id, target.id)
        assertNotNull(stored)
        assertEquals(SyncConflictPolicy.PREFER_LOCAL.name, stored?.conflictPolicy)
        val copy = rule.copy(id = "rule-2", remotePath = "/travel")
        database.syncRuleDao().upsert(copy)
        assertEquals(2, database.syncRuleDao().getEnabledRulesForTarget(target.id).size)
        assertEquals(rule, database.syncRuleDao().getRuleById(rule.id))
        assertEquals(copy, database.syncRuleDao().getRuleById(copy.id))
    }

    @Test
    fun currentSchemaStoresFileLevelHistoryDetails() = runBlocking {
        val log = SyncLogEntity(
            id = "log-1",
            accountId = "account-1",
            targetId = "target-1",
            status = "FAILED",
            uploads = 1,
            downloads = 0,
            localTrash = 0,
            remoteTrash = 0,
            deletes = 0,
            conflicts = 0,
            skipped = 1,
            pendingAuthorization = 0,
            pendingAuthorizationResolved = false,
            message = "测试失败",
            createdAt = 1L
        )
        val detail = SyncLogDetailEntity(
            id = "log-1:op-1:0",
            logId = log.id,
            sortOrder = 0,
            operationId = "op-1",
            ruleId = "rule-1",
            accountId = "account-1",
            accountName = "测试 SMB",
            targetId = "target-1",
            targetName = "相机",
            operationType = "UPLOAD_LOCAL_TO_REMOTE",
            riskType = "COPY",
            status = "FAILED",
            displayName = "IMG_0001.jpg",
            sourcePath = "content://media/1",
            destinationPath = "/slidebox/camera/IMG_0001.jpg",
            size = 42L,
            prerequisiteOperationIds = "",
            message = "连接失败"
        )

        database.syncLogDao().insert(log)
        database.syncLogDao().insertDetails(listOf(detail))

        val stored = database.syncLogDao().getDetailsForLog(log.id)
        assertEquals(1, stored.size)
        assertEquals(detail.displayName, stored.single().displayName)
        assertEquals(detail.riskType, stored.single().riskType)
    }

    @Test
    fun pendingMediaSurvivesInterruptedRegistrationAndLogFailures() = runBlocking {
        val log = SyncLogEntity(
            id = "log-1",
            accountId = "account-1",
            targetId = "target-1",
            status = "FAILED",
            uploads = 1,
            downloads = 0,
            localTrash = 0,
            remoteTrash = 0,
            deletes = 0,
            conflicts = 0,
            skipped = 1,
            pendingAuthorization = 1,
            pendingAuthorizationResolved = false,
            message = "测试失败",
            createdAt = 1L
        )
        val detail = SyncLogDetailEntity(
            id = "log-1:op-1:0",
            logId = log.id,
            sortOrder = 0,
            operationId = "op-1",
            ruleId = "rule-1",
            accountId = "account-1",
            accountName = "测试 SMB",
            targetId = "target-1",
            targetName = "相机",
            operationType = "TRASH_LOCAL",
            riskType = "COPY",
            status = "PENDING_AUTHORIZATION",
            displayName = "IMG_0001.jpg",
            sourcePath = "content://media/1",
            destinationPath = "/slidebox/camera/IMG_0001.jpg",
            size = 42L,
            prerequisiteOperationIds = "",
            message = "连接失败"
        )

        val logs = database.syncLogDao()
        val trash = database.syncTrashDao()
        val id = detail.operationId
        val row = trashRecord("photo", id, "PENDING_AUTHORIZATION", null, "batch")
            .copy(side = "LOCAL_MEDIA", logId = null)
        trash.upsert(row)
        assertEquals(listOf(id), trash.unlinkedMediaOperationIds())

        val sqlite = database.openHelper.writableDatabase
        for (statement in listOf("INSERT ON sync_logs", "INSERT ON sync_log_details", "UPDATE ON sync_trash_records")) {
            sqlite.execSQL("CREATE TRIGGER fault BEFORE $statement BEGIN SELECT RAISE(ABORT, 'fault'); END")
            try {
                check(runCatching { logs.insertRun(log, listOf(detail), listOf(id)) }.isFailure)
                assertEquals(null, logs.getLog(log.id))
                assertEquals(emptyList<SyncLogDetailEntity>(), logs.getDetailsForLog(log.id))
                assertEquals(listOf(id), trash.unlinkedMediaOperationIds())
                assertEquals("batch", trash.getByOperationId(id)?.authorizationBatchId)
            } finally {
                sqlite.execSQL("DROP TRIGGER fault")
            }
        }
        val missing = detail.copy(operationId = "unknown")
        check(runCatching { logs.insertRun(log, listOf(missing), listOf("unknown")) }.isFailure)
        assertEquals(null, logs.getLog(log.id))
        logs.insertRun(log, listOf(detail), listOf(id))
        assertEquals(log.id, trash.getByOperationId(id)?.logId)
        assertEquals(emptyList<String>(), trash.unlinkedMediaOperationIds())
    }

    @Test
    fun currentSchemaStoresAndTransitionsTrashRecords() = runBlocking {
        val dao = database.syncTrashDao()
        val expired = trashRecord(
            id = "trash-expired",
            operationId = "operation-expired",
            status = "AVAILABLE",
            expiresAt = 100L
        )
        val future = trashRecord(
            id = "trash-future",
            operationId = "operation-future",
            status = "AVAILABLE",
            expiresAt = 300L
        )
        val restored = trashRecord(
            id = "trash-restored",
            operationId = "operation-restored",
            status = "RESTORED",
            expiresAt = 50L
        )
        val pending = trashRecord(
            id = "trash-pending",
            operationId = "operation-pending",
            status = "PENDING_AUTHORIZATION",
            expiresAt = null,
            authorizationBatchId = "authorization-1"
        )

        dao.upsert(expired)
        dao.upsert(future)
        dao.upsert(restored)
        dao.upsert(pending)

        assertEquals(expired, dao.getById(expired.id))
        assertEquals(expired, dao.getByOperationId(expired.operationId))
        assertEquals(listOf(pending), dao.getByAuthorizationBatchId("authorization-1"))
        assertEquals(4, dao.observeAll().first().size)
        assertEquals(3, dao.observeActive().first().size)
        assertEquals(listOf(expired.id), dao.getExpiredAvailable(now = 200L).map { it.id })

        assertEquals(
            1,
            dao.compareAndSetAuthorizationBatchStatus(
                authorizationBatchId = "authorization-1",
                expectedStatus = "PENDING_AUTHORIZATION",
                newStatus = "CANCELLED",
                updatedAt = 200L,
                lastError = "用户未授权"
            )
        )
        assertEquals("CANCELLED", dao.getById(pending.id)?.status)
        assertEquals(2, dao.observeActive().first().size)

        assertEquals(
            1,
            dao.compareAndSetStatus(
                id = expired.id,
                expectedStatus = "AVAILABLE",
                newStatus = "PURGING",
                updatedAt = 201L
            )
        )
        assertEquals(
            0,
            dao.compareAndSetStatus(
                id = expired.id,
                expectedStatus = "AVAILABLE",
                newStatus = "RESTORING",
                updatedAt = 202L
            )
        )
        assertEquals("PURGING", dao.getById(expired.id)?.status)
        assertEquals(emptyList<SyncTrashRecordEntity>(), dao.getExpiredAvailable(now = 200L))
    }

    private fun trashRecord(
        id: String,
        operationId: String,
        status: String,
        expiresAt: Long?,
        authorizationBatchId: String? = null
    ): SyncTrashRecordEntity = SyncTrashRecordEntity(
        id = id,
        operationId = operationId,
        authorizationBatchId = authorizationBatchId,
        logId = "log-1",
        side = "REMOTE",
        accountId = "account-1",
        accountName = "测试 SMB",
        ruleId = "rule-1",
        ruleName = "相机双向同步",
        targetId = "target-1",
        targetName = "相机",
        treeUri = null,
        originalPath = "/slidebox/camera/IMG_0001.jpg",
        trashPath = "/slidebox/camera/.slidebox_trash/IMG_0001.jpg",
        restoredPath = null,
        displayName = "IMG_0001.jpg",
        size = 42L,
        contentHash = null,
        status = status,
        createdAt = 1L,
        trashedAt = 1L,
        expiresAt = expiresAt,
        restoredAt = null,
        purgedAt = null,
        updatedAt = 1L,
        lastError = null
    )
}
