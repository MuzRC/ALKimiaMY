package com.muzrc.alkimiamy.core.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.muzrc.alkimiamy.BuildConfig
import com.muzrc.alkimiamy.R
import com.muzrc.alkimiamy.bridge.AppUpdateDelegate
import com.muzrc.alkimiamy.service.ApkDownloadService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * Checks GitHub version.json for newer ALKimiaMY releases, launches background
 * APK download via ApkDownloadService, and triggers Android's in-app APK installer
 * via FileProvider (with safe permission guidance on Android 8.0+).
 */
class GitHubUpdateManager(context: Context) : AppUpdateDelegate {

    private val appContext = context.applicationContext

    override suspend fun checkForUpdates(): JSONObject = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(BuildConfig.VERSION_JSON_URL)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 15_000
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", "ALKimiaMY/${BuildConfig.VERSION_NAME}")
            }

            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext JSONObject().apply {
                    put("ok", true)
                    put("hasUpdate", false)
                    put("currentVersion", BuildConfig.VERSION_NAME)
                    put("message", "No published GitHub release found yet.")
                }
            }
            if (code !in 200..299) {
                return@withContext JSONObject().apply {
                    put("ok", false)
                    put("hasUpdate", false)
                    put("message", "Update server returned HTTP $code.")
                }
            }

            val body = BufferedReader(InputStreamReader(connection.inputStream, StandardCharsets.UTF_8)).use {
                it.readText()
            }
            val remote = JSONObject(body)
            val latestVersion = remote.optString("latestVersion", "").trim()
            val remoteCode = remote.optInt("versionCode", 0)
            val releaseNotes = remote.optString("releaseNotes", "").trim()
            val downloadUrl = remote.optString("downloadUrl", "").trim()

            val hasUpdate = when {
                remoteCode > BuildConfig.VERSION_CODE -> true
                remoteCode == BuildConfig.VERSION_CODE && latestVersion.isNotEmpty() ->
                    compareSemVer(latestVersion, BuildConfig.VERSION_NAME) > 0
                else -> false
            } && downloadUrl.startsWith("https://")

            JSONObject().apply {
                put("ok", true)
                put("hasUpdate", hasUpdate)
                put("latestVersion", latestVersion.ifEmpty { BuildConfig.VERSION_NAME })
                put("versionCode", remoteCode)
                put("currentVersion", BuildConfig.VERSION_NAME)
                put("releaseNotes", releaseNotes)
                put("downloadUrl", downloadUrl)
                put(
                    "message",
                    if (hasUpdate) {
                        "Version v$latestVersion is available."
                    } else {
                        appContext.getString(R.string.update_up_to_date)
                    }
                )
            }
        } catch (_: Exception) {
            JSONObject().apply {
                put("ok", false)
                put("hasUpdate", false)
                put("message", appContext.getString(R.string.update_check_failed))
            }
        } finally {
            connection?.disconnect()
        }
    }

    override fun startDownload(context: Context, downloadUrl: String, versionName: String): JSONObject {
        val cleanUrl = downloadUrl.trim()
        if (!cleanUrl.startsWith("https://")) {
            return JSONObject()
                .put("ok", false)
                .put("message", "Invalid download URL. Use Open in Browser instead.")
        }
        return try {
            ApkDownloadService.ensureNotificationChannel(context.applicationContext)
            val intent = Intent(context.applicationContext, ApkDownloadService::class.java).apply {
                putExtra(ApkDownloadService.EXTRA_DOWNLOAD_URL, cleanUrl)
                putExtra(ApkDownloadService.EXTRA_VERSION_NAME, versionName)
            }
            ContextCompat.startForegroundService(context.applicationContext, intent)
            JSONObject()
                .put("ok", true)
                .put("message", context.getString(R.string.update_downloading_title))
        } catch (e: Exception) {
            JSONObject()
                .put("ok", false)
                .put("message", e.message ?: context.getString(R.string.update_download_failed))
        }
    }

    override fun installDownloadedApk(context: Context): JSONObject {
        val ctx = context.applicationContext
        val apkFile = ApkDownloadService.getDownloadedApkFile(ctx)
        if (!apkFile.exists() || apkFile.length() < 1024L) {
            return JSONObject()
                .put("ok", false)
                .put("message", "No downloaded APK found. Please download the update first.")
        }

        val canInstall = try {
            ctx.packageManager.canRequestPackageInstalls()
        } catch (_: Exception) {
            false
        }

        if (!canInstall) {
            try {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${ctx.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(permIntent)
            } catch (_: Exception) {
                // Ignore if OEM blocks settings intent
            }
            return JSONObject()
                .put("ok", false)
                .put("needsPermission", true)
                .put("message", ctx.getString(R.string.update_install_permission_needed))
        }

        return try {
            val apkUri = FileProvider.getUriForFile(
                ctx,
                "${ctx.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(installIntent)
            JSONObject()
                .put("ok", true)
                .put("message", "Launching Android package installer...")
        } catch (e: Exception) {
            JSONObject()
                .put("ok", false)
                .put("message", e.message ?: "Could not launch APK installer. Use Open in Browser.")
        }
    }

    override fun getDownloadStatusJson(): JSONObject {
        return ApkDownloadService.getCurrentStatusJson(appContext)
    }

    private fun compareSemVer(a: String, b: String): Int {
        val partsA = a.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val partsB = b.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
