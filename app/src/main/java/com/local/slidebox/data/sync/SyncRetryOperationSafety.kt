package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.hasUnsafeRemotePathSegments
import com.local.slidebox.data.sync.remote.remoteFilePathSafetyError

object SyncRetryOperationSafety {
    fun pathSafetyError(operation: SyncOperation, remoteRoot: String? = null): String? {
        remotePathFor(operation)?.let { remotePath ->
            unsafeRemotePathMessage(operation, remotePath, remoteRoot)?.let { return it }
        }
        localPathFor(operation)?.let { localPath ->
            unsafeLocalPathMessage(operation, localPath)?.let { return it }
        }
        return null
    }

    private fun remotePathFor(operation: SyncOperation): String? = when (operation.type) {
        SyncOperationType.UPLOAD_LOCAL_TO_REMOTE -> operation.destinationPath
        SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL,
        SyncOperationType.TRASH_REMOTE -> operation.sourcePath
        SyncOperationType.TRASH_LOCAL,
        SyncOperationType.WRITE_SNAPSHOT,
        SyncOperationType.CONFLICT_COPY -> null
    }

    private fun localPathFor(operation: SyncOperation): String? = when (operation.type) {
        SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
        SyncOperationType.TRASH_LOCAL,
        SyncOperationType.CONFLICT_COPY -> operation.sourcePath
        SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL -> operation.destinationPath
        SyncOperationType.TRASH_REMOTE,
        SyncOperationType.WRITE_SNAPSHOT -> null
    }

    private fun unsafeRemotePathMessage(
        operation: SyncOperation,
        remotePath: String,
        remoteRoot: String?
    ): String? = when {
        RemoteTrashPath.isTrashPath(remotePath) ->
            "${operation.displayName} 的重试路径位于 .slidebox_trash 回收目录，已阻止"
        remoteFilePathSafetyError(remotePath) != null && hasUnsafeRemotePathSegments(remotePath) ->
            "${operation.displayName} 的重试路径包含 . 或 .. 相对路径段，已阻止"
        remoteFilePathSafetyError(remotePath) != null ->
            "${operation.displayName} 的重试路径缺少文件名，已阻止"
        remoteRoot != null && !SyncPathRules.isRemotePathUnderRoot(remoteRoot, remotePath) ->
            "${operation.displayName} 的重试远程路径不在规则远程目录内，已阻止"
        else -> null
    }

    private fun unsafeLocalPathMessage(operation: SyncOperation, localPath: String): String? = when {
        SyncPathRules.hasUnsafeRelativePathSegments(localPath) ->
            "${operation.displayName} 的重试本地路径包含 . 或 .. 相对路径段，已阻止"
        SyncPathRules.isLocalTrashPath(localPath) ->
            "${operation.displayName} 的重试本地路径位于 .slidebox_trash 回收目录，已阻止"
        SyncPathRules.isLocalInternalPath(localPath) ->
            "${operation.displayName} 的重试本地路径使用 Slidebox 内部临时文件名，已阻止"
        else -> null
    }
}
