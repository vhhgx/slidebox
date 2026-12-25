package com.local.slidebox.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "screenshot_items")
data class ScreenshotItem(
    @PrimaryKey val mediaId: Long,
    val added: Long,
    val status: String,
    val hash: String = "",
    val tree: String = "",
    val account: String = "",
    val path: String = "",
    val message: String = ""
) {
    companion object {
        const val PENDING = "pending"
        const val KEPT = "kept"
        const val FAILED = "failed"
        const val TRASHED = "trashed"
        const val COPIED = "copied"
    }
}

@Dao
interface ScreenshotDao {
    @Query("SELECT * FROM screenshot_items WHERE status = 'pending' ORDER BY added DESC")
    fun pending(): Flow<List<ScreenshotItem>>

    @Query("SELECT * FROM screenshot_items WHERE status != 'pending' ORDER BY added DESC, mediaId DESC LIMIT 20")
    fun recent(): Flow<List<ScreenshotItem>>

    @Query("SELECT * FROM screenshot_items WHERE status != 'trashed'")
    suspend fun classifications(): List<ScreenshotItem>

    @Query("SELECT * FROM screenshot_items WHERE mediaId = :id")
    suspend fun find(id: Long): ScreenshotItem?

    @Query("DELETE FROM screenshot_items WHERE mediaId = :id AND status = 'failed'")
    suspend fun retry(id: Long)

    @Upsert
    suspend fun save(item: ScreenshotItem)

    @Query("DELETE FROM screenshot_items WHERE status != 'pending' AND added < :cutoff")
    suspend fun trim(cutoff: Long)
}
