package com.local.slidebox

import com.local.slidebox.data.sync.SyncContentHasher
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream

class SyncContentHasherTest {
    @Test
    fun sha256ReturnsStableHexDigest() {
        val hash = SyncContentHasher.sha256(ByteArrayInputStream("slidebox".toByteArray()))
        assertEquals("bcd1c73f28858560459ffdaa3be37174ff374d0a256ee4e9b771c84a6c7b8ca5", hash)
    }
}
