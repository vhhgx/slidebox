package com.local.slidebox.data.sync

object SyncProgressIdentity {
    fun accountDisplayName(accountId: String, accountNamesById: Map<String, String>): String =
        accountNamesById[accountId]?.takeIf { it.isNotBlank() } ?: accountId
}
