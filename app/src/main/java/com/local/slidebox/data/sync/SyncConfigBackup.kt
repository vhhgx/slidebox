package com.local.slidebox.data.sync

import android.util.AtomicFile
import androidx.room.withTransaction
import com.local.slidebox.PhotoSorterApp
import com.local.slidebox.data.db.*
import com.local.slidebox.data.sync.security.PasswordCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Device-local backup. Only allow-listed non-secret fields enter the JSON payload. */
internal data class SyncConfigSnapshot(
    val created: Long,
    val accounts: List<SyncAccountEntity>,
    val rules: List<SyncRule>,
    val schedule: SyncScheduleSettings,
    val safety: SyncSafetySettings,
    val advanced: SyncAdvanced
) {
    fun encode(): String {
        val accountRows = JSONArray()
        for (account in accounts) accountRows.put(JSONObject().apply {
            put("id", account.id)
            put("name", account.name)
            put("protocol", account.protocol)
            put("host", account.host)
            put("port", account.port)
            put("share", account.share)
            put("domain", account.domain)
            put("user", account.username)
            put("root", account.defaultRemoteRoot)
            put("created", account.createdAt)
        })
        val ruleRows = JSONArray()
        for (rule in rules) ruleRows.put(JSONObject().apply {
            put("id", rule.id)
            put("account", rule.accountId)
            put("target", rule.targetId)
            put("type", rule.targetType.name)
            put("targetName", rule.targetName)
            put("album", rule.albumId)
            put("local", rule.localRelativePath)
            put("tree", rule.localTreeUri)
            put("remote", rule.remotePath)
            put("mode", rule.mode.name)
            put("conflict", rule.conflictPolicy.name)
            put("options", rule.options.copy(
                encryptionKey = if (rule.options.encryptionKey.isEmpty()) "" else KEY_REQUIRED,
                encryptedHook = ""
            ).encode())
        })
        return JSONObject().apply {
            put("version", 1)
            put("created", created)
            put("accounts", accountRows)
            put("rules", ruleRows)
            put("interval", schedule.interval.minutes)
            put("wifiOnly", schedule.wifiOnly)
            put("chargingOnly", schedule.chargingOnly)
            put("guard", safety.deletionGuardEnabled)
            put("count", safety.maxDeleteCount)
            put("percent", safety.maxDeletePercent)
            put("retention", safety.trashRetention.days)
            put("trigger", advanced.trigger.name)
            put("action", advanced.action.name)
            put("ssid", advanced.wifi)
            put("workers", advanced.workers)
        }.toString()
    }

    companion object {
        const val KEY_REQUIRED = "needs-recovery-key"
        fun decode(json: String): SyncConfigSnapshot = with(JSONObject(json)) {
            require(getInt("version") == 1) { "备份版本不支持" }
            val time = getLong("created")
            fun JSONObject.optional(name: String) = if (isNull(name)) null else getString(name)
            fun <T> rows(key: String, read: JSONObject.() -> T): List<T> {
                val array = getJSONArray(key)
                return List(array.length()) { array.getJSONObject(it).read() }
            }
            val accounts = rows("accounts") {
                SyncAccountEntity(getString("id"), getString("name"), SyncProtocol.valueOf(getString("protocol")).name,
                    getString("host"), getInt("port"), optional("share"), optional("domain"), getString("user"),
                    "", optional("root"), getLong("created"), time)
            }
            val rules = rows("rules") {
                SyncRule(getString("id"), getString("account"), getString("target"), SyncTargetType.valueOf(getString("type")),
                    getString("targetName"), optional("album"), optional("local"), optional("tree"), getString("remote"),
                    SyncMode.valueOf(getString("mode")), SyncConflictPolicy.valueOf(getString("conflict")),
                    enabled = false, lastSyncAt = null, options = SyncRuleOptions.decode(getString("options")))
            }
            require(rules.all { rule -> accounts.any { it.id == rule.accountId } && !rule.options.invalid }) {
                "备份中有不可用的规则，已停止恢复"
            }
            SyncConfigSnapshot(time, accounts, rules,
                SyncScheduleSettings(SyncInterval.fromMinutes(getInt("interval")), getBoolean("wifiOnly"), getBoolean("chargingOnly")),
                SyncSafetySettings(getBoolean("guard"), getInt("count"), getInt("percent"),
                    SyncTrashRetention.fromDays(getInt("retention"))).normalized(),
                SyncAdvanced(false, EventTrigger.valueOf(getString("trigger")), EventAction.valueOf(getString("action")),
                    getString("ssid"), getInt("workers").also { require(it in transferCounts) { "无效的传输数量" } }))
        }
    }
}

