package com.local.slidebox.data.sync

data class SyncTrashFileExpectation(
    val size: Long,
    val modifiedAt: Long? = null,
    val hash: String? = null
) {
    fun verifyHash(read: () -> String) {
        if (hash != null) check(hash == read()) { "回收文件内容已变化，已停止永久清理" }
    }
}

fun trashFileIdentityError(
    actualSize: Long,
    actualModifiedAt: Long?,
    expectation: SyncTrashFileExpectation
): String? = when {
    actualSize != expectation.size ->
        "回收文件大小已变化（记录 ${expectation.size} 字节，当前 $actualSize 字节），已停止永久清理"
    expectation.modifiedAt != null && actualModifiedAt != expectation.modifiedAt ->
        "回收文件修改时间已变化，已停止永久清理"
    else -> null
}
