package com.muzrc.alkimiamy.bridge

import android.content.Context
import android.webkit.JavascriptInterface
import com.muzrc.alkimiamy.BuildConfig
import com.muzrc.alkimiamy.core.achievement.MedalReadyEvent
import com.muzrc.alkimiamy.core.craft.CraftOutcome
import com.muzrc.alkimiamy.core.haptics.HapticManager
import com.muzrc.alkimiamy.data.repository.GameRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

interface AppUpdateDelegate {
    suspend fun checkForUpdates(): JSONObject
    fun startDownload(context: Context, downloadUrl: String, versionName: String): JSONObject
    fun installDownloadedApk(context: Context): JSONObject
    fun getDownloadStatusJson(): JSONObject
}

object UpdateDelegateHolder {
    @Volatile
    var delegate: AppUpdateDelegate? = null

    @Volatile
    private var eventListener: ((String, JSONObject) -> Unit)? = null

    fun setEventListener(listener: ((String, JSONObject) -> Unit)?) {
        eventListener = listener
    }

    fun emitUpdateEvent(eventName: String, payload: JSONObject) {
        eventListener?.invoke(eventName, payload)
    }
}

interface BridgeHostActions {
    fun evaluateJs(script: String)
    fun onThemeChanged(theme: String)
    fun onRequestExportBackup()
    fun onRequestImportBackup()
    fun onShareLabCard(summaryText: String)
    fun onOpenUrlInBrowser(url: String)
    fun onRequestInstallPermission()
    fun onRequestNotificationPermission()
    fun onRequestIgnoreBatteryOptimization()
    fun getPermissionStatusJson(): JSONObject
    fun getAppContext(): Context
}

