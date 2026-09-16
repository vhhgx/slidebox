package com.local.slidebox.data.sync

object SyncScanSafety {
    fun <T> uniqueIndex(
        items: List<T>,
        keyOf: (T) -> String,
        sourceLabel: String
    ): Result<Map<String, T>> = runCatching {
        val indexed = LinkedHashMap<String, T>(items.size)
        items.forEach { item ->
            val key = keyOf(item)
            require(key.isNotBlank()) { "$sourceLabel 返回了空文件名或路径" }
            require(indexed.putIfAbsent(key, item) == null) {
                "$sourceLabel 中存在重复同步路径：$key"
            }
        }
        indexed
    }
}
