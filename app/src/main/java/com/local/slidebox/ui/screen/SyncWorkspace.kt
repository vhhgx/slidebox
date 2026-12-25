package com.local.slidebox.ui.screen

import android.net.Uri
import androidx.compose.runtime.*
import com.local.slidebox.data.sync.*
import com.local.slidebox.viewmodel.SyncSettingsUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class SyncPage { RULES, ACCOUNTS, LOGS, TRASH, ARCHIVED }

internal enum class Panel {
    ACCOUNT, ACCOUNT_INFO, DELETE_ACCOUNT, ACCOUNT_ROOT, BROWSE,
    RELATED, BASIC, DETAIL, MODE, LOCAL, REMOTE, PLAN, FILTER, POLICY, SORT, EXTRAS,
    ARCHIVE, MANAGE_ARCHIVE, DELETE_RULE, SAVE_RUN, GLOBAL, AUTOMATION, BACKUP, RESTORE_CONFIG, SECURITY, RECOVERY,
    LIVE, CONFLICT, RESULT
}

/** Unsaved credentials and typed recovery keys must never be saved to a Bundle. */
internal class AccountEditor(val original: SyncAccount?) {
    var protocol by mutableStateOf(original?.protocol ?: SyncProtocol.SMB)
    var name by mutableStateOf(original?.name.orEmpty())
    var host by mutableStateOf(original?.host.orEmpty())
    var port by mutableStateOf((original?.port ?: protocol.defaultPort).toString())
    var username by mutableStateOf(original?.username.orEmpty())
    var password by mutableStateOf(original?.password.orEmpty())
        private set
    private var passwordEndpoint by mutableStateOf(original?.let { SyncRemoteEndpointIdentity.from(it) })
    var domain by mutableStateOf(original?.domain.orEmpty())
    var share by mutableStateOf(original?.share.orEmpty())
    var root by mutableStateOf(original?.defaultRemoteRoot ?: "/")

    fun draft() = SyncAccountDraft(original?.id, name, protocol, host, port.toIntOrNull() ?: 0,
        share.takeIf { protocol == SyncProtocol.SMB }, domain.takeIf { protocol == SyncProtocol.SMB },
        username, password, passwordEndpoint, root)

    fun changePassword(value: String) {
        password = value
        passwordEndpoint = if (value.isEmpty()) null else SyncRemoteEndpointIdentity.from(draft())
    }

    fun clearStalePassword() {
        if (!draft().credentialsMatch()) changePassword("")
    }

    fun select(choice: SyncProtocol) {
        if (choice == protocol) return
        protocol = choice
        port = choice.defaultPort.toString()
    }

    fun changeHost(address: String) {
        host = address
        if (protocol == SyncProtocol.WEBDAV) {
            val uri = Uri.parse(if ("://" in address) address else "https://$address")
            port = when {
                uri.port > 0 -> uri.port.toString()
                address.startsWith("http://", true) && port == "443" -> "80"
                address.startsWith("https://", true) && port == "80" -> "443"
                else -> port
            }
        }
    }
}

internal class RuleEditor(
    val original: SyncRule?,
    initialAccount: SyncAccount?,
    initialTarget: SyncTarget?,
    val copyOf: SyncRule? = null
) {
    private val source = original ?: copyOf
    var accountId by mutableStateOf(source?.accountId ?: initialAccount?.id.orEmpty())
    var target by mutableStateOf(source?.toDraft()?.target ?: initialTarget)
    var remotePath by mutableStateOf(source?.remotePath ?: initialAccount?.defaultRemoteRoot ?: "/")
    var mode by mutableStateOf(source?.mode ?: SyncMode.PHONE_TO_REMOTE_BACKUP)
    var policy by mutableStateOf(source?.conflictPolicy ?: SyncConflictPolicy.KEEP_BOTH)
    var enabled by mutableStateOf(original?.active ?: true)
    var options by mutableStateOf(when {
        copyOf != null -> copyOf.options.copy(name = "${copyOf.displayName} 副本", archived = false)
        original?.options?.invalid == true -> SyncRuleOptions(name = original.displayName,
            frequency = RuleFrequency.MANUAL, batch = false, propagate = false)
        original != null -> original.options.copy(name = original.displayName)
        else -> SyncRuleOptions(name = initialTarget?.let { "${it.name}备份" }.orEmpty(),
            filter = RuleFilter(if (initialTarget?.type == SyncTargetType.ALBUM) setOf(FileKind.IMAGE) else FileKind.entries.toSet()),
            propagate = false)
    })
    var residentOverride by mutableStateOf<Boolean?>(null)
    val name get() = options.name.ifBlank { target?.name ?: "未命名规则" }
    val screenshot get() = target?.type == SyncTargetType.ALBUM &&
        (com.local.slidebox.data.screenshots.ScreenshotPolicy.isScreenshotFolder(target?.relativePath) ||
            target?.name?.contains("截图") == true)

    fun selectAccount(account: SyncAccount, path: String = account.defaultRemoteRoot ?: "/") {
        accountId = account.id
        remotePath = path
    }

    fun chooseMode(choice: SyncMode) {
        mode = choice
        options = options.copy(
            archive = if (choice == SyncMode.TWO_WAY) ArchiveMode.ORIGINAL else options.archive,
            aiOnly = choice == SyncMode.PHONE_TO_REMOTE_BACKUP && options.aiOnly,
            encryptionKey = if (choice == SyncMode.PHONE_TO_REMOTE_BACKUP) options.encryptionKey else "",
            instant = options.instant && !choice.inbound && !choice.moving
        )
    }

    fun chooseTarget(value: SyncTarget) {
        if (target == null) {
            val f = options.filter
            options = options.copy(
                name = options.name.ifBlank { "${value.name}备份" },
                filter = if (!f.active && value.type == SyncTargetType.ALBUM) f.copy(kinds = setOf(FileKind.IMAGE)) else f
            )
        }
        target = value
        residentOverride = null
        if (!screenshot && options.aiOnly) options = options.copy(aiOnly = false)
    }

    fun draft(): SyncRuleDraft = SyncRuleDraft(
        accountId, requireNotNull(target), remotePath, mode, policy, enabled, original?.id, options.copy(name = name)
    )

    fun validation(): String? = when {
        accountId.isBlank() -> "请选择远端账号"
        target == null -> "请选择手机目录"
        options.name.isBlank() -> "请填写规则名称"
        enabled && options.encryptionKey == SyncConfigSnapshot.KEY_REQUIRED -> "请在高级选项中重新填写恢复密钥"
        else -> SyncRuleRemotePathValidator.validate(remotePath) ?: draft().asRule(original).validateOptions()
    }
}

