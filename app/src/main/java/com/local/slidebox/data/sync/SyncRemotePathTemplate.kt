package com.local.slidebox.data.sync

import com.local.slidebox.data.sync.remote.normalizeRemotePath
import com.local.slidebox.data.sync.remote.hasUnsafeRemotePathSegments
import java.time.LocalDate

object SyncRemotePathTemplate {
    private val tokenPattern = Regex("\\{([A-Za-z][A-Za-z0-9_]*)\\}")
    private val allowedTokens = setOf("album", "target", "account", "date")

    fun hasTemplate(path: String): Boolean = path.contains('{') || path.contains('}')

    fun validate(template: String): String? {
        val trimmed = template.trim()
        if (trimmed.isBlank()) return "远程目录不能为空"
        val tokens = tokenPattern.findAll(trimmed).toList()
        val unknown = tokens.map { it.groupValues[1] }.firstOrNull { it !in allowedTokens }
        if (unknown != null) return "不支持的远程路径占位符：{$unknown}"
        val remainder = tokenPattern.replace(trimmed, "template")
        if ('{' in remainder || '}' in remainder) return "远程路径占位符格式不正确"
        return validateConcrete(remainder)
    }

    fun resolve(
        template: String,
        albumName: String,
        accountName: String,
        date: LocalDate = LocalDate.now()
    ): Result<String> {
        validate(template)?.let { return Result.failure(IllegalArgumentException(it)) }
        val values = mapOf(
            "album" to safeSegment(albumName),
            "target" to safeSegment(albumName),
            "account" to safeSegment(accountName),
            "date" to date.toString()
        )
        val resolved = tokenPattern.replace(template.trim()) { match -> values.getValue(match.groupValues[1]) }
        val concreteError = validateConcrete(resolved)
        if (concreteError != null) return Result.failure(IllegalArgumentException(concreteError))
        return Result.success(normalizeRemotePath(resolved))
    }

    fun inferDate(
        template: String,
        albumName: String,
        accountName: String,
        resolvedPath: String
    ): LocalDate? {
        if (!template.contains("{date}")) return null
        val values = mapOf(
            "album" to safeSegment(albumName),
            "target" to safeSegment(albumName),
            "account" to safeSegment(accountName)
        )
        val normalizedTemplate = normalizeRemotePath(template.trim())
        val pattern = StringBuilder("^")
        var cursor = 0
        var dateCaptureAdded = false
        tokenPattern.findAll(normalizedTemplate).forEach { match ->
            pattern.append(Regex.escape(normalizedTemplate.substring(cursor, match.range.first)))
            if (match.groupValues[1] == "date") {
                pattern.append(if (dateCaptureAdded) "[0-9]{4}-[0-9]{2}-[0-9]{2}" else "([0-9]{4}-[0-9]{2}-[0-9]{2})")
                dateCaptureAdded = true
            } else {
                pattern.append(Regex.escape(values[match.groupValues[1]] ?: match.groupValues[1]))
            }
            cursor = match.range.last + 1
        }
        pattern.append(Regex.escape(normalizedTemplate.substring(cursor)))
        pattern.append("(?:/.*)?$")
        val match = Regex(pattern.toString()).matchEntire(normalizeRemotePath(resolvedPath)) ?: return null
        return match.groupValues.getOrNull(1)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    }

    private fun validateConcrete(path: String): String? {
        val trimmed = path.trim()
        return when {
            hasUnsafeRemotePathSegments(trimmed) -> "远程路径不能包含 . 或 .. 相对路径段"
            RemoteTrashPath.isTrashPath(trimmed) -> "远程路径不能位于 .slidebox_trash 回收目录"
            else -> null
        }
    }

    private fun safeSegment(value: String): String = value
        .trim()
        .replace(Regex("[/\\\\]+"), "_")
        .replace(Regex("[\\u0000-\\u001F]"), "_")
        .trim('.', ' ')
        .ifBlank { "_" }
}
