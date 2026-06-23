package com.local.slidebox

import com.local.slidebox.data.sync.remote.uniqueRemotePath
import org.junit.Assert.assertEquals
import org.junit.Test

class RemotePathTest {
    @Test
    fun keepsPathWhenNoCollision() {
        assertEquals("/trash/a.jpg", uniqueRemotePath("/trash/a.jpg") { false })
    }

    @Test
    fun appendsIndexBeforeExtension() {
        val existing = setOf("/trash/a.jpg", "/trash/a_1.jpg")
        assertEquals("/trash/a_2.jpg", uniqueRemotePath("/trash/a.jpg") { it in existing })
    }

    @Test
    fun appendsIndexWithoutExtension() {
        val existing = setOf("/trash/a", "/trash/a_1")
        assertEquals("/trash/a_2", uniqueRemotePath("/trash/a") { it in existing })
    }
}
