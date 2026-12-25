package com.local.slidebox

import com.local.slidebox.data.sync.FileKind
import com.local.slidebox.data.sync.RuleFilter
import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncRuleHealthChecker
import com.local.slidebox.data.sync.SyncTargetType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncRuleHealthCheckerTest {
    @Test
    fun albumRuleWithoutAlbumIdIsBlockedBeforeSync() {
        val check = SyncRuleHealthChecker.check(albumRule(albumId = null), accountName = "Home NAS")

        assertEquals(1, check.errors.size)
        assertEquals(
            "Camera · Home NAS：相册授权不可用，请刷新相册后重新配置规则",
            check.errors.single().format()
        )
    }

    @Test
    fun localDirectoryRuleWithoutTreeUriIsBlockedBeforeSync() {
        val check = SyncRuleHealthChecker.check(localDirectoryRule(treeUri = null), accountName = "Home NAS")

        assertEquals(1, check.errors.size)
        assertEquals(
            "Exports · Home NAS：本地目录授权不可用，请重新授权目录",
            check.errors.single().format()
        )
    }

    @Test
    fun localDirectoryRuleWithExpiredTreePermissionIsBlockedBeforeSync() {
        val check = SyncRuleHealthChecker.check(
            rule = localDirectoryRule(treeUri = "content://tree/exports"),
            accountName = "Home NAS",
            hasPersistedLocalTreePermission = false
        )

        assertEquals(1, check.errors.size)
        assertEquals(
            "Exports · Home NAS：本地目录授权已失效，请重新授权目录",
            check.errors.single().format()
        )
    }

    @Test
    fun validLocalDirectoryRulePassesHealthCheck() {
        val check = SyncRuleHealthChecker.check(
            rule = localDirectoryRule(treeUri = "content://tree/exports"),
            accountName = "Home NAS",
            hasPersistedLocalTreePermission = true
        )

        assertTrue(check.errors.isEmpty())
    }

    @Test
    fun blankRemotePathIsBlockedBeforeSync() {
        val check = SyncRuleHealthChecker.check(
            rule = albumRule(remotePath = "  "),
            accountName = "Home NAS"
        )

        assertEquals(1, check.errors.size)
        assertEquals(
            "Camera · Home NAS：  ：远程目录不能为空",
            check.errors.single().format()
        )
    }

    @Test
    fun unsafeRemotePathKeepsPathContextInHealthCheckError() {
        val check = SyncRuleHealthChecker.check(
            rule = albumRule(remotePath = "/Camera/.slidebox_trash"),
            accountName = "Home NAS"
        )

        assertEquals(1, check.errors.size)
        assertEquals(
            "Camera · Home NAS：/Camera/.slidebox_trash：远程路径不能位于 .slidebox_trash 回收目录",
            check.errors.single().format()
        )
    }

    @Test
    fun ordinaryBackupsDoNotRepeatHelpTextAndUnsupportedAlbumFiltersFailBeforeSync() {
        val rule = albumRule(mode = SyncMode.PHONE_TO_REMOTE_BACKUP)
        assertTrue(SyncRuleHealthChecker.check(rule).warnings.isEmpty())
        val docs = RuleFilter(kinds = setOf(FileKind.DOCUMENT))
        val invalid = SyncRuleHealthChecker.check(rule.copy(options = rule.options.copy(filter = docs)))
        assertTrue(invalid.errors.single().message.contains("照片"))
        val tree = localDirectoryRule("content://qa/directory", mode = SyncMode.PHONE_TO_REMOTE_BACKUP)
        assertTrue(SyncRuleHealthChecker.check(tree.copy(options = tree.options.copy(filter = docs))).errors.isEmpty())
    }

    @Test
    fun moveModesExposeSourceTrashProtectionWarnings() {
        val phoneToRemote = SyncRuleHealthChecker.check(
            rule = albumRule(mode = SyncMode.PHONE_TO_REMOTE_MOVE),
            accountName = "Home NAS"
        )
        val remoteToPhone = SyncRuleHealthChecker.check(
            rule = albumRule(mode = SyncMode.REMOTE_TO_PHONE_MOVE),
            accountName = "Home NAS"
        )

        assertEquals(
            listOf("Camera · Home NAS：本地源文件只会在所有目标账号上传并校验成功后进入系统回收站"),
            phoneToRemote.warnings
        )
        assertEquals(
            listOf("Camera · Home NAS：远程源文件只会在本地写入并校验成功后进入远程回收目录"),
            remoteToPhone.warnings
        )
    }

    private fun albumRule(
        albumId: String? = "album-camera",
        remotePath: String = "/Camera",
        mode: SyncMode = SyncMode.TWO_WAY
    ) = SyncRule(
        id = "rule-album",
        accountId = "account-1",
        targetId = "album:camera",
        targetType = SyncTargetType.ALBUM,
        targetName = "Camera",
        albumId = albumId,
        localRelativePath = "DCIM/Camera/",
        localTreeUri = null,
        remotePath = remotePath,
        mode = mode,
        enabled = true,
        lastSyncAt = null
    )

    private fun localDirectoryRule(
        treeUri: String?,
        mode: SyncMode = SyncMode.TWO_WAY
    ) = SyncRule(
        id = "rule-directory",
        accountId = "account-1",
        targetId = "dir:exports",
        targetType = SyncTargetType.LOCAL_DIRECTORY,
        targetName = "Exports",
        albumId = null,
        localRelativePath = null,
        localTreeUri = treeUri,
        remotePath = "/Exports",
        mode = mode,
        enabled = true,
        lastSyncAt = null
    )
}
