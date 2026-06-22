package com.local.slidebox.data.model

enum class SortActionType {
    MOVE,
    DELETE
}

data class SortAction(
    val photoId: Long,
    val sourceAlbum: String?,
    val targetAlbum: String?,
    val actionType: SortActionType,
    val timestamp: Long = System.currentTimeMillis()
)
