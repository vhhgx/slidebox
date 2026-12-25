package com.local.slidebox.data.sync.remote

import java.util.UUID

/** Always write a sibling first. Only a planned replacement can displace an existing file. */
internal fun stagedUpload(
    path: String,
    size: Long,
    expected: RemoteFileEntry?,
    stat: (String) -> RemoteFileEntry?,
    write: (String) -> Unit,
    rename: (String, String) -> Unit,
    remove: (String) -> Unit
) {
    val parent = path.substringBeforeLast('/', "/")
    val token = UUID.randomUUID()
    val temp = childRemotePath(parent, "slidebox_stage_$token.tmp")
    val backup = childRemotePath(parent, "slidebox_stage_$token.old")
    fun checkTarget() {
        check(stat(path) == expected && expected?.isDirectory != true) { "远程目标已存在或已变化，请检查后重试：$path" }
    }
    checkTarget()
    try {
        write(temp)
        check(stat(temp)?.size == size) { "远程临时文件校验失败：$path" }
        checkTarget()
        if (expected != null) rename(path, backup)
        try {
            rename(temp, path)
        } catch (failure: Throwable) {
            if (expected != null) {
                runCatching {
                    check(stat(path) == null)
                    rename(backup, path)
                }.exceptionOrNull()?.let { throw IllegalStateException("请从 $backup 恢复旧文件", failure) }
            }
            throw failure
        }
        if (expected != null) remove(backup)
    } finally {
        runCatching { remove(temp) }
    }
}
