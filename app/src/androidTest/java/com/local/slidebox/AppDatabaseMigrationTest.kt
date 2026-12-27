package com.local.slidebox

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.local.slidebox.data.db.AppDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseMigrationTest {
    private lateinit var context: Context
    private lateinit var databaseName: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        databaseName = "migration-test-${System.nanoTime()}.db"
    }

    @After
    fun tearDown() {
        context.deleteDatabase(databaseName)
    }

    @Test
    fun migratesFromVersion2ToVersion11() {
        migrateAndAssert(startVersion = 2, createSchema = ::createVersion2Schema)
    }

    @Test
    fun migratesFromVersion1ToVersion11() {
        migrateAndAssert(startVersion = 1, createSchema = ::createVersion1Schema)
    }

    @Test
    fun migratesFromVersion7ToVersion11() {
        migrateAndAssert(startVersion = 7, createSchema = ::createVersion7Schema)
    }

    @Test
    fun migratesFromVersion8ToVersion11() {
        migrateAndAssert(8) { db ->
            createVersion7Schema(db)
            AppDatabase.MIGRATION_7_8.migrate(db)
        }
    }

    @Test
    fun upgradesNineWithoutChangingRuleIdentity() {
        migrateAndAssert(9) { db ->
            createVersion7Schema(db)
            AppDatabase.MIGRATION_7_8.migrate(db)
            AppDatabase.MIGRATION_8_9.migrate(db)
            db.execSQL("""
                INSERT INTO sync_rules
                (id, accountId, targetId, targetType, targetName, remotePath, mode, enabled, lastSyncAt)
                VALUES ('old-rule','nas','camera','ALBUM','相机','/pictures','PHONE_TO_REMOTE_BACKUP',1,999)
            """.trimIndent())
        }
    }

    private fun migrateAndAssert(
        startVersion: Int,
        createSchema: (SupportSQLiteDatabase) -> Unit
    ) {
        openHelper(version = startVersion, onCreate = createSchema).use { helper ->
            helper.writableDatabase
        }

        openHelper(version = 11, onUpgrade = { db, oldVersion, newVersion ->
            if (oldVersion < 2) AppDatabase.MIGRATION_1_2.migrate(db)
            if (oldVersion < 3) AppDatabase.MIGRATION_2_3.migrate(db)
            if (oldVersion < 4) AppDatabase.MIGRATION_3_4.migrate(db)
            if (oldVersion < 5) AppDatabase.MIGRATION_4_5.migrate(db)
            if (oldVersion < 6) AppDatabase.MIGRATION_5_6.migrate(db)
            if (oldVersion < 7) AppDatabase.MIGRATION_6_7.migrate(db)
            if (oldVersion < 8) AppDatabase.MIGRATION_7_8.migrate(db)
            if (oldVersion < 9) AppDatabase.MIGRATION_8_9.migrate(db)
            if (oldVersion < 10) AppDatabase.MIGRATION_9_10.migrate(db)
            if (oldVersion < 11) AppDatabase.MIGRATION_10_11.migrate(db)
            assertEquals(11, newVersion)
        }).use { helper ->
            val db = helper.writableDatabase
            assertEquals(11, db.version)
            assertTrue(columnExists(db, "screenshot_items", "handled"))
            assertTrue(columnExists(db, "sync_rules", "optionsJson"))
            assertTrue(!indexIsUnique(db, "sync_rules", "index_sync_rules_accountId_targetId"))
            if (startVersion == 9) {
                db.query("SELECT id, optionsJson, lastSyncAt FROM sync_rules").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("old-rule", it.getString(0))
                    assertEquals("{}", it.getString(1))
                    assertEquals(999L, it.getLong(2))
                }
            }
            assertTrue(columnExists(db, "sync_file_states", "remoteModifiedAt"))
            assertTrue(tableExists(db, "sync_accounts"))
            assertTrue(tableExists(db, "screenshot_items"))
            assertTrue(columnExists(db, "sync_log_details", "sourceModifiedAt"))
            assertTrue(columnExists(db, "sync_logs", "pendingAuthorization"))
            assertTrue(tableExists(db, "sync_log_details"))
            assertTrue(columnExists(db, "sync_log_details", "riskType"))
            assertTrue(columnExists(db, "sync_log_details", "prerequisiteOperationIds"))
            assertTrue(columnExists(db, "sync_rules", "conflictPolicy"))
            assertTrue(columnExists(db, "sync_logs", "pendingAuthorizationResolved"))
            assertTrue(tableExists(db, "sync_trash_records"))
            listOf(
                "id",
                "operationId",
                "side",
                "accountId",
                "accountName",
                "ruleId",
                "ruleName",
                "targetId",
                "targetName",
                "originalPath",
                "trashPath",
                "restoredPath",
                "displayName",
                "size",
                "status",
                "trashedAt",
                "expiresAt",
                "restoredAt",
                "purgedAt",
                "lastError"
            ).forEach { column ->
                assertTrue("Missing sync_trash_records.$column", columnExists(db, "sync_trash_records", column))
            }
            assertTrue(indexExists(db, "index_sync_trash_records_operationId"))
            assertTrue(indexIsUnique(db, "sync_trash_records", "index_sync_trash_records_operationId"))
            assertEquals(
                listOf("status", "expiresAt"),
                indexColumns(db, "index_sync_trash_records_status_expiresAt")
            )
        }
    }

    private fun openHelper(
        version: Int,
        onCreate: (SupportSQLiteDatabase) -> Unit = {},
        onUpgrade: (SupportSQLiteDatabase, Int, Int) -> Unit = { _, _, _ -> }
    ): SupportSQLiteOpenHelper = FrameworkSQLiteOpenHelperFactory().create(
        SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(databaseName)
            .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                override fun onCreate(db: SupportSQLiteDatabase) = onCreate(db)

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                    onUpgrade(db, oldVersion, newVersion)
            })
            .build()
    )

    private fun createVersion2Schema(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE sync_logs (
                id TEXT NOT NULL PRIMARY KEY,
                accountId TEXT,
                targetId TEXT,
                status TEXT NOT NULL,
                uploads INTEGER NOT NULL,
                downloads INTEGER NOT NULL,
                localTrash INTEGER NOT NULL,
                remoteTrash INTEGER NOT NULL,
                deletes INTEGER NOT NULL,
                conflicts INTEGER NOT NULL,
                skipped INTEGER NOT NULL,
                message TEXT,
                createdAt INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE sync_rules (
                id TEXT NOT NULL PRIMARY KEY,
                accountId TEXT NOT NULL,
                targetId TEXT NOT NULL,
                targetType TEXT NOT NULL,
                targetName TEXT NOT NULL,
                albumId TEXT,
                localRelativePath TEXT,
                localTreeUri TEXT,
                remotePath TEXT NOT NULL,
                mode TEXT NOT NULL,
                enabled INTEGER NOT NULL,
                lastSyncAt INTEGER
            )
        """.trimIndent())
        AppDatabase.MIGRATION_1_2.migrate(db)
    }

    private fun createVersion7Schema(db: SupportSQLiteDatabase) {
        createVersion2Schema(db)
        AppDatabase.MIGRATION_2_3.migrate(db)
        AppDatabase.MIGRATION_3_4.migrate(db)
        AppDatabase.MIGRATION_4_5.migrate(db)
        AppDatabase.MIGRATION_5_6.migrate(db)
        AppDatabase.MIGRATION_6_7.migrate(db)
    }

    private fun createVersion1Schema(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE sort_actions (
                id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                photoId INTEGER NOT NULL,
                sourceAlbum TEXT,
                targetAlbum TEXT,
                actionType TEXT NOT NULL,
                timestamp INTEGER NOT NULL
            )
        """.trimIndent())
    }

    private fun tableExists(db: SupportSQLiteDatabase, table: String): Boolean =
        db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use { it.moveToFirst() }

    private fun columnExists(db: SupportSQLiteDatabase, table: String, column: String): Boolean =
        db.query("PRAGMA table_info(`$table`)").use {
            val nameIndex = it.getColumnIndex("name")
            generateSequence { if (it.moveToNext()) it.getString(nameIndex) else null }.any { name -> name == column }
        }

    private fun indexExists(db: SupportSQLiteDatabase, index: String): Boolean =
        db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND name = ?", arrayOf(index)).use {
            it.moveToFirst()
        }

    private fun indexIsUnique(db: SupportSQLiteDatabase, table: String, index: String): Boolean =
        db.query("PRAGMA index_list(`$table`)").use {
            val nameIndex = it.getColumnIndex("name")
            val uniqueIndex = it.getColumnIndex("unique")
            generateSequence { if (it.moveToNext()) it else null }
                .any { cursor -> cursor.getString(nameIndex) == index && cursor.getInt(uniqueIndex) == 1 }
        }

    private fun indexColumns(db: SupportSQLiteDatabase, index: String): List<String> =
        db.query("PRAGMA index_info(`$index`)").use {
            val nameIndex = it.getColumnIndex("name")
            buildList {
                while (it.moveToNext()) add(it.getString(nameIndex))
            }
        }
}
