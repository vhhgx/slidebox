package com.local.slidebox.data.screenshots

import com.local.slidebox.data.sync.SyncAccount
import com.local.slidebox.data.sync.SyncContentHasher
import com.local.slidebox.data.sync.SyncRemoteEndpointIdentity
import java.net.URI

data class ScreenshotConfig(
    val enabled: Boolean = false,
    val endpoint: String = "",
    val model: String = "",
    val encryptedKey: String = "",
    val instructions: String = "保留票据、订单、行程、学习笔记和重要聊天。将临时分享、广告、重复提示等归档。不确定时保留。",
    val tree: String = "",
    val accountId: String = "",
    val remoteDirectory: String = "",
    val firstId: Long = 0,
    val since: Long = 0,
    val revision: String = "",
    val customApi: Boolean = false,
    val confirmedTarget: String = "",
    val rules: List<ArchiveRule> = emptyList(),
    val delayMinutes: Int = 30,
    val wifiOnly: Boolean = false,
    val original: OriginalPolicy = OriginalPolicy.ASK
) {
    val activeRemoteAccountId: String?
        get() = accountId.takeIf { enabled && it.isNotBlank() }

    val remoteIds: Set<String>
        get() = if (!enabled) emptySet() else if (rules.isEmpty()) setOfNotNull(activeRemoteAccountId)
            else rules.filter { it.action == ShotAction.UPLOAD }.map { it.account }.toSet()

    val canSchedule: Boolean
        get() = enabled && if (rules.isEmpty()) accountId.isEmpty() || confirmedTarget.isNotEmpty()
            else rules.all { it.action != ShotAction.UPLOAD || it.account.isNotBlank() && it.target.isNotBlank() }

    fun matchesTarget(account: SyncAccount?): Boolean =
        account != null && accountId.isNotBlank() && account.id == accountId &&
            confirmedTarget.isNotEmpty() && confirmedTarget == ScreenshotPolicy.targetKey(account, remoteDirectory)
}

object ScreenshotPolicy {
    fun targetKey(account: SyncAccount, directory: String): String {
        val endpoint = SyncRemoteEndpointIdentity.from(account)
        // Length prefixes keep field boundaries unambiguous even for URLs and paths.
        val fields = listOf(
            account.id, endpoint.protocol.name, endpoint.host, endpoint.port.toString(),
            endpoint.share.orEmpty(), endpoint.domain.orEmpty(), endpoint.username, directory.trim()
        )
        return fields.joinToString("") { "${it.length}:$it" }.byteInputStream().use(SyncContentHasher::sha256)
    }

    private val folder = Regex("screenshots?|screen[ _-]?captures?|截屏|屏幕截图|截图|螢幕截圖|螢幕快照", RegexOption.IGNORE_CASE)
    private val prefix = Regex("^(screen[ _-]?shot|screen[ _-]?capture|截屏|截图|屏幕截图|螢幕截圖|螢幕快照)([ _.-]|[0-9])", RegexOption.IGNORE_CASE)

    fun isScreenshotFolder(path: String?) = path != null && folder.matches(path.trim('/').substringAfterLast('/'))

    fun matches(path: String?, name: String): Boolean {
        return isScreenshotFolder(path) && (prefix.containsMatchIn(name) || name.firstOrNull()?.isDigit() == true)
    }

    fun endpoint(value: String, customApi: Boolean = false): String {
        val uri = runCatching { URI(value.trim()) }.getOrNull()
        require(uri != null && uri.scheme in setOf("http", "https") && uri.host != null &&
            uri.userInfo == null && uri.fragment == null && uri.rawQuery == null) {
            "请输入 HTTP 或 HTTPS 接口地址，不要包含密钥或查询参数"
        }
        if (customApi) return value.trim()
        val base = value.trim().trimEnd('/')
        return when {
            uri.path.trim('/').isEmpty() -> "$base/v1/chat/completions"
            base.endsWith("/v1") -> "$base/chat/completions"
            else -> base
        }
    }

    fun modelsUrl(value: String, customApi: Boolean = false): String {
        val url = endpoint(value, customApi).trimEnd('/')
        val path = URI(url).path
        return when {
            path.endsWith("/chat/completions") -> url.removeSuffix("/chat/completions") + "/models"
            path.isEmpty() -> "$url/v1/models"
            path.endsWith("/v1") -> "$url/models"
            else -> url.substringBeforeLast('/') + "/models"
        }
    }

    fun shouldArchive(response: String) = response.trim() == "ARCHIVE"

    fun archiveName(id: Long, hash: String, mime: String): String {
        val extension = when (mime) {
            "image/png" -> "png"
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            "image/heic" -> "heic"
            "image/heif" -> "heif"
            else -> error("暂不支持此图片格式")
        }
        return "capture_${id}_${hash.take(16)}.$extension"
    }
}
