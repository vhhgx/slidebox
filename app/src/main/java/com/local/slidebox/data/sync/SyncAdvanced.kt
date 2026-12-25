package com.local.slidebox.data.sync

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

private val Context.advancedStore by preferencesDataStore(name = "sync_advanced")

internal enum class EventTrigger(val label: String) {
    WIFI("连上家庭 Wi-Fi"), CHARGING("开始充电"), OPEN("打开 Slidebox")
}

internal enum class EventAction(val label: String) {
    CHECK("检查已启用规则"), BACKUP("备份同步配置"), REMIND("提醒预览变化")
}

internal const val DEFAULT_TRANSFER_COUNT = 3
internal val transferCounts = 1..4

internal data class SyncAdvanced(
    val automation: Boolean = false,
    val trigger: EventTrigger = EventTrigger.WIFI,
    val action: EventAction = EventAction.CHECK,
    val wifi: String = "",
    val workers: Int = DEFAULT_TRANSFER_COUNT,
    val debug: Boolean = false
) {
    val enabled get() = automation && (trigger != EventTrigger.WIFI || wifi.isNotBlank())
}

/** Access to sync screens. A backup never includes the PIN verifier or the attempt counter. */
internal object SyncPreferences {
    private val automatic = booleanPreferencesKey("auto")
    private val whenKey = stringPreferencesKey("trigger")
    private val actionKey = stringPreferencesKey("action")
    private val network = stringPreferencesKey("ssid")
    private val count = intPreferencesKey("workers")
    private val logging = booleanPreferencesKey("diagnostics")
    private val verifier = stringPreferencesKey("pin_verifier")
    private val tries = intPreferencesKey("tries")
    private val nextTry = longPreferencesKey("retry_at")

    private fun Preferences.advanced() = SyncAdvanced(
        automation = this[automatic] ?: false,
        trigger = EventTrigger.entries.find { it.name == this[whenKey] } ?: EventTrigger.WIFI,
        action = EventAction.entries.find { it.name == this[actionKey] } ?: EventAction.CHECK,
        wifi = this[network].orEmpty(),
        workers = this[count]?.takeIf { it in transferCounts } ?: DEFAULT_TRANSFER_COUNT,
        debug = this[logging] ?: false
    )

    fun observe(context: Context) = context.advancedStore.data.map { it.advanced() }.distinctUntilChanged()
    suspend fun get(context: Context) = observe(context).first()
    suspend fun edit(context: Context, change: (SyncAdvanced) -> SyncAdvanced) {
        context.advancedStore.edit { data ->
            val value = change(data.advanced())
            require(value.workers in transferCounts)
            data[automatic] = value.automation
            data[whenKey] = value.trigger.name
            data[actionKey] = value.action.name
            data[network] = value.wifi
            data[count] = value.workers
            data[logging] = value.debug
        }
    }

    fun pinEnabled(context: Context) = context.advancedStore.data.map { !it[verifier].isNullOrBlank() }.distinctUntilChanged()

    suspend fun enablePin(context: Context, pin: String) {
        val encoded = withContext(Dispatchers.Default) { PinVerifier.create(pin) }
        context.advancedStore.edit {
            require(it[verifier].isNullOrBlank()) { "访问 PIN 已设置" }
            it[verifier] = encoded
            it.remove(tries)
            it.remove(nextTry)
        }
    }

    suspend fun checkPin(context: Context, pin: String, disable: Boolean): String? {
        var error: String? = null
        context.advancedStore.edit { data ->
            val now = System.currentTimeMillis()
            val wait = (data[nextTry] ?: 0L) - now
            if (wait in 1..300_000L) {
                error = "请在 ${(wait + 999) / 1000} 秒后重试"
                return@edit
            }
            val verifierValue = data[verifier] ?: return@edit
            if (withContext(Dispatchers.Default) { PinVerifier.verify(verifierValue, pin) }) {
                if (disable) data.remove(verifier)
                data.remove(tries)
                data.remove(nextTry)
            } else {
                val attempts = (data[tries] ?: 0) + 1
                data[tries] = attempts
                val waitSeconds = when { attempts >= 10 -> 300; attempts >= 5 -> 30; else -> 0 }
                data[nextTry] = now + waitSeconds * 1000L
                error = if (waitSeconds > 0) "PIN 不正确，请在 $waitSeconds 秒后重试" else "PIN 不正确"
            }
        }
        return error
    }
}

internal object PinVerifier {
    private const val ROUNDS = 210_000
    fun create(pin: String): String {
        require(pin.length in 4..12 && pin.all { it in '0'..'9' })
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val encoder = Base64.getEncoder()
        return encoder.encodeToString(salt) + ":" + encoder.encodeToString(derive(pin, salt))
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ROUNDS, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    fun verify(stored: String, pin: String): Boolean = runCatching {
        val (salt, proof) = stored.split(':', limit = 2)
        val decoder = Base64.getDecoder()
        MessageDigest.isEqual(decoder.decode(proof), derive(pin, decoder.decode(salt)))
    }.getOrDefault(false)
}
