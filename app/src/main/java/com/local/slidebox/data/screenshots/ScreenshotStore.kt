package com.local.slidebox.data.screenshots

import android.content.Context
import android.net.Uri
import android.provider.MediaStore.Images.Media
import com.local.slidebox.PhotoSorterApp
import com.local.slidebox.data.sync.SyncRuleRemotePathValidator
import com.local.slidebox.data.sync.security.PasswordCipher
import com.local.slidebox.util.PermissionHelper
import java.util.UUID
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.withLock

class ScreenshotStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("screenshot_settings", Context.MODE_PRIVATE)
    val enabled = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            trySend(prefs.getBoolean("enabled", false))
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(prefs.getBoolean("enabled", false))
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun current(): ScreenshotConfig {
        // Read the confirmation, directory and account from the same preference snapshot.
        val snapshot = prefs.all
        fun str(key: String) = (snapshot[key] as? String).orEmpty()
        return ScreenshotConfig(
            enabled = snapshot["enabled"] == true,
            endpoint = str("endpoint"), model = str("model"), encryptedKey = str("key"),
            instructions = str("instructions").ifEmpty { ScreenshotConfig().instructions },
            tree = str("tree"), accountId = str("account"), remoteDirectory = str("directory"),
            confirmedTarget = str("confirmedTarget"),
            firstId = snapshot["firstId"] as? Long ?: 0L, since = snapshot["since"] as? Long ?: 0L,
            revision = str("revision"), customApi = snapshot["custom"] == true,
            rules = ArchiveRule.decode(str("rules")),
            delayMinutes = snapshot["delay"] as? Int ?: if (snapshot.containsKey("since")) 0 else 30,
            wifiOnly = snapshot["wifi"] == true,
            original = OriginalPolicy.valueOf(str("original").ifEmpty { "ASK" })
        )
    }

    fun credentials(draft: ScreenshotConfig, key: String, listing: Boolean = false): ScreenshotConfig {
        val url = ScreenshotPolicy.endpoint(draft.endpoint, draft.customApi)
        val old = current()
        val encrypted = when {
            key.isNotBlank() -> PasswordCipher().encrypt(key.trim())
            old.encryptedKey.isNotBlank() && ScreenshotPolicy.endpoint(old.endpoint, old.customApi) == url -> old.encryptedKey
            else -> ""
        }
        require(listing || draft.model.isNotBlank()) { "请填写支持图片的模型名称" }
        return draft.copy(endpoint = url, model = draft.model.trim(), encryptedKey = encrypted)
    }

    suspend fun save(draft: ScreenshotConfig, key: String) {
        val old = current()
        val cfg = if (draft.enabled || draft.endpoint.isNotBlank()) credentials(draft, key) else draft
        require(cfg.delayMinutes in -1..10080) { "处理延迟不能超过 7 天" }
        require(cfg.rules.all { it.name.isNotBlank() && it.prompt.isNotBlank() && it.days in 1..90 } &&
            cfg.rules.distinctBy { it.name }.size == cfg.rules.size) { "请检查分类名称、规则和天数" }
        if (cfg.enabled) {
            check(PermissionHelper.hasPhotoReadPermission(context)) { "请先允许访问全部照片" }
            require(cfg.instructions.isNotBlank()) { "请填写全局提示词" }
        }
        val fresh = cfg.enabled && (!old.enabled || cfg.endpoint != old.endpoint)
        val now = System.currentTimeMillis() / 1000
        val baseline = if (fresh) checkNotNull(context.contentResolver.query(Media.EXTERNAL_CONTENT_URI,
            arrayOf(Media._ID), null, null, "${Media._ID} DESC")).use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        } else old.firstId
        val repository = (context.applicationContext as PhotoSorterApp).syncRepository
        repository.accountMutationMutex.withLock {
            check(current().revision == draft.revision) { "设置已更新，请重新打开" }
            if (cfg.enabled) {
                if (cfg.rules.isEmpty()) validateDestination(cfg)
                cfg.rules.forEach {
                    when (it.action) {
                        ShotAction.COPY, ShotAction.UPLOAD -> validateDestination(it.destination(cfg))
                        ShotAction.MOVE -> require(com.local.slidebox.data.mediaDestinationPath(it.folder) != null &&
                            !ScreenshotPolicy.isScreenshotFolder(it.folder)) { "请选择独立的目标相册" }
                        else -> Unit
                    }
                }
            }
            persist(cfg, baseline, if (fresh) now else old.since)
        }
        ScreenshotScheduler.configure(context, cfg.enabled)
    }

    private suspend fun validateDestination(cfg: ScreenshotConfig) {
        if (cfg.accountId.isEmpty()) {
            check(context.contentResolver.persistedUriPermissions.any {
                it.uri == Uri.parse(cfg.tree) && it.isReadPermission && it.isWritePermission
            }) { "请重新选择可读写的文件夹" }
        } else {
            require('{' !in cfg.remoteDirectory && '}' !in cfg.remoteDirectory) { "请填写固定的远程目录" }
            SyncRuleRemotePathValidator.validate(cfg.remoteDirectory)?.let { error(it) }
            val account = (context.applicationContext as PhotoSorterApp).syncRepository.accountById(cfg.accountId)
            check(cfg.matchesTarget(account)) { "远端账号已变更，请重新确认截图归档目标" }
        }
    }

    private fun persist(cfg: ScreenshotConfig, baseline: Long, now: Long) {
        check(prefs.edit().putBoolean("enabled", cfg.enabled)
            .putBoolean("custom", cfg.customApi)
            .putString("rules", ArchiveRule.encode(cfg.rules)).putInt("delay", cfg.delayMinutes)
            .putBoolean("wifi", cfg.wifiOnly).putString("original", cfg.original.name)
            .putString("endpoint", cfg.endpoint).putString("model", cfg.model).putString("key", cfg.encryptedKey)
            .putString("instructions", cfg.instructions).putString("tree", cfg.tree)
            .putString("account", cfg.accountId).putString("directory", cfg.remoteDirectory.trim())
            .putString("confirmedTarget", cfg.confirmedTarget)
            .putLong("firstId", baseline).putLong("since", now)
            .putString("revision", UUID.randomUUID().toString()).commit())
    }

    fun forget() {
        check(prefs.edit().clear().commit())
        ScreenshotScheduler.configure(context, false)
    }
}
