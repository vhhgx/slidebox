package com.local.slidebox.data.sync

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class RuleFrequency(val label: String) {
    GLOBAL("沿用全局"), DAILY("每天"), WEEKLY("每周"), QUARTER("每 15 分"), HOURLY("每小时"), MANUAL("仅手动")
}
enum class RuleNetwork(val label: String) { ANY("不限制"), WIFI("仅 Wi-Fi"), SSID("指定 Wi-Fi"), UNMETERED("非计费网") }
enum class RuleNotice(val label: String) { ALWAYS("每次通知"), FAILURE("仅失败时"), NEVER("从不通知") }
enum class RulePriority(val label: String) { HIGH("高优先"), NORMAL("普通"), LOW("低优先") }

internal data class SourceFile(val key: String, val size: Long, val modified: Long, val taken: Long? = null)

enum class FileKind(val label: String) {
    IMAGE("照片"), VIDEO("视频"), DOCUMENT("文档"), OTHER("其他");

    companion object {
        private val images = "jpg jpeg png jpe heic heif webp bmp gif raw dng avif jxl tiff tif orf arw nef cr2 cr3 raf rw2".split(' ').toSet()
        private val videos = "mp4 ts m4v avi mpg mpeg mov mkv wmv webm 3gp 3gpp flv mts m2ts".split(' ').toSet()
        private val documents = "pdf doc docx rtf txt md xls xlsx ppt pptx odp odt ods epub csv html".split(' ').toSet()

        fun of(name: String) = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            in images -> IMAGE
            in videos -> VIDEO
            in documents -> DOCUMENT
            else -> OTHER
        }
    }
}

enum class ArchiveMode(val label: String, val detail: String) {
    ORIGINAL("保留原目录", "沿用来源目录"),
    TAKEN("拍摄年 / 月", "读取拍摄时间，缺失时使用修改时间"),
    MODIFIED("修改年 / 月", "按文件最后修改时间分组"),
    TYPE("按文件类型", "按扩展名分组"),
    RUN("每次独立备份", "为本次备份创建时间戳目录");

