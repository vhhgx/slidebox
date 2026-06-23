package com.local.slidebox.data.sync

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.InputStream

class LocalTreeFileClient(
    private val context: Context,
    treeUri: String
) {
    private val root: DocumentFile? = DocumentFile.fromTreeUri(context, Uri.parse(treeUri))

    fun listFiles(): List<LocalTreeFileEntry> {
        val rootFile = root ?: return emptyList()
        return buildList { collect(rootFile, "") }
    }

    fun openInput(entry: LocalTreeFileEntry): InputStream? = context.contentResolver.openInputStream(entry.uri)

    fun writeFile(relativePath: String, input: InputStream): Boolean {
        val rootFile = root ?: return false
        val normalized = relativePath.trim('/').replace('\\', '/')
        val parentPath = normalized.substringBeforeLast('/', "")
        val fileName = normalized.substringAfterLast('/')
        val parent = ensureDirectory(rootFile, parentPath) ?: return false
        parent.findFile(fileName)?.delete()
        val created = parent.createFile("application/octet-stream", fileName) ?: return false
        return context.contentResolver.openOutputStream(created.uri)?.use { output ->
            input.copyTo(output)
            true
        } ?: false
    }

    fun writeNewFile(relativePath: String, input: InputStream): String? {
        val targetPath = SyncPathRules.uniquePath(relativePath) { exists(it) }
        return if (writeFile(targetPath, input)) targetPath else null
    }

    fun moveToTrash(entry: LocalTreeFileEntry): Boolean {
        val input = openInput(entry) ?: return false
        val trashPath = SyncPathRules.uniquePath(".slidebox_trash/${entry.relativePath}") { exists(it) }
        val copied = input.use { writeFile(trashPath, it) }
        return copied && (DocumentFile.fromSingleUri(context, entry.uri)?.delete() == true)
    }

    private fun MutableList<LocalTreeFileEntry>.collect(file: DocumentFile, relativeParent: String) {
        file.listFiles().forEach { child ->
            val childPath = if (relativeParent.isBlank()) child.name.orEmpty() else "$relativeParent/${child.name.orEmpty()}"
            if (child.isDirectory) {
                if (!childPath.startsWith(".slidebox_trash")) collect(child, childPath)
            } else {
                add(
                    LocalTreeFileEntry(
                        uri = child.uri,
                        relativePath = childPath,
                        name = child.name.orEmpty(),
                        size = child.length(),
                        modifiedAt = child.lastModified()
                    )
                )
            }
        }
    }

    private fun exists(relativePath: String): Boolean {
        val rootFile = root ?: return false
        val normalized = relativePath.trim('/').replace('\\', '/')
        if (normalized.isBlank()) return true
        var current: DocumentFile? = rootFile
        normalized.split('/').filter { it.isNotBlank() }.forEach { segment ->
            current = current?.findFile(segment) ?: return false
        }
        return current != null
    }

    private fun ensureDirectory(parent: DocumentFile, relativePath: String): DocumentFile? {
        if (relativePath.isBlank()) return parent
        var current = parent
        relativePath.trim('/').split('/').filter { it.isNotBlank() }.forEach { segment ->
            current = current.findFile(segment)?.takeIf { it.isDirectory } ?: current.createDirectory(segment) ?: return null
        }
        return current
    }
}

data class LocalTreeFileEntry(
    val uri: Uri,
    val relativePath: String,
    val name: String,
    val size: Long,
    val modifiedAt: Long
)
