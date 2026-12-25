package com.local.slidebox.data.sync

data class SyncRemoteEndpointIdentity(
    val protocol: SyncProtocol,
    val host: String,
    val port: Int,
    val share: String?,
    val domain: String?,
    val username: String
) {
    companion object {
        fun from(draft: SyncAccountDraft): SyncRemoteEndpointIdentity = SyncRemoteEndpointIdentity(
            protocol = draft.protocol,
            host = if (draft.protocol == SyncProtocol.WEBDAV) draft.host.trim() else draft.host.trim().lowercase(),
            port = draft.port,
            share = draft.share?.trim()?.takeIf { it.isNotEmpty() },
            domain = draft.domain?.trim()?.takeIf { it.isNotEmpty() },
            username = draft.username.trim()
        )

        fun from(account: SyncAccount): SyncRemoteEndpointIdentity = SyncRemoteEndpointIdentity(
            protocol = account.protocol,
            host = if (account.protocol == SyncProtocol.WEBDAV) account.host.trim() else account.host.trim().lowercase(),
            port = account.port,
            share = account.share?.trim()?.takeIf { it.isNotEmpty() },
            domain = account.domain?.trim()?.takeIf { it.isNotEmpty() },
            username = account.username.trim()
        )
    }
}

object SyncAccountMutationPolicy {
    fun screenshotBlockingReason(accountId: String, screenshotAccountId: String?): String? =
        if (accountId == screenshotAccountId) {
            "截图归档正在使用该账号，请先关闭截图归档或保存其他归档目标，再修改服务器身份或删除账号"
        } else null

    fun blockingReason(
        existing: SyncAccount,
        proposed: SyncAccount,
        rules: List<SyncRule>,
        protectedRemoteTrashCount: Int,
        screenshotAccountId: String? = null
    ): String? {
        val endpointChanged = SyncRemoteEndpointIdentity.from(existing) !=
            SyncRemoteEndpointIdentity.from(proposed)
        if (endpointChanged && protectedRemoteTrashCount > 0) {
            return "该账号还有 $protectedRemoteTrashCount 个受保护的 NAS 回收项目，不能修改服务器身份"
        }
        if (endpointChanged && rules.isNotEmpty()) {
            return "该账号已有同步规则；请先删除这些规则，再修改服务器、共享、域或用户名"
        }
        if (endpointChanged) {
            screenshotBlockingReason(existing.id, screenshotAccountId)?.let { return it }
        }
        val accountNameChangesResolvedPaths = existing.name.trim() != proposed.name.trim() &&
            rules.any { it.remotePath.contains("{account}") }
        if (accountNameChangesResolvedPaths) {
            return "账号名称被同步路径模板 {account} 使用；请先删除相关规则，再修改名称"
        }
        return null
    }
}
