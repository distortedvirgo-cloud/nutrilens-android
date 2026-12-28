package com.nutrilens.app.bg

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nutrilens.app.data.Backup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Локальные снимки живут в noBackupFilesDir. Внешнюю папку выбирает только пользователь. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        if (!enabled(context)) return@withContext Result.success()
        val prefs = preferences(context)
        try {
            // Повтор отправляет тот же снимок: недоступная внешняя папка
            // не должна за несколько минут вытеснить все локальные копии.
            val pending = prefs.getString("pending", null)
            val retryFile = if (runAttemptCount > 0 && pending != null) {
                Backup.localFiles(context).firstOrNull { it.name == pending }
                    ?: Backup.localFiles(context).firstOrNull()
            } else null
            val file = retryFile ?: Backup.createLocal(context)
            if (!enabled(context)) return@withContext Result.success()
            val tree = folder(context)
            if (tree != null) {
                prefs.edit().putString("pending", file.name).apply()
                copyToFolder(context, tree, file)
            }
            prefs.edit().remove("pending").remove("error").apply()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            prefs.edit().putString("error", "Не удалось завершить автокопирование. Проверьте свободное место и доступ к папке.").apply()
            if (runAttemptCount < 2) Result.retry() else {
                prefs.edit().remove("pending").apply()
                Result.failure()
            }
        }
    }

    companion object {
        private const val WORK = "nutrilens-backup"
        private const val PERMISSIONS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        private fun preferences(context: Context) = context.getSharedPreferences(WORK, Context.MODE_PRIVATE)

        fun enabled(context: Context) = preferences(context).getBoolean("enabled", true)

        fun folder(context: Context): Uri? = preferences(context).getString("tree", null)?.let(Uri::parse)

        fun lastError(context: Context): String? = preferences(context).getString("error", null)

        fun setFolder(context: Context, uri: Uri?) {
            val old = folder(context)
            if (old == uri) return
            if (uri != null) context.contentResolver.takePersistableUriPermission(uri, PERMISSIONS)
            preferences(context).edit().putString("tree", uri?.toString()).remove("error").apply()
            if (old != null) runCatching { context.contentResolver.releasePersistableUriPermission(old, PERMISSIONS) }
        }

        fun setEnabled(context: Context, enabled: Boolean) {
            preferences(context).edit().putBoolean("enabled", enabled).remove("pending").apply()
            schedule(context)
        }

        fun schedule(context: Context) {
            val manager = WorkManager.getInstance(context)
            if (!enabled(context)) {
                manager.cancelUniqueWork(WORK)
                return
            }
            val request = PeriodicWorkRequestBuilder<BackupWorker>(3, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresStorageNotLow(true).build())
                .build()
            manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        private fun copyToFolder(context: Context, tree: Uri, file: File) {
            val resolver = context.contentResolver
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val uri = checkNotNull(DocumentsContract.createDocument(resolver, parent, "application/zip", file.name))
            try {
                checkNotNull(resolver.openOutputStream(uri, "wt")).use { out ->
                    file.inputStream().use { input -> check(input.copyTo(out) == file.length()) }
                }
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                throw e
            }
        }
    }
}
