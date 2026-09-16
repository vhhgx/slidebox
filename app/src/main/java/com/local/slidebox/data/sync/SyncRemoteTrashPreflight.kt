package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.childRemotePath
import com.local.slidebox.data.sync.remote.normalizeRemotePath

object SyncRemoteTrashPreflight {
    fun trashDirectoryForRemoteSource(remotePath: String): String {
        val normalized = normalizeRemotePath(remotePath)
        val parent = normalized.substringBeforeLast('/', "/")
        return childRemotePath(parent, ".slidebox_trash")
    }

    fun requiredTrashDirectories(operations: List<SyncOperation>): List<RemoteTrashPreflightTarget> =
        operations
            .filter { it.type == SyncOperationType.TRASH_REMOTE }
            .mapNotNull { operation ->
                val sourcePath = operation.sourcePath?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                RemoteTrashPreflightTarget(
                    directoryPath = trashDirectoryForRemoteSource(sourcePath),
                    accountId = operation.accountId,
                    accountName = operation.accountName,
                    targetId = operation.targetId,
                    targetName = operation.targetName,
                    ruleId = operation.ruleId
                )
            }
            .distinctBy { target ->
                listOf(target.accountId, target.targetId, target.ruleId, target.directoryPath).joinToString("|")
            }

    suspend fun verifyWritable(
        client: RemoteFileClient,
        target: RemoteTrashPreflightTarget
    ): SyncPlanError? {
        client.ensureDirectory(target.directoryPath).exceptionOrNull()?.let { error ->
            return target.toPlanError("远程回收目录不可创建：${error.message ?: error::class.java.simpleName}")
        }

        client.probeTrashDirectory(target.directoryPath).exceptionOrNull()?.let { error ->
            return target.toPlanError(error.message ?: "远程回收目录不可写")
        }
        return null
    }
}

data class RemoteTrashPreflightTarget(
    val directoryPath: String,
    val accountId: String,
    val accountName: String?,
    val targetId: String,
    val targetName: String,
    val ruleId: String
) {
    fun toPlanError(message: String): SyncPlanError =
        SyncPlanError(
            accountId = accountId,
            targetId = targetId,
            ruleId = ruleId,
            operationType = SyncOperationType.TRASH_REMOTE,
            fileName = directoryPath,
            message = message,
            accountName = accountName,
            targetName = targetName
        )
}
