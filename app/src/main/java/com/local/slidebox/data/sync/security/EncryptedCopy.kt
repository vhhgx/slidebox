package com.local.slidebox.data.sync.security

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** .sbx v1: magic/version, random 96-bit nonce, ciphertext and 128-bit authentication tag. */
object EncryptedCopy {
    private val random = SecureRandom()
    private val magic = "SBX1".toByteArray(Charsets.US_ASCII)
    const val OVERHEAD = 4 + 12 + 16

    fun generateKey(): String = Base64.getEncoder().encodeToString(ByteArray(32).also(random::nextBytes))

    fun validKey(key: String): Boolean = runCatching {
        Base64.getDecoder().decode(key.trim()).size == 32
    }.getOrDefault(false)

    private fun cipher(mode: Int, iv: ByteArray, key: String): Cipher {
        val raw = Base64.getDecoder().decode(key.trim())
        require(raw.size == 32) { "恢复密钥格式错误" }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(raw, "AES"), GCMParameterSpec(128, iv))
            updateAAD(magic)
        }
    }

    fun encrypt(input: InputStream, key: String): InputStream {
        val nonce = ByteArray(12).also(random::nextBytes)
        return SequenceInputStream((magic + nonce).inputStream(), CipherInputStream(input, cipher(Cipher.ENCRYPT_MODE, nonce, key)))
    }

    /** Write to private staging storage. Publish only after doFinal has checked the tag. */
    fun restore(input: InputStream, staging: OutputStream, key: String) {
        val source = DataInputStream(input)
        require(ByteArray(4).also { source.readFully(it) }.contentEquals(magic)) { "不是 Slidebox 加密副本" }
        val nonce = ByteArray(12).also { source.readFully(it) }
        val cipher = cipher(Cipher.DECRYPT_MODE, nonce, key)
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = source.read(buf)
            if (n < 0) break
            cipher.update(buf, 0, n)?.let { staging.write(it) }
        }
        staging.write(cipher.doFinal())
    }
}
