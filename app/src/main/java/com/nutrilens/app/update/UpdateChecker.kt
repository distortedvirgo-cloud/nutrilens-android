package com.nutrilens.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.nutrilens.app.net.AppNetwork
import com.nutrilens.app.net.retryRead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class ReleaseInfo(val version: String, val apkUrl: String, val notes: String)

object UpdateChecker {
    private val client get() = AppNetwork.client

    /** Релизы GitHub: 404 — релизов пока нет. */
    suspend fun checkLatest(repo: String): ReleaseInfo? = withContext(Dispatchers.IO) {
        val url = "https://api.github.com/repos/$repo/releases/latest"
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "NutriLensAndroid")
            .build()
        val body = retryRead {
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 404 -> null
                    response.code == 429 || (response.code == 403 && response.header("X-RateLimit-Remaining") == "0") ->
                        error("Лимит запросов GitHub, попробуйте позже")
                    !response.isSuccessful -> error("GitHub HTTP ${response.code}")
                    else -> response.body?.string() ?: error("Пустой ответ GitHub")
                }
            }
        } ?: return@withContext null
        val json = JSONObject(body)
        val version = json.optString("tag_name", "").removePrefix("v")
        val notes = json.optString("body", "")
        var apkUrl: String? = null
        val assets = json.optJSONArray("assets")
        if (assets != null) {
            // С 3.8 в релизе два APK: -arm64 и -arm32. Берём под свой процессор, иначе первый.
            val want = if (android.os.Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("arm64") == true) "-arm64" else "-arm32"
            val apks = (0 until assets.length()).map { assets.getJSONObject(it) }
                .filter { it.optString("name", "").endsWith(".apk") }
            val pick = apks.firstOrNull { it.optString("name", "").contains(want) } ?: apks.firstOrNull()
            apkUrl = pick?.optString("browser_download_url", "")?.ifEmpty { null }
        }
        ReleaseInfo(version, apkUrl ?: "", notes)
    }

    /** Сравнение версий "1.2.3": разбить по '.', сравнивать первые 3 числовых компонента (toIntOrNull ?: 0). true если latest > current. */
    fun isNewerVersion(latest: String, current: String): Boolean {
        val parse = { s: String ->
            val parts = s.split('.').map { it.toIntOrNull() ?: 0 }
            (parts + List(3) { 0 }).take(3)
        }
        val latestParts = parse(latest)
        val currentParts = parse(current)
        for (i in 0 until 3) {
            if (latestParts[i] > currentParts[i]) return true
            if (latestParts[i] < currentParts[i]) return false
        }
        return false
    }

    suspend fun downloadApk(context: Context, url: String, onProgress: (Int) -> Unit): File =
        withContext(Dispatchers.IO) {
            downloadApkTo(File(context.cacheDir, "updates"), url, onProgress) { client.newCall(it).execute() }
        }

    /** Докачиваем только с совпадающим сильным ETag. В установщик попадает лишь готовый файл. */
    internal suspend fun downloadApkTo(
        dir: File, url: String, onProgress: (Int) -> Unit, execute: (Request) -> Response
    ): File {
        dir.mkdirs()
        val target = File(dir, "nutrilens-update.apk")
        val part = File.createTempFile("update-", ".part", dir)
        var etag: String? = null
        var size = -1L
        try {
            retryRead {
                val offset = part.length().takeIf { etag != null } ?: 0L
                val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
                if (offset > 0) request.header("Range", "bytes=$offset-").header("If-Range", checkNotNull(etag))
                execute(request.build()).use { response ->
                    val body = response.body ?: error("Пустой ответ при загрузке APK")
                    val resume = response.code == 206
                    when (response.code) {
                        200 -> {
                            size = body.contentLength()
                            etag = response.header("ETag")?.takeIf { size > 0 && it.startsWith('"') }
                        }
                        206 -> check(offset > 0 && response.header("ETag") == etag &&
                            response.header("Content-Range") == "bytes $offset-${size - 1}/$size"
                        ) { "Сервер вернул другой фрагмент APK" }
                        else -> error("Загрузка APK: HTTP ${response.code}")
                    }
                    var total = if (resume) offset else 0L
                    var progress = if (size > 0) (total * 100 / size).toInt() else -1
                    onProgress(progress)
                    val input = body.byteStream()
                    java.io.FileOutputStream(part, resume).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            total += read
                            if (size > 0) {
                                check(total <= size) { "Неверный размер APK" }
                                val percent = (total * 100 / size).toInt()
                                if (percent != progress) {
                                    progress = percent
                                    onProgress(percent)
                                }
                            }
                        }
                    }
                    if (total == 0L || (size >= 0 && total != size)) throw EOFException("Загрузка APK прервалась")
                }
            }
            currentCoroutineContext().ensureActive()
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return target
        } finally {
            part.delete()
        }
    }

    /** PackageManager.canRequestPackageInstalls() (API 26+, minSdk 26 — без проверок версии). */
    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** Открыть настройки установки неизвестных приложений для нашего пакета: Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)), FLAG_ACTIVITY_NEW_TASK. */
    fun openInstallUnknownAppsSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:" + context.packageName)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Установка: Uri через androidx.core.content.FileProvider.getUriForFile(context, "com.nutrilens.app.fileprovider", file); Intent(Intent.ACTION_VIEW) с setDataAndType(uri, "application/vnd.android.package-archive"), addFlags(FLAG_GRANT_READ_URI_PERMISSION or FLAG_ACTIVITY_NEW_TASK); context.startActivity. */
    fun installApk(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "com.nutrilens.app.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