internal class SyncWorkspace(accountsOnly: Boolean) {
    var page by mutableStateOf(if (accountsOnly) SyncPage.ACCOUNTS else SyncPage.RULES)
    val stack = mutableStateListOf<Panel>()
    val panel get() = stack.lastOrNull()
    var accountId by mutableStateOf("")
    var account by mutableStateOf(AccountEditor(null))
    var editor by mutableStateOf(RuleEditor(null, null, null))
    var conflict by mutableStateOf<SyncConflictItem?>(null)
    var browserAccount by mutableStateOf<SyncAccount?>(null)
    var associatedTarget by mutableStateOf<SyncTarget?>(null)
    var pendingTarget by mutableStateOf<SyncTarget?>(null)
    var backup by mutableStateOf<SyncConfigSnapshot?>(null)
    var busy by mutableStateOf(false)
    var inlineError by mutableStateOf<String?>(null)
    var inlineSuccess by mutableStateOf<String?>(null)

    fun push(panel: Panel) {
        if (!busy && panel != this.panel) {
            clearFeedback()
            stack.add(panel)
        }
    }
    fun clearFeedback() { inlineError = null; inlineSuccess = null }
    fun pop() {
        if (busy) return
        clearFeedback()
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
        if (Panel.ACCOUNT !in stack) account = AccountEditor(null)
        if (Panel.ACCOUNT_ROOT !in stack) browserAccount = null
    }
    fun close() {
        if (busy) return
        clearFeedback()
        stack.clear()
        browserAccount = null
        account = AccountEditor(null)
        pendingTarget = null
    }
    fun go(to: SyncPage) { close(); page = to }
    fun newAccount(existing: SyncAccount? = null) {
        account = AccountEditor(existing)
        push(Panel.ACCOUNT)
    }
    fun accountInfo(account: SyncAccount) {
        accountId = account.id
        push(Panel.ACCOUNT_INFO)
    }
    fun open(rule: SyncRule) {
        editor = RuleEditor(rule, null, null)
        push(Panel.DETAIL)
    }
    fun create(state: SyncSettingsUiState, target: SyncTarget? = null, preferred: SyncAccount? = null) {
        val account = preferred ?: state.accounts.firstOrNull()
        if (account == null) {
            pendingTarget = target
            newAccount()
            return
        }
        editor = RuleEditor(null, account, target)
        push(Panel.BASIC)
    }
}

internal val SyncMode.direction get() = when (this) {
    SyncMode.PHONE_TO_REMOTE_BACKUP -> "手机 → 远端"
    SyncMode.REMOTE_TO_PHONE_BACKUP -> "远端 → 手机"
    SyncMode.TWO_WAY -> "双向同步"
    SyncMode.PHONE_TO_REMOTE_MOVE -> "移至远端"
    SyncMode.REMOTE_TO_PHONE_MOVE -> "移至手机"
}
internal val SyncMode.symbol get() = when { this == SyncMode.TWO_WAY -> "↔"; inbound -> "←"; else -> "→" }

internal val SyncTarget.shortPath: String get() = "/" + (relativePath?.trim('/')
    ?: treeUri?.let { Uri.decode(it.substringAfterLast('/')).substringAfter(':') } ?: name)

internal fun SyncRuleOptions.schedule(mode: SyncMode, interval: SyncInterval) = when {
    mode.moving || frequency == RuleFrequency.MANUAL -> "仅手动"
    frequency == RuleFrequency.GLOBAL -> "每 ${interval.label}"
    frequency == RuleFrequency.DAILY -> "每天 ${times.joinToString("、")}"
    frequency == RuleFrequency.WEEKLY -> "周${days.sorted().joinToString("、") { "一二三四五六日"[it - 1].toString() }} ${times.joinToString("、")}"
    else -> frequency.label
} + if (instant && !mode.moving && frequency != RuleFrequency.MANUAL) " · 即时" else ""

internal fun syncDate(millis: Long, pattern: String = "MM-dd HH:mm"): String =
    SimpleDateFormat(pattern, Locale.CHINA).format(Date(millis))