internal object SyncConfigBackup {
    private val mutex = Mutex()
    private fun file(app: PhotoSorterApp) = AtomicFile(File(app.noBackupFilesDir, "sync-configuration.sbx"))

    suspend fun create(app: PhotoSorterApp): SyncConfigSnapshot = withContext(Dispatchers.IO) {
        mutex.withLock {
            val db = app.database
            val (accounts, rules) = db.withTransaction {
                db.syncAccountDao().getAccounts().map { it.copy(encryptedPassword = "") } to
                    db.syncRuleDao().allRules().map { it.toModel() }
            }
            check(rules.none { it.options.invalid }) { "请先修复异常规则，再备份配置" }
            val snapshot = SyncConfigSnapshot(System.currentTimeMillis(), accounts, rules,
                SyncScheduler.getScheduleSettings(app), SyncSafetyPreferences.get(app), SyncPreferences.get(app))
            val encoded = snapshot.encode()
            val clean = SyncConfigSnapshot.decode(encoded)
            val bytes = PasswordCipher().encrypt(encoded).toByteArray()
            val file = file(app)
            val output = file.startWrite()
            try {
                output.write(bytes)
                file.finishWrite(output)
            } catch (error: Throwable) {
                file.failWrite(output)
                throw error
            }
            clean
        }
    }

    suspend fun read(app: PhotoSorterApp): SyncConfigSnapshot? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!file(app).baseFile.exists()) return@withLock null
            val json = PasswordCipher().decrypt(String(file(app).readFully()))
            require(json.isNotEmpty()) { "无法在此设备解密备份" }
            SyncConfigSnapshot.decode(json)
        }
    }

    suspend fun restore(app: PhotoSorterApp, snapshot: SyncConfigSnapshot) = withContext(Dispatchers.IO) {
        app.syncRepository.exclusiveConfiguration {
            val db = app.database
            val accountDao = db.syncAccountDao()
            val ruleDao = db.syncRuleDao()
            val cipher = PasswordCipher()
            SyncScheduler.setEnabled(app, false)
            SyncPreferences.edit(app) { snapshot.advanced.copy(automation = false, debug = it.debug) }
            SyncScheduler.setScheduleSettings(app, snapshot.schedule)
            db.withTransaction {
                val mapped = snapshot.accounts.associate { saved ->
                    val old = accountDao.getAccount(saved.id)
                    // Never attach credentials to a changed endpoint, share, protocol or login.
                    val same = old != null && old.sameLogin(saved)
                    val id = if (old == null || same) saved.id else UUID.randomUUID().toString()
                    accountDao.upsert(saved.copy(id = id,
                        encryptedPassword = if (same) old!!.encryptedPassword else "", updatedAt = System.currentTimeMillis()))
                    saved.id to id
                }
                val existing = ruleDao.allRules().map { it.toModel() }.associateBy { it.id }
                val reverting = snapshot.rules.mapTo(hashSetOf()) { it.id }
                for (rule in existing.values.filterNot { it.id in reverting }) {
                    ruleDao.upsert(rule.copy(enabled = false, options = rule.options.copy(archived = true)).toEntity())
                }
                for (saved in snapshot.rules) {
                    val old = existing[saved.id]
                    val account = mapped.getValue(saved.accountId)
                    val same = old != null && old.sameLocation(saved) && old.accountId == account
                    val key = when {
                        saved.options.encryptionKey.isEmpty() -> ""
                        same && !old?.options?.encryptionKey.isNullOrBlank() &&
                            cipher.decrypt(old!!.options.encryptionKey).isNotBlank() -> old.options.encryptionKey
                        else -> SyncConfigSnapshot.KEY_REQUIRED
                    }
                    val restored = saved.copy(accountId = account, enabled = false, options = saved.options.copy(
                        encryptionKey = key, encryptedHook = if (same) old!!.options.encryptedHook else ""
                    ))
                    db.syncTargetDao().upsert(restored.toDraft().target.toEntity())
                    val reset = old == null || restored.needsNewSnapshot(old)
                    ruleDao.upsertResettingState(restored.copy(lastSyncAt = if (reset) null else old?.lastSyncAt).toEntity(), reset)
                }
            }
            SyncSafetyPreferences.set(app, snapshot.safety)
            db.syncTrashDao().updateActiveRetention(snapshot.safety.trashRetention.days * 86_400_000L)
        }
    }

    private fun SyncAccountEntity.sameLogin(other: SyncAccountEntity) =
        host == other.host && port == other.port && protocol == other.protocol && share == other.share &&
            domain == other.domain && username == other.username
}
