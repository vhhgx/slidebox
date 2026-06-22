package com.local.slidebox.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.local.slidebox.data.model.SortAction
import com.local.slidebox.data.model.SortActionType

@Entity(tableName = "sort_actions")
data class SortActionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val photoId: Long,
    val sourceAlbum: String?,
    val targetAlbum: String?,
    val actionType: String,
    val timestamp: Long
)

fun SortAction.toEntity(): SortActionEntity = SortActionEntity(
    photoId = photoId,
    sourceAlbum = sourceAlbum,
    targetAlbum = targetAlbum,
    actionType = actionType.name,
    timestamp = timestamp
)

fun SortActionEntity.toModel(): SortAction = SortAction(
    photoId = photoId,
    sourceAlbum = sourceAlbum,
    targetAlbum = targetAlbum,
    actionType = SortActionType.valueOf(actionType),
    timestamp = timestamp
)
