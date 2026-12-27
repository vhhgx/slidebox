package com.local.slidebox.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ScreenshotItem::class,
        SortActionEntity::class,
        SyncAccountEntity::class,
        SyncTargetEntity::class,
        SyncRuleEntity::class,
        SyncFileStateEntity::class,
        SyncLogEntity::class,
        SyncLogDetailEntity::class,
        SyncTrashRecordEntity::class
    ],
    version = 11,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun screenshots(): ScreenshotDao
    abstract fun sortActionDao(): SortActionDao
    abstract fun syncAccountDao(): SyncAccountDao
    abstract fun syncTargetDao(): SyncTargetDao
    abstract fun syncRuleDao(): SyncRuleDao
    abstract fun syncFileStateDao(): SyncFileStateDao
    abstract fun syncLogDao(): SyncLogDao
    abstract fun syncTrashDao(): SyncTrashDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_accounts` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `protocol` TEXT NOT NULL,
                        `host` TEXT NOT NULL,
                        `port` INTEGER NOT NULL,
                        `share` TEXT,
                        `domain` TEXT,
                        `username` TEXT NOT NULL,
                        `encryptedPassword` TEXT NOT NULL,
                        `defaultRemoteRoot` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_targets` (
                        `id` TEXT NOT NULL,
                        `type` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `albumId` TEXT,
                        `relativePath` TEXT,
                        `treeUri` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_rules` (
                        `id` TEXT NOT NULL,
                        `accountId` TEXT NOT NULL,
                        `targetId` TEXT NOT NULL,
                        `targetType` TEXT NOT NULL,
                        `targetName` TEXT NOT NULL,
                        `albumId` TEXT,
                        `localRelativePath` TEXT,
                        `localTreeUri` TEXT,
                        `remotePath` TEXT NOT NULL,
                        `mode` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `lastSyncAt` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_rules_accountId_targetId` ON `sync_rules` (`accountId`, `targetId`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_file_states` (
                        `id` TEXT NOT NULL,
                        `ruleId` TEXT NOT NULL,
                        `localKey` TEXT,
                        `remotePath` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `size` INTEGER NOT NULL,
                        `modifiedAt` INTEGER NOT NULL,
                        `contentHash` TEXT,
                        `lastSyncedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_file_states_ruleId_remotePath` ON `sync_file_states` (`ruleId`, `remotePath`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_logs` (
                        `id` TEXT NOT NULL,
                        `accountId` TEXT,
                        `targetId` TEXT,
                        `status` TEXT NOT NULL,
                        `uploads` INTEGER NOT NULL,
                        `downloads` INTEGER NOT NULL,
                        `localTrash` INTEGER NOT NULL,
                        `remoteTrash` INTEGER NOT NULL,
                        `deletes` INTEGER NOT NULL,
                        `conflicts` INTEGER NOT NULL,
                        `skipped` INTEGER NOT NULL,
                        `message` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `sync_logs` ADD COLUMN `pendingAuthorization` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_log_details` (
                        `id` TEXT NOT NULL,
                        `logId` TEXT NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        `operationId` TEXT NOT NULL,
                        `ruleId` TEXT NOT NULL,
                        `accountId` TEXT NOT NULL,
                        `accountName` TEXT,
                        `targetId` TEXT NOT NULL,
                        `targetName` TEXT NOT NULL,
                        `operationType` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `sourcePath` TEXT,
                        `destinationPath` TEXT,
                        `size` INTEGER NOT NULL,
                        `message` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sync_log_details_logId` ON `sync_log_details` (`logId`)"
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `sync_log_details` ADD COLUMN `riskType` TEXT NOT NULL DEFAULT 'COPY'"
                )
                db.execSQL(
                    "ALTER TABLE `sync_log_details` ADD COLUMN `prerequisiteOperationIds` TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "UPDATE `sync_log_details` SET `riskType` = 'SOURCE_TRASH' WHERE `operationType` IN ('TRASH_LOCAL', 'TRASH_REMOTE')"
                )
                db.execSQL(
                    "UPDATE `sync_log_details` SET `riskType` = 'SNAPSHOT' WHERE `operationType` = 'WRITE_SNAPSHOT'"
                )
                db.execSQL(
                    "UPDATE `sync_log_details` SET `riskType` = 'CONFLICT' WHERE `operationType` = 'CONFLICT_COPY'"
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `sync_rules` ADD COLUMN `conflictPolicy` TEXT NOT NULL DEFAULT 'KEEP_BOTH'"
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `sync_logs` ADD COLUMN `pendingAuthorizationResolved` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        // A rule now has its own identity. Keep old IDs so snapshots, trash and logs remain valid.
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (column in listOf("category", "source")) {
                    db.execSQL("ALTER TABLE screenshot_items ADD COLUMN $column TEXT NOT NULL DEFAULT ''")
                }
                for (column in listOf("handled", "due")) {
                    db.execSQL("ALTER TABLE screenshot_items ADD COLUMN $column INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sync_rules ADD COLUMN optionsJson TEXT NOT NULL DEFAULT '{}'")
                db.execSQL("DROP INDEX IF EXISTS index_sync_rules_accountId_targetId")
                db.execSQL("CREATE INDEX index_sync_rules_accountId_targetId ON sync_rules (accountId, targetId)")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE screenshot_items (
                        mediaId INTEGER NOT NULL PRIMARY KEY, added INTEGER NOT NULL, status TEXT NOT NULL,
                        hash TEXT NOT NULL, tree TEXT NOT NULL, account TEXT NOT NULL,
                        path TEXT NOT NULL, message TEXT NOT NULL
                    )
                """.trimIndent())
                db.execSQL("ALTER TABLE sync_file_states ADD COLUMN remoteModifiedAt INTEGER")
                db.execSQL("ALTER TABLE sync_log_details ADD COLUMN sourceModifiedAt INTEGER")
                // Only phone backup has an unambiguous local timestamp in old album snapshots.
                db.execSQL("""
                    UPDATE sync_file_states SET modifiedAt = modifiedAt * 1000
                    WHERE ruleId IN (SELECT id FROM sync_rules
                        WHERE targetType = 'ALBUM' AND mode = 'PHONE_TO_REMOTE_BACKUP')
                    AND modifiedAt BETWEEN 1 AND 9999999999
                """.trimIndent())
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_trash_records` (
                        `id` TEXT NOT NULL,
                        `operationId` TEXT NOT NULL,
                        `authorizationBatchId` TEXT,
                        `logId` TEXT,
                        `side` TEXT NOT NULL,
                        `accountId` TEXT NOT NULL,
                        `accountName` TEXT,
                        `ruleId` TEXT NOT NULL,
                        `ruleName` TEXT,
                        `targetId` TEXT NOT NULL,
                        `targetName` TEXT NOT NULL,
                        `treeUri` TEXT,
                        `originalPath` TEXT NOT NULL,
                        `trashPath` TEXT,
                        `restoredPath` TEXT,
                        `displayName` TEXT NOT NULL,
                        `size` INTEGER NOT NULL,
                        `contentHash` TEXT,
                        `status` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `trashedAt` INTEGER,
                        `expiresAt` INTEGER,
                        `restoredAt` INTEGER,
                        `purgedAt` INTEGER,
                        `updatedAt` INTEGER NOT NULL,
                        `lastError` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_trash_records_operationId` ON `sync_trash_records` (`operationId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sync_trash_records_logId` ON `sync_trash_records` (`logId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sync_trash_records_status_expiresAt` ON `sync_trash_records` (`status`, `expiresAt`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sync_trash_records_accountId` ON `sync_trash_records` (`accountId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sync_trash_records_authorizationBatchId` ON `sync_trash_records` (`authorizationBatchId`)"
                )
            }
        }
    }
}
