package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.hasUnsafeRemotePathSegments

object SyncRuleRemotePathValidator {
    fun validate(remotePath: String): String? {
        val trimmed = remotePath.trim()
        if (SyncRemotePathTemplate.hasTemplate(trimmed)) {
            return SyncRemotePathTemplate.validate(trimmed)
        }
        return when {
            trimmed.isBlank() -> "远程目录不能为空"
            hasUnsafeRemotePathSegments(trimmed) -> "远程路径不能包含 . 或 .. 相对路径段"
            RemoteTrashPath.isTrashPath(trimmed) -> "远程路径不能位于 .slidebox_trash 回收目录"
            else -> null
        }
    }

    fun validateOptionalDefaultRoot(defaultRemoteRoot: String?): String? {
        val trimmed = defaultRemoteRoot?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        return when {
            hasUnsafeRemotePathSegments(trimmed) -> "默认远程根目录不能包含 . 或 .. 相对路径段"
            RemoteTrashPath.isTrashPath(trimmed) -> "默认远程根目录不能位于 .slidebox_trash 回收目录"
            else -> null
        }
    }
}