    fun target(path: String, modified: Long, taken: Long?, runAt: Long): String {
        val leaf = path.substringAfterLast('/')
        fun time(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
        return when (this) {
            ORIGINAL -> path
            TAKEN, MODIFIED -> {
                val epoch = if (this == TAKEN && taken != null && taken > 0) taken else modified
                val folder = if (epoch > 0) month.format(time(epoch)) else "日期未知"
                "$folder/$leaf"
            }
            TYPE -> {
                val extension = leaf.substringAfterLast('.', "").uppercase(Locale.ROOT)
                    .takeIf { it.length in 1..20 && it.all(Char::isLetterOrDigit) } ?: "其他"
                "$extension/$leaf"
            }
            RUN -> "${run.format(time(runAt))}/$path"
        }
    }

    companion object {
        private val month = DateTimeFormatter.ofPattern("yyyy/MM", Locale.ROOT)
        private val run = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
    }
}

data class RuleFilter(
    val kinds: Set<FileKind> = FileKind.entries.toSet(),
    val minKb: Int = 0,
    val ageDays: Int = 0,
    val excludes: String = "",
    val suffixes: String = ""
) {
    private val extensions = suffixes.split(',', '，', '\n')
        .map { it.trim().lowercase(Locale.ROOT).removePrefix("*").trimStart('.') }.filter(String::isNotEmpty)
    private val exclusions = excludes.split(',', '，', '\n')
        .map { it.trim().trim('/').lowercase(Locale.ROOT).removePrefix("*") }.filter { it.isNotBlank() }
    val active get() = kinds.size != FileKind.entries.size || minKb > 0 || ageDays > 0 || exclusions.isNotEmpty() || extensions.isNotEmpty()

    fun accepts(path: String, size: Long, modifiedAt: Long, now: Long, kind: FileKind = FileKind.of(path)) =
        exclusionReason(path, size, modifiedAt, now, kind) == null

    fun exclusionReason(path: String, size: Long, modifiedAt: Long, now: Long,
                        kind: FileKind = FileKind.of(path)): String? {
        if (kind !in kinds) return "类型已排除"
        if (exclusions.isNotEmpty() || extensions.isNotEmpty()) {
            val lower = path.lowercase(Locale.ROOT)
            val folder = "/" + lower.substringBeforeLast('/', "") + "/"
            if (exclusions.any { folder.contains("/$it/") }) return "目录已排除"
            if (extensions.any { lower.endsWith(".$it") } ||
                exclusions.any { it.startsWith('.') && lower.endsWith(it) }) return "扩展名已排除"
        }
        if (minKb > 0 && size < minKb * 1024L) return "小于 $minKb KB"
        if (ageDays > 0 && (modifiedAt <= 0 || modifiedAt < now - ageDays * 86_400_000L)) return "超出时间范围"
        return null
    }
}

/** Stored per rule. Secret fields contain only Android Keystore-wrapped strings. */
data class SyncRuleOptions(
    val name: String = "",
    val archived: Boolean = false,
    val frequency: RuleFrequency = RuleFrequency.GLOBAL,
    val days: Set<Int> = (1..7).toSet(),
    val times: List<String> = listOf("22:00"),
    val network: RuleNetwork = RuleNetwork.ANY,
    val ssid: String = "",
    val instant: Boolean = false,
    val charging: Boolean = false,
    val vpn: Boolean = false,
    val roaming: Boolean = false,
    val filter: RuleFilter = RuleFilter(),
    val ignoreRemoved: Boolean = false,
    val propagate: Boolean = true,
    val archive: ArchiveMode = ArchiveMode.ORIGINAL,
    val priority: RulePriority = RulePriority.NORMAL,
    val batch: Boolean = true,
    val notify: RuleNotice = RuleNotice.ALWAYS,
    val aiOnly: Boolean = false,
    val encryptedHook: String = "",
    val encryptionKey: String = "",
    val invalid: Boolean = false
) {
    fun validate(): String? = when {
        invalid -> "规则配置损坏，请重新配置"
        days.isEmpty() || days.any { it !in 1..7 } -> "请至少选择一天"
        times.size !in 1..8 || times.any { runCatching { LocalTime.parse(it) }.isFailure } -> "请选择有效的执行时间点"
        frequency != RuleFrequency.MANUAL && network == RuleNetwork.SSID && ssid.isBlank() -> "请填写 Wi-Fi 名称"
        filter.kinds.isEmpty() -> "请至少选择一种文件类型"
        filter.minKb !in 0..999999 || filter.ageDays !in setOf(0, 7, 30) -> "请检查文件大小和时间范围"
        else -> null
    }

    fun encode(): String = JSONObject().apply {
        put("name", name)
        put("archived", archived)
        put("frequency", frequency.name)
        put("days", JSONArray(days.toList()))
        put("times", JSONArray(times))
        put("network", network.name)
        put("ssid", ssid)
        put("instant", instant)
        put("charging", charging)
        put("vpn", vpn)
        put("roaming", roaming)
        put("kinds", JSONArray(filter.kinds.map { it.name }))
        put("minKb", filter.minKb)
        put("age", filter.ageDays)
        put("exclude", filter.excludes)
        put("suffix", filter.suffixes)
        put("ignoreRemoved", ignoreRemoved)
        put("propagate", propagate)
        put("archive", archive.name)
        put("priority", priority.name)
        put("batch", batch)
        put("notify", notify.name)
        put("aiOnly", aiOnly)
        put("hook", encryptedHook)
        put("key", encryptionKey)
        put("invalid", invalid)
    }.toString()

    companion object {
        fun decode(raw: String): SyncRuleOptions = runCatching {
            val json = JSONObject(raw)
            fun <T> list(key: String, fallback: List<T>, read: (JSONArray, Int) -> T): List<T> {
                if (!json.has(key)) return fallback
                val array = json.getJSONArray(key)
                return List(array.length()) { read(array, it) }
            }
            with(json) {
                SyncRuleOptions(
                    name = optString("name"), archived = optBoolean("archived"),
                    frequency = RuleFrequency.valueOf(optString("frequency", "GLOBAL")),
                    days = list("days", (1..7).toList()) { a, i -> a.getInt(i) }.toSet(),
                    times = list("times", listOf("22:00")) { a, i -> a.getString(i) },
                    network = RuleNetwork.valueOf(optString("network", "ANY")), ssid = optString("ssid"),
                    instant = optBoolean("instant"), charging = optBoolean("charging"),
                    vpn = optBoolean("vpn"), roaming = optBoolean("roaming"),
                    filter = RuleFilter(
                        list("kinds", FileKind.entries) { a, i -> FileKind.valueOf(a.getString(i)) }.toSet(),
                        optInt("minKb", 0), optInt("age", 0), optString("exclude"), optString("suffix")
                    ),
                    ignoreRemoved = optBoolean("ignoreRemoved"), propagate = optBoolean("propagate", true),
                    archive = ArchiveMode.valueOf(optString("archive", "ORIGINAL")),
                    priority = RulePriority.valueOf(optString("priority", "NORMAL")), batch = optBoolean("batch", true),
                    notify = RuleNotice.valueOf(optString("notify", "ALWAYS")), aiOnly = optBoolean("aiOnly"),
                    encryptedHook = optString("hook"), encryptionKey = optString("key"), invalid = optBoolean("invalid")
                ).also { require(it.validate() == null) }
            }
        }.getOrElse { SyncRuleOptions(invalid = true, batch = false, frequency = RuleFrequency.MANUAL) }
    }
}
