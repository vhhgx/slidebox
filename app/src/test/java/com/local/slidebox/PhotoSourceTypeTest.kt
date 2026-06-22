package com.local.slidebox

import com.local.slidebox.data.model.PhotoSourceType
import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoSourceTypeTest {
    @Test
    fun parsesAllSourceType() {
        assertEquals(PhotoSourceType.ALL, PhotoSourceType.fromRoute("ALL"))
        assertEquals(PhotoSourceType.ALL, PhotoSourceType.fromRoute("all"))
    }

    @Test
    fun defaultsToRecentForUnknownRoute() {
        assertEquals(PhotoSourceType.RECENT, PhotoSourceType.fromRoute(null))
        assertEquals(PhotoSourceType.RECENT, PhotoSourceType.fromRoute("missing"))
    }
}
