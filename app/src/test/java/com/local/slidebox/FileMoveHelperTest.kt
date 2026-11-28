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

    @Test
    fun suffixesWhenTargetAlbumAlreadyHasTheName() {
        val taken = setOf("a.jpg")
        assertEquals("a_1.jpg", FileMoveHelper.uniqueDisplayName("a.jpg") { it in taken })
    }

    @Test
    fun keepsIncrementingUntilNameIsFree() {
        val taken = setOf("a.jpg", "a_1.jpg", "a_2.jpg")
        assertEquals("a_3.jpg", FileMoveHelper.uniqueDisplayName("a.jpg") { it in taken })
    }

    @Test
    fun suffixesNamesWithoutExtension() {
        val taken = setOf("noext")
        assertEquals("noext_1", FileMoveHelper.uniqueDisplayName("noext") { it in taken })
    }

    @Test
    fun returnsOriginalWhenNameIsFree() {
        assertEquals("b.jpg", FileMoveHelper.uniqueDisplayName("b.jpg") { false })
    }
}
