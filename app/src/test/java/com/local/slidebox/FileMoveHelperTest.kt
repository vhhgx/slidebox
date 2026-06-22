package com.local.slidebox

import com.local.slidebox.util.FileMoveHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileMoveHelperTest {
    @Test
    fun normalizesAlbumToPicturesPath() {
        assertEquals("Pictures/Travel/", FileMoveHelper.normalizePicturesPath("Travel"))
    }

    @Test
    fun createsFallbackDisplayName() {
        assertTrue(FileMoveHelper.uniqueDisplayName("").startsWith("image_"))
        assertEquals("a.jpg", FileMoveHelper.uniqueDisplayName("a.jpg"))
    }
}
