package com.local.slidebox

import com.local.slidebox.data.sync.remote.TempFileInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TempFileInputStreamTest {
    @Test
    fun deletesFileWhenClosed() {
        val file = File.createTempFile("slidebox_test_", ".tmp")
        file.writeText("abc")

        val input = TempFileInputStream(file)
        assertEquals('a'.code, input.read())
        assertTrue(file.exists())

        input.close()

        assertFalse(file.exists())
    }
}
