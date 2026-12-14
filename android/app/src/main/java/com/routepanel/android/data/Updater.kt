package com.routepanel.android.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    const val CURRENT_VERSION = "1.1.4"
    const val GITHUB_REPO = "MatveyHD-29/RoutePanel"
    const val GITHUB_URL = "https://github.com/$GITHUB_REPO"

    data class UpdateInfo(
        val currentVersion: String = CURRENT_VERSION,
        val latestVersion: String = CURRENT_VERSION,
        val available: Boolean = false,
        val downloadUrl: String = ""
    )

    enum class InstallResult { STARTED, NEED_PERMISSION }

    fun compareSemver(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").split(".")
        val pb = b.trim().removePrefix("v").split(".")
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val va = pa.getOrNull(i)?.substringBefore('-')?.toIntOrNull() ?: 0
            val vb = pb.getOrNull(i)?.substringBefore('-')?.toIntOrNull() ?: 0
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    suspend fun check(): UpdateInfo = withContext(Dispatchers.IO) {
        val conn = (URL("https://api.github.com/repos/$GITHUB_REPO/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "RoutePanel-Android/$CURRENT_VERSION")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        val code = conn.responseCode
        if (code == 404) {
            conn.disconnect()
            return@withContext UpdateInfo()
        }
        if (code !in 200..299) {
            conn.disconnect()
            error("GitHub вернул HTTP $code")
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val obj = JSONObject(body)
        val latest = obj.optString("tag_name").trim().removePrefix("v")
        if (latest.isEmpty()) return@withContext UpdateInfo()
        var dlUrl = ""
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").equals("RoutePanel-android.apk", ignoreCase = true)) {
                    dlUrl = a.optString("browser_download_url")
                    break
                }
            }
        }
        UpdateInfo(
            currentVersion = CURRENT_VERSION,
            latestVersion = latest,
            available = compareSemver(CURRENT_VERSION, latest) < 0 && dlUrl.isNotEmpty(),
            downloadUrl = dlUrl
        )
    }

    suspend fun downloadAndInstall(
        context: Context,
        downloadUrl: String,
        onProgress: (Int) -> Unit = {}
    ): InstallResult = withContext(Dispatchers.IO) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            return@withContext InstallResult.NEED_PERMISSION
        }

        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(dir, "RoutePanel-update.apk")
        val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 90000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "RoutePanel-Android/$CURRENT_VERSION")
        }
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            error("Ошибка скачивания HTTP $code")
        }
        val total = conn.contentLengthLong
        var downloaded = 0L
        var lastPct = -1
        conn.inputStream.use { input ->
            apk.outputStream().use { output ->
                val buf = ByteArray(65536)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                    downloaded += read
                    if (total > 0) {
                        val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                }
            }
        }
        conn.disconnect()

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
        InstallResult.STARTED
    }

    fun openGithub(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
