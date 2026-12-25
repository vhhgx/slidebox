package com.local.slidebox

import com.local.slidebox.data.sync.SyncRemotePathTemplate
import com.local.slidebox.data.sync.SyncRuleRemotePathValidator
import com.local.slidebox.data.sync.security.EncryptedCopy
import com.local.slidebox.data.sync.security.PasswordCipher
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class SyncAndroidRuntimeTest {
    @Test fun directoryPickerCanValidatePathsOnAndroidIcu() {
        assertNull(SyncRuleRemotePathValidator.validate("/"))
        assertNull(SyncRuleRemotePathValidator.validate("/Photos/{account}/{album}/{date}"))
        val date = LocalDate.of(2026, 12, 18)
        val template = "/Photos/{account}/{album}/{date}"
        val path = SyncRemotePathTemplate.resolve(template, "相机", "测试", date).getOrThrow()
        assertEquals("/Photos/测试/相机/2026-12-18", path)
        assertNotNull(SyncRuleRemotePathValidator.validate("/Photos/{unknown}"))
        assertNotNull(SyncRuleRemotePathValidator.validate("/Photos/{date"))
    }

    @Test fun deviceKeyWrapsCopyKeyAndRejectsDamagedBackup() {
        val key = EncryptedCopy.generateKey()
        val wrapped = PasswordCipher().encrypt(key)
        assertNotEquals(key, wrapped)
        val recovered = PasswordCipher().decrypt(wrapped)
        assertEquals(key, recovered)
        val original = ByteArray(66_001) { (it % 199).toByte() }
        val sealed = EncryptedCopy.encrypt(original.inputStream(), key).use { it.readBytes() }
        val out = ByteArrayOutputStream()
        EncryptedCopy.restore(sealed.inputStream(), out, recovered)
        assertArrayEquals(original, out.toByteArray())
        sealed[sealed.lastIndex] = (sealed.last() + 1).toByte()
        assertTrue(runCatching { EncryptedCopy.restore(sealed.inputStream(), ByteArrayOutputStream(), recovered) }.isFailure)
    }
}
