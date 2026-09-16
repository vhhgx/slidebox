package com.local.slidebox.data.sync

object SyncRuleErrorFormatter {
    fun format(
        rule: SyncRule,
        accountNamesById: Map<String, String>,
        message: String
    ): String {
        val context = listOf(
            rule.targetName.takeIf { it.isNotBlank() } ?: rule.targetId,
            SyncProgressIdentity.accountDisplayName(rule.accountId, accountNamesById)
        ).joinToString(" · ")
        return "$context：$message"
    }
}
