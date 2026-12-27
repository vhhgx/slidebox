package com.local.slidebox.data.screenshots

import java.time.Instant
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

enum class ShotAction(val label: String) {
    KEEP("保留"), MOVE("移到相册"), COPY("复制到文件夹"), UPLOAD("上传远端"), CLEAN("延迟清理")
}
enum class OriginalPolicy(val label: String) { ASK("批量确认"), KEEP("保留原图"), TRASH("自动回收") }

data class ArchiveRule(
    val name: String = "",
    val prompt: String = "",
    val action: ShotAction = ShotAction.KEEP,
    val folder: String = "",
    val account: String = "",
    val target: String = "",
    val original: OriginalPolicy = OriginalPolicy.ASK,
    val days: Int = 7
) {
    fun destination(cfg: ScreenshotConfig) = cfg.copy(
        tree = if (action == ShotAction.COPY) folder else "",
        accountId = if (action == ShotAction.UPLOAD) account else "",
        remoteDirectory = folder, confirmedTarget = target
    )

    companion object {
        fun encode(rules: List<ArchiveRule>) = JSONArray().apply {
            rules.forEach { r ->
                put(JSONObject().put("name", r.name).put("prompt", r.prompt).put("action", r.action.name)
                    .put("folder", r.folder).put("account", r.account).put("target", r.target)
                    .put("original", r.original.name).put("days", r.days))
            }
        }.toString()

        fun decode(value: String): List<ArchiveRule> {
            if (value.isEmpty()) return emptyList()
            val rows = JSONArray(value)
            return List(rows.length()) { i ->
                val o = rows.getJSONObject(i)
                ArchiveRule(o.getString("name"), o.getString("prompt"), ShotAction.valueOf(o.getString("action")),
                    o.getString("folder"), o.getString("account"), o.getString("target"),
                    OriginalPolicy.valueOf(o.getString("original")), o.getInt("days"))
            }
        }
    }
}

object ArchiveTiming {
    const val DAILY = -1
    fun due(added: Long, minutes: Int, zone: ZoneId = ZoneId.systemDefault()): Long {
        if (minutes != DAILY) return added + minutes.coerceAtLeast(0) * 60L
        val at = Instant.ofEpochSecond(added).atZone(zone)
        val next = at.toLocalDate().atTime(2, 0).atZone(zone)
        return (if (next.isAfter(at)) next else next.plusDays(1)).toEpochSecond()
    }
    fun label(minutes: Int) = when (minutes) {
        DAILY -> "每天凌晨 2 点"
        0 -> "截图后尽快处理"
        60 -> "截图后 1 小时"
        else -> "截图后 ${minutes} 分钟"
    }
}
