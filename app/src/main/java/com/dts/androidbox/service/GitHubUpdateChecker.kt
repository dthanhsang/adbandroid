package com.dts.androidbox.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class GitHubReleaseInfo(
    val tagName: String,
    val title: String,
    val changelog: String,
    val apkDownloadUrl: String?,
    val htmlUrl: String
)

object GitHubUpdateChecker {
    private const val PREF_NAME = "dts_update_prefs"
    const val DEFAULT_REPO = "dthanhsang/adbandroid"

    fun getSavedRepo(@Suppress("UNUSED_PARAMETER") context: Context): String = DEFAULT_REPO

    fun normalizeRepo(raw: String): String {
        var s = raw.trim()
        s = s.removePrefix("https://github.com/").removePrefix("http://github.com/").removePrefix("github.com/")
        s = s.trim('/')
        val parts = s.split("/").filter { it.isNotBlank() }
        return if (parts.size >= 2) "${parts[0]}/${parts[1]}" else s
    }

    fun getCurrentVersionName(context: Context): String = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        info.versionName.orEmpty().ifBlank { "1.0.0" }
    }.getOrDefault("1.0.0")

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val rParts = parseVersionParts(remoteTag)
        val cParts = parseVersionParts(currentVersion)
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val clean = raw.trim().removePrefix("v").removePrefix("V")
        return Regex("""\d+""").findAll(clean).map { it.value.toIntOrNull() ?: 0 }.toList()
    }

    suspend fun fetchLatestRelease(repoInput: String = DEFAULT_REPO): Result<GitHubReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val repo = normalizeRepo(repoInput)
            require(repo.contains("/")) { "Repo phải có dạng owner/repo (ví dụ: tenban/DTS-Android)" }
            val url = URL("https://api.github.com/repos/$repo/releases/latest")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "DTS-Android-Updater/2.0")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("GitHub API trả về HTTP $code (kiểm tra repo public & đã có Release chưa)")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val root = JsonParser.parseString(body).asJsonObject
                val tag = root.get("tag_name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                val title = root.get("name")?.takeIf { !it.isJsonNull }?.asString?.ifBlank { tag }.orEmpty()
                val notes = root.get("body")?.takeIf { !it.isJsonNull }?.asString.orEmpty().ifBlank { "Có phiên bản mới trên GitHub Releases." }
                val htmlUrl = root.get("html_url")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                val assets = root.getAsJsonArray("assets")
                var apkUrl: String? = null
                if (assets != null) {
                    for (el in assets) {
                        val obj = el.asJsonObject
                        val name = obj.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val dl = obj.get("browser_download_url")?.takeIf { !it.isJsonNull }?.asString
                        if (name.endsWith(".apk", ignoreCase = true) && !dl.isNullOrBlank()) {
                            apkUrl = dl
                            break
                        }
                    }
                }
                GitHubReleaseInfo(
                    tagName = tag,
                    title = title,
                    changelog = notes,
                    apkDownloadUrl = apkUrl,
                    htmlUrl = htmlUrl
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        fileName: String = "dts-update.apk",
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val outFile = File(dir, fileName)
            if (outFile.exists()) outFile.delete()

            val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("User-Agent", "DTS-Android-Updater/2.0")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("Không tải được APK (HTTP ${conn.responseCode})")
                }
                val total = conn.contentLengthLong.coerceAtLeast(1L)
                var downloaded = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 0.99f))
                        }
                    }
                }
                onProgress(1f)
                outFile
            } finally {
                conn.disconnect()
            }
        }
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(permIntent)
                return false
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
