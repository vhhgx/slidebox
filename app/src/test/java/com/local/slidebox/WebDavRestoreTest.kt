package com.local.slidebox

import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.data.sync.*
import com.local.slidebox.data.sync.remote.*
import com.local.slidebox.data.uncategorizedCount
import com.local.slidebox.ui.component.validNewFolder
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.URI

class WebDavRestoreTest {
    @Test fun albumCountsUseTheIndexAndMatchPathsIgnoringCase() {
        val albums = listOf(
            AlbumItem("id", "A", "Pictures/A/", 300, null),
            AlbumItem("id2", "B", "Pictures/B/", 27, null)
        )
        assertEquals(327, albums.uncategorizedCount(emptySet()))
        assertEquals(27, albums.uncategorizedCount(setOf("pictures/a/")))
    }

    @Test fun pathsStayWithinTheSelectedDirectory() {
        assertTrue(validNewFolder("相册 2026"))
        listOf("", ".", "..", "a/b", "a\\b", ".slidebox_trash", "{date}", "a\nb").forEach {
            assertFalse(validNewFolder(it))
        }
    }

    @Test fun usesTheExplicitUrlPortAndKeepsPathCase() {
        assertEquals("https://example.org:8443/dAv/", davRoot("example.org/dAv", 8443).toString())
        assertEquals("http://example.org:8080/dAv/", davRoot("http://example.org:8080/dAv/", 443).toString())
        assertTrue(runCatching { davRoot("https://user:password@example.org", 443) }.isFailure)
    }

    @Test fun rejectsIncompleteListingsAndUnrelatedPaths() {
        val url = davRoot("example.org/dav", 443)
        fun parse(xml: String) = davEntries(xml, url, "/", 1)
        val root = resource("/dav/", null)
        val file = resource("/dav/a b.txt", byteArrayOf(1, 2))
        assertEquals("a b.txt", parse(multi(root + file)).single().name)
        for (invalid in listOf(multi(file), multi(root + file.replace("200 OK", "403 Forbidden")),
            multi(root + file.replace("a%20b", "a%2fb")), multi(root + file.replace("/dav/", "/outside/")),
            "<!DOCTYPE test>" + multi(root))) {
            assertTrue(runCatching { parse(invalid) }.isFailure)
        }
    }

    @Test fun webDavRoundTripWithStagingAndTrash() = runBlocking {
        val tree = mutableMapOf<String, ByteArray?>("/dav" to null)
        val http = OkHttpClient.Builder().addInterceptor { serve(it.request(), tree) }.build()
        val account = SyncAccount("a", "测试", SyncProtocol.WEBDAV,
            "https://example.org/dav", 80, null, null, "u", "p", "/", 0, 0)
        val client = WebDavRemoteFileClient(account, http)
        assertTrue(client.testConnection().isSuccess)
        val path = "/子目录/photo +#%.png"
        val bytes = "123".toByteArray()
        client.upload(path, bytes.inputStream(), 3).getOrThrow()
        assertTrue(client.upload(path, bytes.inputStream(), 3).isFailure)
        val entry = client.listFiles("/子目录").getOrThrow().single()
        assertEquals(path, entry.path)
        assertEquals(3L, entry.size)
        client.uploadReplacing(entry, "4567".byteInputStream(), 4).getOrThrow()
        assertTrue(client.uploadReplacing(entry, bytes.inputStream(), 3).isFailure)
        assertEquals("4567", client.download(path).getOrThrow().use { String(it.readBytes()) })
        val moved = client.moveToTrashTracked(path).getOrThrow()
        client.restoreFromTrash(moved.trashPath, path, TrashRestoreConflictPolicy.SKIP).getOrThrow()
        val again = client.moveToTrashTracked(path).getOrThrow()
        assertTrue(client.purgeTrash(again.trashPath, SyncTrashFileExpectation(4, hash = "wrong")).isFailure)
        client.purgeTrash(again.trashPath, SyncTrashFileExpectation(4, hash = again.hash)).getOrThrow()
        assertTrue(tree.values.all { it == null })
    }

    private fun multi(content: String) = """<d:multistatus xmlns:d="DAV:">$content</d:multistatus>"""

    private fun resource(path: String, bytes: ByteArray?): String {
        val href = URI(null, null, path, null).toASCIIString()
        return """<d:response><d:href>$href</d:href><d:propstat><d:prop>
            <d:resourcetype>${if (bytes == null) "<d:collection/>" else ""}</d:resourcetype>
            <d:getcontentlength>${bytes?.size ?: 0}</d:getcontentlength>
            <d:getlastmodified>Thu, 17 Dec 2026 12:00:00 GMT</d:getlastmodified>
            </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"""
    }

    private fun serve(req: Request, tree: MutableMap<String, ByteArray?>): Response {
        val path = req.url.toUri().path.trimEnd('/')
        fun reply(code: Int, data: ByteArray = byteArrayOf()) = Response.Builder()
            .request(req).protocol(Protocol.HTTP_1_1).code(code).message("test")
            .body(data.toResponseBody()).build()
        if (req.header("Authorization") != "Basic dTpw") return reply(401)
        val body = Buffer().apply { req.body?.writeTo(this) }.readByteArray()
        return when (req.method) {
            "PROPFIND" -> {
                if (path !in tree) return reply(404)
                val children = req.header("Depth") == "1"
                val items = tree.filterKeys { it == path || (children && it.substringBeforeLast('/') == path) }
                reply(207, multi(items.map { resource(it.key, it.value) }.joinToString("")).toByteArray())
            }
            "MKCOL" -> { tree[path] = null; reply(201) }
            "PUT" -> { tree[path] = body; reply(201) }
            "GET" -> reply(200, tree[path] ?: return reply(404))
            "MOVE" -> {
                val target = URI(req.header("Destination")).path
                if (target in tree || req.header("Overwrite") != "F") return reply(412)
                tree[target] = tree.remove(path) ?: return reply(404)
                reply(201)
            }
            "DELETE" -> { tree.remove(path); reply(204) }
            else -> reply(405)
        }
    }
}
