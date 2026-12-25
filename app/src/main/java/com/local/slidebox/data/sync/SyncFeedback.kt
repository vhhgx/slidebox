package com.local.slidebox.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.local.slidebox.PhotoSorterApp
import com.local.slidebox.data.db.toModel
import com.local.slidebox.data.sync.security.PasswordCipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal object SyncFeedback {
    fun endpoint(url: String) = url.toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.fragment == null
    }

    // Only aggregate this rule's completed operations. A callback must never disclose
    // the other rules in a batch, even when they all belong to the same user.
    fun payload(result: SyncRunResult, ruleId: String): String {
        val completed = result.operationResults.asSequence()
            .filter { it.operation.ruleId == ruleId && it.status == SyncOperationStatus.SUCCESS }
            .map { it.operation.type }.groupingBy { it }.eachCount()
        return JSONObject().apply {
            put("status", if (result.message == "同步已取消") "CANCELLED" else result.status.name)
            put("uploads", completed[SyncOperationType.UPLOAD_LOCAL_TO_REMOTE] ?: 0)
            put("downloads", completed[SyncOperationType.DOWNLOAD_REMOTE_TO_LOCAL] ?: 0)
            put("localTrash", completed[SyncOperationType.TRASH_LOCAL] ?: 0)
            put("remoteTrash", completed[SyncOperationType.TRASH_REMOTE] ?: 0)
        }.toString()
    }

    fun hookId(ciphertext: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(ciphertext.toByteArray())

    suspend fun record(context: Context, rules: List<SyncRule>, result: SyncRunResult, elapsed: Long) {
        val app = context.applicationContext as? PhotoSorterApp ?: return
        try {
            SyncDiagnostics.record(app, result, elapsed)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Diagnostic storage failure must never turn a completed transfer into a retry.
        }
        for (rule in rules) {
            if (rule.options.encryptedHook.isBlank()) continue
            val request = OneTimeWorkRequestBuilder<SyncFeedbackWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(
                    "rule" to rule.id, "config" to hookId(rule.options.encryptedHook),
                    "result" to payload(result, rule.id)
                )).build()
            WorkManager.getInstance(app).enqueue(request)
        }
    }
}

/** Resolve the URL only when sending. A removed or changed hook invalidates queued work. */
class SyncFeedbackWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as? PhotoSorterApp ?: return@withContext Result.failure()
        val id = inputData.getString("rule") ?: return@withContext Result.failure()
        val body = inputData.getString("result") ?: return@withContext Result.failure()
        val rule = app.database.syncRuleDao().getRuleById(id)?.toModel() ?: return@withContext Result.success()
        val hook = rule.options.encryptedHook
        if (rule.options.archived || hook.isBlank() ||
            !SyncFeedback.hookId(hook).contentEquals(inputData.getByteArray("config"))) {
            return@withContext Result.success()
        }
        val url = SyncFeedback.endpoint(PasswordCipher().decrypt(hook)) ?: return@withContext Result.failure()
        val request = Request.Builder().url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        try {
            client.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> Result.success()
                    response.code >= 500 || response.code == 429 -> retryLater()
                    else -> Result.failure()
                }
            }
        } catch (_: IOException) {
            retryLater()
        }
    }

    private fun retryLater() = if (runAttemptCount < 2) Result.retry() else Result.failure()

    private companion object {
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(15, TimeUnit.SECONDS).build()
    }
}
