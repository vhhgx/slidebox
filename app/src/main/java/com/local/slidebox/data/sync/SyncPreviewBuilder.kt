package com.local.slidebox.data.sync

object SyncPreviewBuilder {
    fun fromPlan(
        rules: List<SyncRule>,
        plan: SyncExecutionPlan,
        safetySettings: SyncSafetySettings = SyncSafetySettings.DEFAULT,
        conflictPolicies: Map<String, SyncConflictPolicy> = emptyMap()
    ): SyncPreview {
        val deletionGuard = SyncDeletionGuard.evaluate(plan, safetySettings)
        val rulesById = rules.associateBy { it.id }
        return SyncPreview(
            accountId = scopedAccountId(rules),
            targetId = scopedTargetId(rules),
            summary = plan.summary,
            operations = plan.operations,
            reviewedAlbums = plan.reviewedAlbums,
            skippedFiles = plan.skippedFiles,
            screenshotsToReview = plan.screenshotsToReview,
            warnings = plan.warnings + listOfNotNull(deletionGuard.warningText()),
            errors = plan.errors.map { it.format() },
            conflictItems = plan.oneWayConflicts + plan.operations
                .asSequence()
                .filter { it.type == SyncOperationType.CONFLICT_COPY }
                .map { operation ->
                    val rule = rules.firstOrNull { it.id == operation.ruleId }
                    SyncConflictItem(
                        ruleId = operation.ruleId,
                        accountId = operation.accountId,
                        accountName = operation.accountName ?: rule?.accountId,
                        targetId = operation.targetId,
                        targetName = operation.targetName,
                        displayName = operation.displayName,
                        relativePath = operation.sourcePath,
                        policy = SyncConflictSelection.resolve(
                            ruleId = operation.ruleId,
                            relativePath = operation.sourcePath ?: operation.displayName,
                            defaultPolicy = rule?.conflictPolicy ?: SyncConflictPolicy.KEEP_BOTH,
                            selections = conflictPolicies
                        )
                    )
                }
                .toList(),
            deletionItems = plan.operations
                .asSequence()
                .filter { operation ->
                    operation.type == SyncOperationType.TRASH_LOCAL ||
                        operation.type == SyncOperationType.TRASH_REMOTE
                }
                .map { operation ->
                    val rule = rulesById[operation.ruleId]
                    SyncDeletionItem(
                        ruleId = operation.ruleId,
                        accountId = operation.accountId,
                        accountName = operation.accountName,
                        targetId = operation.targetId,
                        targetName = operation.targetName,
                        side = when (operation.type) {
                            SyncOperationType.TRASH_REMOTE -> SyncTrashSide.REMOTE
                            SyncOperationType.TRASH_LOCAL -> if (rule?.targetType == SyncTargetType.LOCAL_DIRECTORY) {
                                SyncTrashSide.LOCAL_TREE
                            } else {
                                SyncTrashSide.LOCAL_MEDIA
                            }
                            else -> error("非回收操作不能生成删除清单")
                        },
                        displayName = operation.displayName,
                        sourcePath = operation.sourcePath ?: operation.displayName,
                        size = operation.size,
                        sourceModifiedAt = operation.sourceModifiedAt
                    )
                }
                .toList(),
            planFingerprint = SyncPlanFingerprint.from(plan),
            deletionGuard = deletionGuard
        )
    }

    fun failed(rules: List<SyncRule>, message: String): SyncPreview =
        SyncPreview(
            accountId = scopedAccountId(rules),
            targetId = scopedTargetId(rules),
            errors = listOf(message)
        )

    private fun scopedAccountId(rules: List<SyncRule>): String? =
        rules.firstOrNull()?.accountId?.takeIf { rules.map { rule -> rule.accountId }.distinct().size == 1 }

    private fun scopedTargetId(rules: List<SyncRule>): String? =
        rules.firstOrNull()?.targetId?.takeIf { rules.map { rule -> rule.targetId }.distinct().size == 1 }
}
