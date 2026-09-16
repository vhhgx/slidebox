package com.local.slidebox.data.sync

object SyncLocalTrashResult {
    fun forDirectoryEntry(
        operation: SyncOperation,
        path: String,
        entryExists: Boolean,
        movedToTrash: Boolean
    ): SyncOperationResult =
        when {
            !entryExists -> SyncOperationResult(
                operation = operation,
                status = SyncOperationStatus.FAILED,
                message = "本地文件不存在，无法移入回收站：$path"
            )
            movedToTrash -> SyncOperationResult(
                operation = operation,
                status = SyncOperationStatus.SUCCESS
            )
            else -> SyncOperationResult(
                operation = operation,
                status = SyncOperationStatus.FAILED,
                message = "无法移入本地回收站，源文件已保留：$path"
            )
        }
}
