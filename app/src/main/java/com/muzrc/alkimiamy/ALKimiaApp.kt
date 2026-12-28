package com.muzrc.alkimiamy

import android.app.Application
import com.muzrc.alkimiamy.bridge.UpdateDelegateHolder
import com.muzrc.alkimiamy.core.updater.GitHubUpdateManager
import com.muzrc.alkimiamy.service.ApkDownloadService

/**
 * Application entry point for ALKimiaMY.
 * Wires the in-app GitHub updater delegate and prepares the update notification channel.
 */
class ALKimiaApp : Application() {

    override fun onCreate() {
        super.onCreate()
        ApkDownloadService.ensureNotificationChannel(this)
        UpdateDelegateHolder.delegate = GitHubUpdateManager(this)
    }
}
