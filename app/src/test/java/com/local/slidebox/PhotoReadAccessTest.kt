package com.local.slidebox

import com.local.slidebox.util.PhotoReadAccess
import com.local.slidebox.util.resolvePhotoReadAccess
import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoReadAccessTest {
    @Test
    fun android14SelectedPhotosOnlyIsPartialAccess() {
        assertEquals(
            PhotoReadAccess.PARTIAL,
            resolvePhotoReadAccess(
                sdkInt = 34,
                fullAccessGranted = false,
                selectedAccessGranted = true
            )
        )
    }

    @Test
    fun fullPermissionAlwaysWinsOverSelectedPhotosPermission() {
        assertEquals(
            PhotoReadAccess.FULL,
            resolvePhotoReadAccess(
                sdkInt = 34,
                fullAccessGranted = true,
                selectedAccessGranted = true
            )
        )
    }

    @Test
    fun selectedPhotosFlagIsIgnoredBeforeAndroid14() {
        assertEquals(
            PhotoReadAccess.NONE,
            resolvePhotoReadAccess(
                sdkInt = 33,
                fullAccessGranted = false,
                selectedAccessGranted = true
            )
        )
    }
}
