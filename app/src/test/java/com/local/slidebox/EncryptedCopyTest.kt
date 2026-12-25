package com.local.slidebox

import com.local.slidebox.data.sync.security.EncryptedCopy
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class EncryptedCopyTest {
    @Test fun encryptedBackupIsRestorableAndRejectsTruncationAndWrongKeys() {
        val key = EncryptedCopy.generateKey()
        val data = ByteArray(100_000) { it.toByte() }
        val file = EncryptedCopy.encrypt(data.inputStream(), key).use { it.readBytes() }
        assertEquals(data.size + EncryptedCopy.OVERHEAD, file.size)
        val restored = ByteArrayOutputStream()
        EncryptedCopy.restore(file.inputStream(), restored, key)
        assertArrayEquals(data, restored.toByteArray())
        for (broken in listOf(file.dropLast(1).toByteArray(), file.clone().apply { this[18]++ })) {
            assertTrue(runCatching { EncryptedCopy.restore(broken.inputStream(), ByteArrayOutputStream(), key) }.isFailure)
        }
        assertTrue(runCatching { EncryptedCopy.restore(file.inputStream(), ByteArrayOutputStream(), EncryptedCopy.generateKey()) }.isFailure)
    }
}
