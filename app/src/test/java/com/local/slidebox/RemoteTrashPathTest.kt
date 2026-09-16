package com.local.slidebox

import com.local.slidebox.data.sync.RemoteTrashPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteTrashPathTest {
    @Test
    fun detectsRemoteTrashDirectoryAndChildren() {
        assertTrue(RemoteTrashPath.isTrashPath("/Album/.slidebox_trash"))
        assertTrue(RemoteTrashPath.isTrashPath("/Album/.slidebox_trash/a.jpg"))
        assertTrue(RemoteTrashPath.isTrashPath("\\Album\\.slidebox_trash\\nested\\a.jpg"))
    }

    @Test
    fun distinguishesTrashDirectoryFromTrackedFilePath() {
        assertFalse(RemoteTrashPath.isTrashFilePath("/Album/.slidebox_trash"))
        assertFalse(RemoteTrashPath.isTrashFilePath("/Album/.slidebox_trash/"))
        assertTrue(RemoteTrashPath.isTrashFilePath("/Album/.slidebox_trash/a.jpg"))
        assertTrue(RemoteTrashPath.isTrashFilePath("\\Album\\.slidebox_trash\\nested\\a.jpg"))
    }

    @Test
    fun derivesSiblingTrashLocationFromSource() {
        assertEquals("/Album/.slidebox_trash", RemoteTrashPath.directoryForSource("/Album/a.jpg"))
        assertEquals("/Album/.slidebox_trash/a.jpg", RemoteTrashPath.defaultPathForSource("/Album/a.jpg"))
        assertEquals("/.slidebox_trash/a.jpg", RemoteTrashPath.defaultPathForSource("/a.jpg"))
    }

    @Test
    fun doesNotTreatSimilarNamesAsTrash() {
        assertFalse(RemoteTrashPath.isTrashPath("/Album/.slidebox_trash_backup/a.jpg"))
        assertFalse(RemoteTrashPath.isTrashPath("/Album/a.jpg"))
    }
}
