package com.local.slidebox

import com.local.slidebox.data.sync.SyncRuleRemotePathValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncRuleRemotePathValidatorTest {
    @Test
    fun blankRemotePathIsRejected() {
        assertEquals("远程目录不能为空", SyncRuleRemotePathValidator.validate("  "))
    }

    @Test
    fun unsafeRelativeSegmentsAreRejectedBeforeSavingRule() {
        assertEquals(
            "远程路径不能包含 . 或 .. 相对路径段",
            SyncRuleRemotePathValidator.validate("/Camera/../Outside")
        )
        assertEquals(
            "远程路径不能包含 . 或 .. 相对路径段",
            SyncRuleRemotePathValidator.validate("\\Camera\\.\\Outside")
        )
    }

    @Test
    fun remoteTrashDirectoryIsRejectedBeforeSavingRule() {
        assertEquals(
            "远程路径不能位于 .slidebox_trash 回收目录",
            SyncRuleRemotePathValidator.validate("/Camera/.slidebox_trash")
        )
    }

    @Test
    fun normalRemotePathIsAccepted() {
        assertNull(SyncRuleRemotePathValidator.validate("/Camera/Trips"))
        assertNull(SyncRuleRemotePathValidator.validate("Camera/Trips"))
    }

    @Test
    fun blankDefaultRemoteRootIsAllowed() {
        assertNull(SyncRuleRemotePathValidator.validateOptionalDefaultRoot(null))
        assertNull(SyncRuleRemotePathValidator.validateOptionalDefaultRoot("  "))
    }

    @Test
    fun unsafeDefaultRemoteRootIsRejected() {
        assertEquals(
            "默认远程根目录不能包含 . 或 .. 相对路径段",
            SyncRuleRemotePathValidator.validateOptionalDefaultRoot("/Camera/../Outside")
        )
    }

    @Test
    fun trashDefaultRemoteRootIsRejected() {
        assertEquals(
            "默认远程根目录不能位于 .slidebox_trash 回收目录",
            SyncRuleRemotePathValidator.validateOptionalDefaultRoot("/Camera/.slidebox_trash")
        )
    }

    @Test
    fun normalDefaultRemoteRootIsAccepted() {
        assertNull(SyncRuleRemotePathValidator.validateOptionalDefaultRoot("/"))
        assertNull(SyncRuleRemotePathValidator.validateOptionalDefaultRoot("/Camera"))
    }
}
