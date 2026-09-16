package com.local.slidebox

import android.provider.DocumentsContract
import com.local.slidebox.data.sync.localTreeChildMetadataError
import com.local.slidebox.data.sync.localTreeCursorStateError
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LocalTreeScanSafetyTest {
    @Test
    fun providerErrorAndLoadingAreBothBlocking() {
        assertNotNull(localTreeCursorStateError(false, "磁盘离线", "DCIM"))
        assertNotNull(localTreeCursorStateError(true, null, "DCIM"))
        assertNull(localTreeCursorStateError(false, null, "DCIM"))
    }

    @Test
    fun unsafeChildNamesAreRejected() {
        listOf(".", "..", "a/b.jpg", "a\\b.jpg", " a.jpg", "a.jpg ").forEach { name ->
            assertNotNull(localTreeChildMetadataError("id", name, "image/jpeg", 10L))
        }
    }

    @Test
    fun fileRequiresMimeAndSizeButDirectoryMayOmitSize() {
        assertNotNull(localTreeChildMetadataError("id", "a.jpg", null, 10L))
        assertNotNull(localTreeChildMetadataError("id", "a.jpg", "image/jpeg", null))
        assertNotNull(localTreeChildMetadataError("id", "a.jpg", "image/jpeg", -1L))
        assertNull(localTreeChildMetadataError("id", "a.jpg", "image/jpeg", 0L))
        assertNull(
            localTreeChildMetadataError(
                "id",
                "folder",
                DocumentsContract.Document.MIME_TYPE_DIR,
                null
            )
        )
    }
}
