package com.local.slidebox.data.sync

object SyncMoveTrashPlanner {
    fun commonPhotoIds(uploadedIdsByRule: List<Set<Long>>, expectedRuleCount: Int): Set<Long> =
        commonUploadedKeys(uploadedIdsByRule, expectedRuleCount)

    fun commonLocalPaths(uploadedPathsByRule: List<Set<String>>, expectedRuleCount: Int): Set<String> =
        commonUploadedKeys(uploadedPathsByRule, expectedRuleCount)

    private fun <T> commonUploadedKeys(uploadedByRule: List<Set<T>>, expectedRuleCount: Int): Set<T> {
        if (expectedRuleCount <= 0 || uploadedByRule.size < expectedRuleCount) return emptySet()
        return uploadedByRule.take(expectedRuleCount).reduceOrNull { acc, keys -> acc intersect keys }.orEmpty()
    }
}