class GameJsBridge(
    private val repository: GameRepository,
    private val haptics: HapticManager,
    private val scope: CoroutineScope,
    private val host: BridgeHostActions
) {

    @JavascriptInterface
    fun getBootstrapState(requestId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val raw = repository.getBootstrapStateJson()
                val json = JSONObject(raw).apply {
                    put("appVersion", BuildConfig.VERSION_NAME)
                    put("versionCode", BuildConfig.VERSION_CODE)
                    put("permissions", host.getPermissionStatusJson())
                    UpdateDelegateHolder.delegate?.let {
                        put("updateStatus", it.getDownloadStatusJson())
                    }
                }
                sendResponse(requestId, json)
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Failed to load lab state.")
            }
        }
    }

    @JavascriptInterface
    fun getProfileAndMedals(requestId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val json = JSONObject(repository.getProfileAndMedalsJson())
                sendResponse(requestId, json)
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Failed to load profile.")
            }
        }
    }

    @JavascriptInterface
    fun getSecretGrimoire(requestId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val json = JSONObject(repository.getSecretGrimoireJson())
                sendResponse(requestId, json)
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not load Secret Grimoire.")
            }
        }
    }

    @JavascriptInterface
    fun craft(requestId: String, idA: String, idB: String) {
        scope.launch(Dispatchers.IO) {
            dispatchCraftOutcome(requestId, repository.craft(idA, idB))
        }
    }

    @JavascriptInterface
    fun craftMany(requestId: String, idsJson: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val arr = JSONArray(idsJson)
                val ids = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val token = arr.optString(i, "").trim()
                    if (token.isNotEmpty()) ids.add(token)
                }
                dispatchCraftOutcome(requestId, repository.craftMany(ids))
            } catch (e: Exception) {
                haptics.error()
                sendError(requestId, e.message ?: "Invalid ingredients list.")
            }
        }
    }

    private suspend fun dispatchCraftOutcome(requestId: String, outcome: CraftOutcome) {
        try {
            when (outcome) {
                is CraftOutcome.Success -> {
                    when {
                        outcome.isSecretDiscovery -> haptics.medalClaim(5)
                        outcome.isNewDiscovery -> haptics.discovery()
                        else -> haptics.merge()
                    }
                    val pm = JSONObject(repository.getProfileAndMedalsJson())
                    val payload = JSONObject().apply {
                        put("status", "success")
                        put("element", repository.elementToJson(outcome.element))
                        put("source", outcome.source)
                        put("isNewDiscovery", outcome.isNewDiscovery)
                        put("isAiFirstDiscovery", outcome.isAiFirstDiscovery)
                        put("isSecretDiscovery", outcome.isSecretDiscovery)
                        put("ingredientCount", outcome.ingredientCount)
                        put("newlyReadyMedals", medalsToJsonArray(outcome.newlyReadyMedals))
                        put("profile", pm.getJSONObject("profile"))
                        put("medals", pm.getJSONArray("medals"))
                        put("secrets", pm.getJSONObject("secrets"))
                        put("settings", JSONObject(repository.getSettingsJsonString()))
                    }
                    sendResponse(requestId, payload)
                }

                is CraftOutcome.TimedOut -> {
                    haptics.error()
                    val pm = JSONObject(repository.getProfileAndMedalsJson())
                    val payload = JSONObject().apply {
                        put("status", "timeout")
                        put("reason", outcome.reason)
                        put("autoSwitchedOffline", outcome.autoSwitchedOffline)
                        put("newlyReadyMedals", medalsToJsonArray(outcome.newlyReadyMedals))
                        put("profile", pm.getJSONObject("profile"))
                        put("medals", pm.getJSONArray("medals"))
                        put("settings", JSONObject(repository.getSettingsJsonString()))
                    }
                    sendResponse(requestId, payload)
                }

                is CraftOutcome.SwitchedToOffline -> {
                    haptics.error()
                    val pm = JSONObject(repository.getProfileAndMedalsJson())
                    val payload = JSONObject().apply {
                        put("status", "switched_offline")
                        put("reason", outcome.reason)
                        put("httpCode", outcome.httpCode)
                        put("newlyReadyMedals", medalsToJsonArray(outcome.newlyReadyMedals))
                        put("profile", pm.getJSONObject("profile"))
                        put("medals", pm.getJSONArray("medals"))
                        put("settings", JSONObject(repository.getSettingsJsonString()))
                    }
                    sendResponse(requestId, payload)
                }

                is CraftOutcome.NoRecipeOffline -> {
                    haptics.error()
                    val pm = JSONObject(repository.getProfileAndMedalsJson())
                    val payload = JSONObject().apply {
                        put("status", "no_recipe")
                        put("hasApiKey", outcome.hasApiKey)
                        put("isOnline", outcome.isOnline)
                        put("reason", outcome.reason)
                        put("newlyReadyMedals", medalsToJsonArray(outcome.newlyReadyMedals))
                        put("profile", pm.getJSONObject("profile"))
                        put("medals", pm.getJSONArray("medals"))
                        put("settings", JSONObject(repository.getSettingsJsonString()))
                    }
                    sendResponse(requestId, payload)
                }

                is CraftOutcome.Error -> {
                    haptics.error()
                    sendResponse(
                        requestId,
                        JSONObject()
                            .put("status", "error")
                            .put("message", outcome.message)
                    )
                }
            }
        } catch (e: Exception) {
            haptics.error()
            sendError(requestId, e.message ?: "Crafting error.")
        }
    }

    @JavascriptInterface
    fun getHint(requestId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val json = JSONObject(repository.getOfflineHintJson())
                sendResponse(requestId, json)
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not fetch hint.")
            }
        }
    }

    @JavascriptInterface
    fun getElementRecipes(requestId: String, elementId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val json = JSONObject(repository.getElementRecipesJson(elementId))
                sendResponse(requestId, json)
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not load recipes.")
            }
        }
    }

    @JavascriptInterface
    fun saveWorkspace(itemsJson: String) {
        scope.launch(Dispatchers.IO) {
            repository.saveWorkspaceFromJson(itemsJson)
        }
    }

    @JavascriptInterface
    fun recordSweep(requestId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                haptics.sweep()
                val ready = repository.recordWorkbenchSweep()
                val pm = JSONObject(repository.getProfileAndMedalsJson())
                val payload = JSONObject().apply {
                    put("ok", true)
                    put("newlyReadyMedals", medalsToJsonArray(ready))
                    put("profile", pm.getJSONObject("profile"))
                    put("medals", pm.getJSONArray("medals"))
                }
                sendResponse(requestId, payload)
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Failed to record sweep.")
            }
        }
    }

    @JavascriptInterface
    fun lockNickname(requestId: String, rawName: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val (ok, result) = repository.lockPlayerNickname(rawName)
                if (ok) haptics.discovery() else haptics.error()
                val pm = JSONObject(repository.getProfileAndMedalsJson())
                val payload = JSONObject().apply {
                    put("ok", ok)
                    put("message", if (ok) "Nickname locked permanently." else result)
                    if (ok) put("nickname", result)
                    put("profile", pm.getJSONObject("profile"))
                }
                sendResponse(requestId, payload)
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not lock nickname.")
            }
        }
    }

    @JavascriptInterface
    fun setAvatar(requestId: String, avatarId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val ok = repository.updatePlayerAvatar(avatarId)
                if (ok) haptics.tap()
                val pm = JSONObject(repository.getProfileAndMedalsJson())
                sendResponse(
                    requestId,
                    JSONObject()
                        .put("ok", ok)
                        .put("profile", pm.getJSONObject("profile"))
                )
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not update avatar.")
            }
        }
    }

    @JavascriptInterface
    fun setFrame(requestId: String, frameId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val ok = repository.updatePlayerFrame(frameId)
                if (ok) haptics.tap() else haptics.error()
                val pm = JSONObject(repository.getProfileAndMedalsJson())
                sendResponse(
                    requestId,
                    JSONObject()
                        .put("ok", ok)
                        .put("profile", pm.getJSONObject("profile"))
                )
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not update frame.")
            }
        }
    }

    @JavascriptInterface
    fun claimMedal(requestId: String, achievementId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val result = repository.claimAchievement(achievementId)
                if (result.claimed) haptics.medalClaim(result.newClaimedTier)
                val pm = JSONObject(repository.getProfileAndMedalsJson())
                val payload = JSONObject().apply {
                    put("claimed", result.claimed)
                    put("achievementId", result.achievementId ?: achievementId)
                    put("newClaimedTier", result.newClaimedTier)
                    put("tierName", result.tierName)
                    put("claimedCount", result.claimedCount)
                    put("highestTierClaimed", result.highestTierClaimed)
                    put("totalClaimedTiers", result.totalClaimedTiers)
                    put("profile", pm.getJSONObject("profile"))
                    put("medals", pm.getJSONArray("medals"))
                }
                sendResponse(requestId, payload)
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not claim medal.")
            }
        }
    }

    @JavascriptInterface
    fun claimAllMedals(requestId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val result = repository.claimAllAchievements()
                if (result.claimed) haptics.medalClaim(result.highestTierClaimed)
                val pm = JSONObject(repository.getProfileAndMedalsJson())
                val payload = JSONObject().apply {
                    put("claimed", result.claimed)
                    put("claimedCount", result.claimedCount)
                    put("highestTierClaimed", result.highestTierClaimed)
                    put("tierName", result.tierName)
                    put("totalClaimedTiers", result.totalClaimedTiers)
                    put("profile", pm.getJSONObject("profile"))
                    put("medals", pm.getJSONArray("medals"))
                }
                sendResponse(requestId, payload)
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not claim medals.")
            }
        }
    }

    @JavascriptInterface
    fun updateSetting(requestId: String, key: String, value: String) {
        scope.launch(Dispatchers.IO) {
            try {
                when (key) {
                    "theme" -> {
                        repository.setTheme(value)
                        host.onThemeChanged(repository.getTheme())
                    }
                    "textSize" -> repository.setTextSize(value)
                    "graphicsQuality" -> repository.setGraphicsQuality(value)
                    "soundEnabled" -> repository.setSoundEnabled(value.equals("true", ignoreCase = true))
                    "hapticsEnabled" -> repository.setHapticsEnabled(value.equals("true", ignoreCase = true))
                    "engineMode" -> repository.setEngineMode(value)
                    "onboardingDone" -> repository.setOnboardingDone(value.equals("true", ignoreCase = true))
                }
                sendResponse(
                    requestId,
                    JSONObject()
                        .put("ok", true)
                        .put("settings", JSONObject(repository.getSettingsJsonString()))
                )
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not update setting.")
            }
        }
    }

    @JavascriptInterface
    fun saveApiConfig(requestId: String, apiKey: String, modelName: String, keepExistingKey: Boolean) {
        scope.launch(Dispatchers.IO) {
            try {
                if (modelName.isNotBlank()) {
                    repository.apiKeyStore.setModelName(modelName)
                }
                val savedKey = if (keepExistingKey) {
                    true
                } else {
                    repository.apiKeyStore.saveApiKey(apiKey)
                }
                if (savedKey && repository.apiKeyStore.hasApiKey()) {
                    repository.setEngineMode("hybrid")
                }
                sendResponse(
                    requestId,
                    JSONObject()
                        .put("ok", savedKey)
                        .put("message", if (savedKey) "API configuration saved." else "Failed to encrypt API key on this device.")
                        .put("settings", JSONObject(repository.getSettingsJsonString()))
                )
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not save API configuration.")
            }
        }
    }

    @JavascriptInterface
    fun clearApiKey(requestId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                repository.apiKeyStore.clearApiKey()
                sendResponse(
                    requestId,
                    JSONObject()
                        .put("ok", true)
                        .put("settings", JSONObject(repository.getSettingsJsonString()))
                )
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not clear API key.")
            }
        }
    }

    @JavascriptInterface
    fun testApiKey(requestId: String, candidateKey: String, candidateModel: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val res = repository.testApiKey(candidateKey, candidateModel)
                if (res.ok) haptics.tap() else haptics.error()
                sendResponse(
                    requestId,
                    JSONObject()
                        .put("ok", res.ok)
                        .put("httpCode", res.httpCode)
                        .put("message", res.message)
                )
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "API key test failed.")
            }
        }
    }

    @JavascriptInterface
    fun clearAiCache(requestId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val removed = repository.clearAiCache()
                val bootstrap = JSONObject(repository.getBootstrapStateJson())
                sendResponse(
                    requestId,
                    JSONObject()
                        .put("ok", true)
                        .put("removedCount", removed)
                        .put("bootstrap", bootstrap)
                )
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not clear AI cache.")
            }
        }
    }

    @JavascriptInterface
    fun resetProgress(requestId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                repository.resetProgress()
                val bootstrap = JSONObject(repository.getBootstrapStateJson())
                sendResponse(
                    requestId,
                    JSONObject()
                        .put("ok", true)
                        .put("bootstrap", bootstrap)
                )
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Could not reset progress.")
            }
        }
    }

    @JavascriptInterface
    fun exportBackup() {
        host.onRequestExportBackup()
    }

    @JavascriptInterface
    fun importBackup() {
        host.onRequestImportBackup()
    }

    @JavascriptInterface
    fun shareLabCard(summaryText: String) {
        host.onShareLabCard(summaryText)
    }

    @JavascriptInterface
    fun triggerHaptic(type: String) {
        haptics.triggerByName(type)
    }

    @JavascriptInterface
    fun checkForUpdates(requestId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val delegate = UpdateDelegateHolder.delegate
                if (delegate == null) {
                    sendResponse(
                        requestId,
                        JSONObject()
                            .put("ok", false)
                            .put("hasUpdate", false)
                            .put("message", "Updater module not initialized.")
                    )
                    return@launch
                }
                val result = delegate.checkForUpdates()
                sendResponse(requestId, result)
            } catch (e: Exception) {
                sendError(requestId, e.message ?: "Failed to check for updates.")
            }
        }
    }

    @JavascriptInterface
    fun startUpdateDownload(requestId: String, downloadUrl: String, versionName: String) {
        scope.launch(Dispatchers.Main) {
            val delegate = UpdateDelegateHolder.delegate
            if (delegate == null) {
                sendResponse(
                    requestId,
                    JSONObject()
                        .put("ok", false)
                        .put("message", "Background downloader is unavailable.")
                )
                return@launch
            }
            val result = delegate.startDownload(host.getAppContext(), downloadUrl, versionName)
            sendResponse(requestId, result)
        }
    }

    @JavascriptInterface
    fun installDownloadedApk(requestId: String) {
        scope.launch(Dispatchers.Main) {
            val delegate = UpdateDelegateHolder.delegate
            if (delegate == null) {
                sendResponse(
                    requestId,
                    JSONObject()
                        .put("ok", false)
                        .put("message", "Installer is unavailable.")
                )
                return@launch
            }
            val result = delegate.installDownloadedApk(host.getAppContext())
            sendResponse(requestId, result)
        }
    }

    @JavascriptInterface
    fun openUrlInBrowser(url: String) {
        host.onOpenUrlInBrowser(url)
    }

    @JavascriptInterface
    fun requestInstallPermission() {
        host.onRequestInstallPermission()
    }

    @JavascriptInterface
    fun requestNotificationPermission() {
        host.onRequestNotificationPermission()
    }

    @JavascriptInterface
    fun requestIgnoreBatteryOptimization() {
        host.onRequestIgnoreBatteryOptimization()
    }

    @JavascriptInterface
    fun getPermissionStatus(requestId: String) {
        sendResponse(requestId, host.getPermissionStatusJson())
    }

    fun pushEvent(eventName: String, payload: JSONObject) {
        val quotedName = JSONObject.quote(eventName)
        val payloadLiteral = payload.toString()
        val js = "window.__onNativeEvent && window.__onNativeEvent($quotedName, $payloadLiteral);"
        host.evaluateJs(js)
    }

    private fun sendResponse(requestId: String, payload: JSONObject) {
        val quotedId = JSONObject.quote(requestId)
        val payloadLiteral = payload.toString()
        val js = "window.__onNativeResponse && window.__onNativeResponse($quotedId, $payloadLiteral);"
        host.evaluateJs(js)
    }

    private fun sendError(requestId: String, message: String) {
        sendResponse(
            requestId,
            JSONObject()
                .put("ok", false)
                .put("status", "error")
                .put("message", message)
        )
    }

    private fun medalsToJsonArray(events: List<MedalReadyEvent>): JSONArray {
        return JSONArray().apply {
            for (ev in events) {
                put(JSONObject().apply {
                    put("achievementId", ev.achievementId)
                    put("title", ev.title)
                    put("newTier", ev.newTier)
                    put("tierName", ev.tierName)
                })
            }
        }
    }
}
