package com.local.slidebox.data.sync

data class SyncRuleHealthCheck(
    val warnings: List<String> = emptyList(),
    val errors: List<SyncPlanError> = emptyList()
)

object SyncRuleHealthChecker {
    fun check(
        rule: SyncRule,
        accountName: String? = null,
        hasPersistedLocalTreePermission: Boolean = true
    ): SyncRuleHealthCheck {
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<SyncPlanError>()

        when (rule.targetType) {
            SyncTargetType.ALBUM -> {
                if (rule.albumId.isNullOrBlank()) {
                    errors += ruleError(
                        rule = rule,
                        accountName = accountName,
                        message = "相册授权不可用，请刷新相册后重新配置规则"
                    )
                }
            }
            SyncTargetType.LOCAL_DIRECTORY -> {
                when {
                    rule.localTreeUri.isNullOrBlank() -> {
                        errors += ruleError(
                            rule = rule,
                            accountName = accountName,
                            message = "本地目录授权不可用，请重新授权目录"
                        )
                    }
                    !hasPersistedLocalTreePermission -> {
                        errors += ruleError(
                            rule = rule,
                            accountName = accountName,
                            message = "本地目录授权已失效，请重新授权目录"
                        )
                    }
                }
            }
        }

        SyncRuleRemotePathValidator.validate(rule.remotePath)?.let { message ->
            errors += ruleError(
                rule = rule,
                accountName = accountName,
                message = message,
                fileName = rule.remotePath
            )
        }

        if (rule.mode == SyncMode.REMOTE_TO_PHONE_MOVE) {
            warnings += formatRuleWarning(rule, accountName, "远程源文件只会在本地写入并校验成功后进入远程回收目录")
        }
        if (rule.mode == SyncMode.PHONE_TO_REMOTE_MOVE) {
            warnings += formatRuleWarning(rule, accountName, "本地源文件只会在所有目标账号上传并校验成功后进入系统回收站")
        }
        if (rule.mode == SyncMode.TWO_WAY) {
            warnings += formatRuleWarning(rule, accountName, "双端冲突策略：${rule.conflictPolicy.toDisplayLabel()}")
        }
        if (rule.mode.isBackupMode()) {
            warnings += formatRuleWarning(rule, accountName, "备份模式只复制新增或变化文件，不传播任何一侧的删除")
        }

        return SyncRuleHealthCheck(
            warnings = warnings.distinct(),
            errors = errors.distinct()
        )
    }

    private fun ruleError(
        rule: SyncRule,
        accountName: String?,
        message: String,
        fileName: String? = null
    ): SyncPlanError =
        SyncPlanError(
            accountId = rule.accountId,
            targetId = rule.targetId,
            ruleId = rule.id,
            operationType = null,
            fileName = fileName,
            message = message,
            accountName = accountName,
            targetName = rule.targetName
        )

    private fun formatRuleWarning(rule: SyncRule, accountName: String?, message: String): String {
        val context = listOfNotNull(
            rule.targetName.takeIf { it.isNotBlank() } ?: rule.targetId.takeIf { it.isNotBlank() },
            accountName?.takeIf { it.isNotBlank() } ?: rule.accountId.takeIf { it.isNotBlank() }
        ).joinToString(" · ")
        return "$context：$message"
    }
}
