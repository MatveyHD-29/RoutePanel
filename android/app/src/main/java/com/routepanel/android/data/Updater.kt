package com.routepanel.android.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.routepanel.android.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    val CURRENT_VERSION: String get() = BuildConfig.VERSION_NAME
    const val GITHUB_REPO = "MatveyHD-29/RoutePanel"
    const val GITHUB_URL = "https://github.com/$GITHUB_REPO"

    data class UpdateInfo(
        val currentVersion: String = CURRENT_VERSION,
        val latestVersion: String = CURRENT_VERSION,
        val available: Boolean = false,
        val downloadUrl: String = ""
    )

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
        if (dlUrl.isEmpty()) {
            dlUrl = obj.optString("html_url")
        }
        UpdateInfo(
            currentVersion = CURRENT_VERSION,
            latestVersion = latest,
            available = compareSemver(CURRENT_VERSION, latest) < 0 && dlUrl.isNotEmpty(),
            downloadUrl = dlUrl
        )
    }

    fun openUpdate(context: Context, downloadUrl: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun openGithub(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
