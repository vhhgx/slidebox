package com.local.slidebox.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SortActionEntity::class,
        SyncAccountEntity::class,
        SyncTargetEntity::class,
        SyncRuleEntity::class,
        SyncFileStateEntity::class,
        SyncLogEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sortActionDao(): SortActionDao
    abstract fun syncAccountDao(): SyncAccountDao
    abstract fun syncTargetDao(): SyncTargetDao
    abstract fun syncRuleDao(): SyncRuleDao
    abstract fun syncFileStateDao(): SyncFileStateDao
    abstract fun syncLogDao(): SyncLogDao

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
    }
}
