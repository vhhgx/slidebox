package com.local.slidebox.data.sync.remote

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URI
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.xml.parsers.DocumentBuilderFactory

internal fun davRoot(host: String, port: Int): HttpUrl {
    val address = host.trim()
    val explicit = "://" in address
    val url = if (explicit) address else "https://$address"
    val parsed = URI(url)
    require(parsed.userInfo == null && parsed.query == null && parsed.fragment == null &&
        parsed.scheme.lowercase() in setOf("http", "https") && parsed.rawAuthority != null) {
        "WebDAV 地址只能包含协议、主机、端口和路径"
    }
    val base = url.toHttpUrl()
    val resolvedPort = when {
        parsed.port != -1 -> parsed.port
        base.scheme == "http" && port == 443 -> 80
        else -> port
    }
    return base.newBuilder().port(resolvedPort).encodedPath(base.encodedPath.trimEnd('/') + "/").build()
}

private fun Element.children(name: String) = sequence {
    val nodes = childNodes
    for (i in 0 until nodes.length) {
        val child = nodes.item(i) as? Element ?: continue
        if (child.localName == name && child.namespaceURI == "DAV:") yield(child)
    }
}

private fun Element.field(name: String) = children(name).firstOrNull()?.textContent?.trim()

/** Incomplete listings must fail the scan. Missing children could otherwise look like deletions. */
internal fun davEntries(xml: String, request: HttpUrl, path: String, depth: Int): List<RemoteFileEntry> {
    require(!xml.contains("<!DOCTYPE", ignoreCase = true)) { "WebDAV 响应包含不支持的文档类型" }
    val parser = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
    }.newDocumentBuilder()
    parser.setEntityResolver { _, _ -> error("不允许外部实体") }
    val root = parser.parse(InputSource(StringReader(xml))).documentElement
    check(root.localName == "multistatus" && root.namespaceURI == "DAV:") { "WebDAV 返回的目录格式无效" }
    val parent = normalizeRemotePath(path).trimEnd('/')
    val requestPath = request.toUri().path.trimEnd('/')
    val result = linkedMapOf<String, RemoteFileEntry>()
    for (response in root.children("response")) {
        val href = checkNotNull(response.field("href")) { "WebDAV 响应缺少路径" }
        val uri = URI(href.replace(" ", "%20"))
        require(!Regex("%2f|%5c", RegexOption.IGNORE_CASE).containsMatchIn(uri.rawPath))
        val decoded = request.toUri().resolve(uri).path.trimEnd('/')
        require(decoded == requestPath || (depth == 1 && decoded.startsWith("$requestPath/"))) {
            "WebDAV 返回了目录外的路径"
        }
        val suffix = decoded.removePrefix(requestPath).removePrefix("/")
        require('/' !in suffix && '\\' !in suffix && suffix != "." && suffix != ".." &&
            suffix.none { it.isISOControl() } && suffix.trim() == suffix)
        val entryPath = if (suffix.isEmpty()) parent.ifEmpty { "/" } else childRemotePath(parent, suffix)
        val props = response.children("propstat").filter {
            it.field("status")?.split(' ')?.getOrNull(1) == "200"
        }.flatMap { it.children("prop") }.toList()
        val type = props.firstNotNullOfOrNull { it.children("resourcetype").firstOrNull() }
            ?: error("WebDAV 无法确认文件类型")
        val directory = type.children("collection").any()
        val size = if (directory) 0L else props.firstNotNullOfOrNull { it.field("getcontentlength")?.toLongOrNull() }
            ?: error("WebDAV 缺少文件大小")
        val time = props.firstNotNullOfOrNull { it.field("getlastmodified") }
        val modified = runCatching {
            ZonedDateTime.parse(time, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrDefault(0L)
        check(size >= 0L && entryPath !in result) { "WebDAV 文件属性异常" }
        result[entryPath] = RemoteFileEntry(entryPath, entryPath.substringAfterLast('/'), directory, size, modified)
    }
    val self = checkNotNull(result[parent.ifEmpty { "/" }]) { "WebDAV 响应缺少当前目录或文件" }
    if (depth == 0) return listOf(self)
    check(self.isDirectory) { "WebDAV 路径不是目录" }
    return result.values.filterNot { it == self }
}
