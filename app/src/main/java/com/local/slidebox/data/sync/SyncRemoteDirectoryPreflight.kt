package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.RemoteFileClient
import com.local.slidebox.data.sync.remote.childRemotePath
import com.local.slidebox.data.sync.remote.normalizeRemotePath
import java.io.ByteArrayInputStream
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

object SyncRemoteDirectoryPreflight {
    suspend fun verifyAvailable(
        client: RemoteFileClient,
        rule: SyncRule,
        accountName: String?
    ): SyncPlanError? {
        client.ensureDirectory(rule.remotePath).exceptionOrNull()?.let { error ->
            return SyncPlanError(
                accountId = rule.accountId,
                targetId = rule.targetId,
                ruleId = rule.id,
                operationType = null,
                fileName = rule.remotePath,
                message = "远程目录不可用：${error.message ?: error::class.java.simpleName}",
                accountName = accountName,
                targetName = rule.targetName
            )
        }
        return null
    }

    fun writeDirectoryForRemoteFile(remotePath: String): String {
        val normalized = normalizeRemotePath(remotePath)
        return normalized.substringBeforeLast('/', "/").ifBlank { "/" }
    }

    fun requiredWriteDirectories(operations: List<SyncOperation>): List<RemoteDirectoryWritePreflightTarget> =
        operations
            .filter { it.type == SyncOperationType.UPLOAD_LOCAL_TO_REMOTE }
            .mapNotNull { operation ->
                val destinationPath = operation.destinationPath?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                RemoteDirectoryWritePreflightTarget(
                    directoryPath = writeDirectoryForRemoteFile(destinationPath),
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
        target: RemoteDirectoryWritePreflightTarget
    ): SyncPlanError? {
        client.ensureDirectory(target.directoryPath).exceptionOrNull()?.let { error ->
            return target.toPlanError("远程上传目录不可创建：${error.message ?: error::class.java.simpleName}")
        }

        val probePath = childRemotePath(target.directoryPath, ".slidebox_probe_${UUID.randomUUID()}.tmp")
        // Cancellation can discard the result of a successful remote write when returning from IO.
        // Only the zero-byte probe and its matching cleanup must finish as a single unit.
        currentCoroutineContext().ensureActive()
        val result = withContext(NonCancellable) {
            client.upload(probePath, ByteArrayInputStream(ByteArray(0)), 0L).exceptionOrNull()?.let { error ->
                return@withContext target.toPlanError("远程上传目录不可写：${error.message ?: error::class.java.simpleName}")
            }
            client.delete(probePath).exceptionOrNull()?.let { error ->
                target.toPlanError("远程上传目录写入探测清理失败：${error.message ?: error::class.java.simpleName}")
            }
        }
        currentCoroutineContext().ensureActive()
        return result
    }
}

data class RemoteDirectoryWritePreflightTarget(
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
            operationType = SyncOperationType.UPLOAD_LOCAL_TO_REMOTE,
            fileName = directoryPath,
            message = message,
            accountName = accountName,
            targetName = targetName
        )
}
