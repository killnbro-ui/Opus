package com.opus.music.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.opus.music.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val version: String,
    val tagName: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkSizeBytes: Long
)

class AppUpdater(private val repoOwner: String = "killnbro-ui", private val repoName: String = "Opus") {
    private val http = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** True when the last checkForUpdate() could not reach GitHub (so "no update" isn't the same as "up to date"). */
    @Volatile var lastCheckFailed: Boolean = false
        private set

    /** Checks GitHub Releases for a newer Android APK release (tag android-v* or any release with an .apk asset). */
    suspend fun checkForUpdate(): AppUpdateInfo? = withContext(Dispatchers.IO) {
        lastCheckFailed = false
        try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repoOwner/$repoName/releases?per_page=15")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "OpusAndroid/${BuildConfig.VERSION_NAME}")
                .build()

            val body = http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    lastCheckFailed = true
                    return@withContext null
                }
                resp.body?.string() ?: run { lastCheckFailed = true; return@withContext null }
            }

            val arr = JSONArray(body)
            for (i in 0 until arr.length()) {
                val rel = arr.optJSONObject(i) ?: continue
                if (rel.optBoolean("draft", false)) continue
                val tag = rel.optString("tag_name", "")
                val assets = rel.optJSONArray("assets") ?: continue
                var apkUrl = ""
                var apkSize = 0L
                for (j in 0 until assets.length()) {
                    val a = assets.optJSONObject(j) ?: continue
                    val name = a.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = a.optString("browser_download_url", "")
                        apkSize = a.optLong("size", 0L)
                        break
                    }
                }
                if (apkUrl.isBlank()) continue

                val remoteVer = normalizeVersion(tag)
                if (isNewerVersion(remoteVer, BuildConfig.VERSION_NAME)) {
                    val notes = rel.optString("body", "").trim()
                        .ifBlank { "Bug fixes and improvements." }
                    return@withContext AppUpdateInfo(
                        version = remoteVer,
                        tagName = tag,
                        releaseNotes = notes,
                        apkUrl = apkUrl,
                        apkSizeBytes = apkSize
                    )
                }
                // Latest Android release is already installed or older
                break
            }
            null
        } catch (_: Exception) {
            lastCheckFailed = true
            null
        }
    }

    /** Downloads the APK into cacheDir/updates/Opus-Update.apk with live progress. */
    suspend fun downloadApk(
        context: Context,
        update: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val tmp = File(dir, "Opus-Update.apk.tmp")
        val dest = File(dir, "Opus-Update.apk")
        try {
            val req = Request.Builder()
                .url(update.apkUrl)
                .header("User-Agent", "OpusAndroid/${BuildConfig.VERSION_NAME}")
                .build()

            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(Exception("Download failed (HTTP ${resp.code})"))
                }
                val body = resp.body ?: return@withContext Result.failure(Exception("Empty response"))
                val total = body.contentLength().takeIf { it > 0L } ?: update.apkSizeBytes
                var downloaded = 0L
                body.byteStream().use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            downloaded += n
                            onProgress(downloaded, total)
                        }
                    }
                }
            }
            if (tmp.length() < 100_000L) {
                tmp.delete()
                return@withContext Result.failure(Exception("Downloaded APK is incomplete"))
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            Result.success(dest)
        } catch (e: Exception) {
            tmp.delete()
            Result.failure(Exception(e.message ?: "Update download failed"))
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    companion object {
        fun normalizeVersion(tag: String): String {
            return tag.trim()
                .removePrefix("android-v")
                .removePrefix("android-")
                .removePrefix("v")
                .substringBefore("-")
                .trim()
        }

        fun isNewerVersion(remote: String, local: String): Boolean {
            val rParts = remote.split(".").map { it.toIntOrNull() ?: 0 }
            val lParts = local.split(".").map { it.toIntOrNull() ?: 0 }
            val len = maxOf(rParts.size, lParts.size)
            for (i in 0 until len) {
                val r = rParts.getOrElse(i) { 0 }
                val l = lParts.getOrElse(i) { 0 }
                if (r > l) return true
                if (r < l) return false
            }
            return false
        }
    }
}
