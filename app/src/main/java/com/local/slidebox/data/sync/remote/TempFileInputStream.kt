package com.local.slidebox.data.sync.remote

import java.io.File
import java.io.FileInputStream
import java.io.InputStream

class TempFileInputStream(private val file: File) : InputStream() {
    private val delegate = FileInputStream(file)

    override fun read(): Int = delegate.read()

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = delegate.read(buffer, offset, length)

    override fun skip(n: Long): Long = delegate.skip(n)

    override fun available(): Int = delegate.available()

    override fun close() {
        try {
            delegate.close()
        } finally {
            file.delete()
        }
    }
}

fun createRemoteDownloadTempFile(prefix: String = "slidebox_remote_"): File =
    File.createTempFile(prefix, ".tmp").apply { deleteOnExit() }
