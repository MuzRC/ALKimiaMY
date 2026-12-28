package com.muzrc.alkimiamy.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.muzrc.alkimiamy.MainActivity
import com.muzrc.alkimiamy.R
import com.muzrc.alkimiamy.bridge.UpdateDelegateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Foreground service with PARTIAL_WAKE_LOCK for uninterrupted background APK downloads
 * even when the screen turns off. Supports multi-hop HTTPS redirects from GitHub Releases
 * and is compatible with Android 8.0 (API 26) through Android 14+.
 */
class ApkDownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val url = intent?.getStringExtra(EXTRA_DOWNLOAD_URL)?.trim().orEmpty()
        val versionName = intent?.getStringExtra(EXTRA_VERSION_NAME)?.trim().orEmpty().ifEmpty { "latest" }

        if (url.isEmpty() || !url.startsWith("https://")) {
            emitStatus("error", 0, getString(R.string.update_download_failed), null, versionName)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (downloadJob?.isActive == true) {
            // Already downloading; re-emit current status to UI
            UpdateDelegateHolder.emitUpdateEvent("updateProgress", getCurrentStatusJson(applicationContext))
            return START_NOT_STICKY
        }

        ensureNotificationChannel(this)
        val initialNotif = buildProgressNotification(
            title = getString(R.string.update_downloading_title),
            content = "ALKimiaMY v$versionName (0%)",
            progress = 0,
            indeterminate = true
        )
        startAsForeground(initialNotif)
        emitStatus("downloading", 0, "Downloading ALKimiaMY v$versionName...", null, versionName)

        downloadJob = serviceScope.launch {
            runDownload(url, versionName)
            stopSelf(startId)
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        downloadJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startAsForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID_PROGRESS, notification)
        }
    }

    private fun runDownload(downloadUrl: String, versionName: String) {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = try {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)?.apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        } catch (_: Exception) {
            null
        }

        val updatesDir = getUpdatesDir(applicationContext)
        if (!updatesDir.exists()) updatesDir.mkdirs()

        val tempFile = File(updatesDir, TEMP_APK_NAME)
        val finalFile = getDownloadedApkFile(applicationContext)
        var connection: HttpURLConnection? = null

        try {
            if (tempFile.exists()) tempFile.delete()

            connection = openFollowingHttpsRedirects(downloadUrl)
            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                throw IllegalStateException("Server returned HTTP $statusCode.")
            }

            val contentLength = connection.contentLengthLong
            var downloadedBytes = 0L
            var lastReportedPct = -1
            var lastEmitMs = 0L

            connection.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        output.write(buffer, 0, bytesRead)
                        downloadedBytes += bytesRead

                        val now = System.currentTimeMillis()
                        if (contentLength > 0L) {
                            val pct = ((downloadedBytes * 100L) / contentLength).toInt().coerceIn(0, 99)
                            if (pct >= lastReportedPct + 2 || now - lastEmitMs >= 350L) {
                                lastReportedPct = pct
                                lastEmitMs = now
                                updateProgressNotification(versionName, pct, false)
                                emitStatus(
                                    state = "downloading",
                                    progress = pct,
                                    message = "Downloading ALKimiaMY v$versionName ($pct%)...",
                                    filePath = null,
                                    versionName = versionName
                                )
                            }
                        } else if (now - lastEmitMs >= 500L) {
                            lastEmitMs = now
                            val kb = downloadedBytes / 1024L
                            updateProgressNotification(versionName, 0, true)
                            emitStatus(
                                state = "downloading",
                                progress = 0,
                                message = "Downloading ALKimiaMY v$versionName (${kb} KB)...",
                                filePath = null,
                                versionName = versionName
                            )
                        }
                    }
                    output.flush()
                }
            }

            if (downloadedBytes < 1024L || !isValidApkArchive(tempFile)) {
                throw IllegalStateException("Downloaded file is not a valid APK package.")
            }

            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }

            stopForegroundCompat()
            postCompleteNotification(finalFile, versionName)
            emitStatus(
                state = "ready",
                progress = 100,
                message = getString(R.string.update_download_complete),
                filePath = finalFile.absolutePath,
                versionName = versionName
            )
        } catch (e: Exception) {
            if (tempFile.exists()) tempFile.delete()
            stopForegroundCompat()
            val errMsg = e.message?.take(120) ?: getString(R.string.update_download_failed)
            postErrorNotification(errMsg)
            emitStatus(
                state = "error",
                progress = 0,
                message = errMsg,
                filePath = null,
                versionName = versionName
            )
        } finally {
            connection?.disconnect()
            try {
                if (wakeLock?.isHeld == true) wakeLock.release()
            } catch (_: Exception) {
                // Ignore wake lock release errors
            }
        }
    }

    private fun openFollowingHttpsRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        var redirects = 0
        while (redirects < MAX_REDIRECTS) {
            if (!currentUrl.startsWith("https://")) {
                throw SecurityException("Blocked non-HTTPS download redirect.")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "ALKimiaMY-Updater")
                setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Empty redirect location (HTTP $code).")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
                redirects++
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many HTTP redirects while downloading APK.")
    }

    private fun isValidApkArchive(file: File): Boolean {
        return try {
            val header = ByteArray(4)
            file.inputStream().use { input ->
                if (input.read(header) < 4) return false
            }
            // Standard ZIP/APK magic bytes: PK\x03\x04
            header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
        } catch (_: Exception) {
            false
        }
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            stopForeground(true)
        }
    }

    private fun updateProgressNotification(versionName: String, progress: Int, indeterminate: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val content = if (indeterminate) {
            "ALKimiaMY v$versionName..."
        } else {
            "ALKimiaMY v$versionName ($progress%)"
        }
        val notif = buildProgressNotification(
            title = getString(R.string.update_downloading_title),
            content = content,
            progress = progress,
            indeterminate = indeterminate
        )
        nm.notify(NOTIF_ID_PROGRESS, notif)
    }

    private fun buildProgressNotification(
        title: String,
        content: String,
        progress: Int,
        indeterminate: Boolean
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(this, 100, openAppIntent, piFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(content)
            .setContentIntent(pendingIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, progress, indeterminate)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun postCompleteNotification(apkFile: File, versionName: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val pendingIntent = try {
            val apkUri = FileProvider.getUriForFile(
                this,
                "${packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            PendingIntent.getActivity(
                this,
                101,
                installIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } catch (_: Exception) {
            val fallback = Intent(this, MainActivity::class.java)
            PendingIntent.getActivity(
                this,
                102,
                fallback,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("ALKimiaMY v$versionName ready")
            .setContentText(getString(R.string.update_download_complete))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        nm.notify(NOTIF_ID_RESULT, notif)
    }

    private fun postErrorNotification(message: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("ALKimiaMY update failed")
            .setContentText(message)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        nm.notify(NOTIF_ID_RESULT, notif)
    }

    private fun emitStatus(
        state: String,
        progress: Int,
        message: String,
        filePath: String?,
        versionName: String
    ) {
        val payload = JSONObject().apply {
            put("state", state)
            put("progress", progress)
            put("message", message)
            put("versionName", versionName)
            if (filePath != null) put("filePath", filePath)
        }
        lastStatusJson = payload
        UpdateDelegateHolder.emitUpdateEvent("updateProgress", payload)
    }

    companion object {
        const val EXTRA_DOWNLOAD_URL = "extra_download_url"
        const val EXTRA_VERSION_NAME = "extra_version_name"

        private const val CHANNEL_ID = "alkimiamy_updates"
        private const val NOTIF_ID_PROGRESS = 4101
        private const val NOTIF_ID_RESULT = 4102
        private const val WAKE_LOCK_TAG = "ALKimiaMY:ApkDownloadWakeLock"
        private const val WAKE_LOCK_TIMEOUT_MS = 15L * 60L * 1000L
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_REDIRECTS = 8
        private const val TEMP_APK_NAME = "ALKimiaMY-update.apk.part"
        private const val FINAL_APK_NAME = "ALKimiaMY-update.apk"

        @Volatile
        private var lastStatusJson: JSONObject? = null

        fun getUpdatesDir(context: Context): File = File(context.cacheDir, "updates")

        fun getDownloadedApkFile(context: Context): File = File(getUpdatesDir(context), FINAL_APK_NAME)

        fun ensureNotificationChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.update_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.update_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        fun getCurrentStatusJson(context: Context): JSONObject {
            lastStatusJson?.let { return JSONObject(it.toString()) }
            val existing = getDownloadedApkFile(context)
            return if (existing.exists() && existing.length() > 1024L) {
                JSONObject().apply {
                    put("state", "ready")
                    put("progress", 100)
                    put("message", context.getString(R.string.update_download_complete))
                    put("filePath", existing.absolutePath)
                }
            } else {
                JSONObject().apply {
                    put("state", "idle")
                    put("progress", 0)
                }
            }
        }
    }
}
