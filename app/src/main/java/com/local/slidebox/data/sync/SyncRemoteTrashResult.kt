package com.local.slidebox.data.sync

object SyncRemoteTrashResult {
    fun forRemoteEntry(
        operation: SyncOperation,
        path: String,
        movedToTrash: Boolean
    ): SyncOperationResult =
        if (movedToTrash) {
            SyncOperationResult(operation, SyncOperationStatus.SUCCESS)
        } else {
            SyncOperationResult(
                operation = operation,
                status = SyncOperationStatus.FAILED,
                message = failureMessage(path)
            )
        }

    fun failureMessage(path: String): String =
        "远程回收失败，源文件已保留：$path"
}
