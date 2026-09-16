package com.local.slidebox

import com.local.slidebox.data.sync.SyncMode
import com.local.slidebox.data.sync.SyncRule
import com.local.slidebox.data.sync.SyncRuleErrorFormatter
import com.local.slidebox.data.sync.SyncTargetType
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncRuleErrorFormatterTest {
    @Test
    fun formatUsesTargetNameAndAccountDisplayName() {
        val rule = rule()

        assertEquals(
            "Camera · Home NAS：远程目录不可用：/Camera",
            SyncRuleErrorFormatter.format(rule, mapOf("a1" to "Home NAS"), "远程目录不可用：/Camera")
        )
    }

    @Test
    fun formatFallsBackToTargetIdAndAccountIdWhenNamesAreBlankOrMissing() {
        val rule = rule(targetName = "")

        assertEquals(
            "album:camera · a1：本地目录授权不存在",
            SyncRuleErrorFormatter.format(rule, mapOf("a1" to ""), "本地目录授权不存在")
        )
    }

    private fun rule(targetName: String = "Camera") = SyncRule(
        id = "r1",
        accountId = "a1",
        targetId = "album:camera",
        targetType = SyncTargetType.ALBUM,
        targetName = targetName,
        albumId = "camera",
        localRelativePath = "DCIM/Camera/",
        localTreeUri = null,
        remotePath = "/Camera",
        mode = SyncMode.PHONE_TO_REMOTE_MOVE,
        enabled = true,
        lastSyncAt = null
    )
}
