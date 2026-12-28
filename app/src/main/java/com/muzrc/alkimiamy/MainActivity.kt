package com.muzrc.alkimiamy

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import com.muzrc.alkimiamy.bridge.BridgeHostActions
import com.muzrc.alkimiamy.bridge.GameJsBridge
import com.muzrc.alkimiamy.bridge.UpdateDelegateHolder
import com.muzrc.alkimiamy.core.haptics.HapticManager
import com.muzrc.alkimiamy.data.repository.GameRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), BridgeHostActions {

    private lateinit var repository: GameRepository
    private lateinit var haptics: HapticManager
    private lateinit var jsBridge: GameJsBridge

    private lateinit var rootContainer: FrameLayout
    private var webView: WebView? = null
    private var fallbackView: LinearLayout? = null
    private var isPageLoaded = false
    private var lastBackPressedMs = 0L

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallbackRegistered = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            pushSettingsSnapshot()
        }

        override fun onLost(network: Network) {
            pushSettingsSnapshot()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            pushSettingsSnapshot()
        }
    }

    private val exportBackupLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri == null) return@registerForActivityResult
            writeBackupToUri(uri)
        }

    private val importBackupLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            readBackupFromUri(uri)
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            pushPermissionSnapshot()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        repository = GameRepository.getInstance(applicationContext)
        haptics = HapticManager(applicationContext) { repository.isHapticsEnabled() }
        jsBridge = GameJsBridge(repository, haptics, lifecycleScope, this)

        WindowCompat.setDecorFitsSystemWindows(window, true)
        applySystemBarTheme(repository.getTheme())

        rootContainer = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(resolveBgColor(repository.getTheme()))
        }
        setContentView(rootContainer)

        setupBackHandler()
        initWebView()

        // Warm up Room database & recipe seeding while WebView loads
        lifecycleScope.launch(Dispatchers.IO) {
            repository.initializeIfNeeded()
        }
    }

    override fun onStart() {
        super.onStart()
        registerNetworkMonitor()
        UpdateDelegateHolder.setEventListener { eventName, payload ->
            jsBridge.pushEvent(eventName, payload)
        }
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        if (isPageLoaded) {
            evaluateJs("window.__onAppResume && window.__onAppResume();")
            pushSettingsSnapshot()
            pushPermissionSnapshot()
        }
    }

    override fun onPause() {
        if (isPageLoaded) {
            evaluateJs("window.__onAppPause && window.__onAppPause();")
        }
        webView?.onPause()
        super.onPause()
    }

    override fun onStop() {
        UpdateDelegateHolder.setEventListener(null)
        unregisterNetworkMonitor()
        super.onStop()
    }

    override fun onDestroy() {
        webView?.let { wv ->
            wv.stopLoading()
            wv.removeJavascriptInterface(BRIDGE_NAME)
            wv.webChromeClient = null
            wv.webViewClient = WebViewClient()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
        webView = null
        super.onDestroy()
    }

    // ---------- WebView Setup (Android 8.0+ Safe) ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun initWebView() {
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        val createdWebView = try {
            WebView(this)
        } catch (_: Throwable) {
            showFallbackScreen(getString(R.string.error_webview_missing), allowRetry = false)
            return
        }

        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        createdWebView.apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(resolveBgColor(repository.getTheme()))
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            overScrollMode = View.OVER_SCROLL_NEVER
            isHorizontalScrollBarEnabled = false
            isVerticalScrollBarEnabled = false

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mediaPlaybackRequiresUserGesture = false
                builtInZoomControls = false
                displayZoomControls = false
                setSupportZoom(false)
                useWideViewPort = true
                loadWithOverviewMode = true
                textZoom = 100
                cacheMode = WebSettings.LOAD_DEFAULT
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }

            addJavascriptInterface(jsBridge, BRIDGE_NAME)

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    return assetLoader.shouldInterceptRequest(request.url)
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest
                ): Boolean {
                    val url = request.url.toString()
                    return if (url.startsWith(APP_ORIGIN)) {
                        false
                    } else {
                        onOpenUrlInBrowser(url)
                        true
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url != null && url.startsWith(APP_ORIGIN)) {
                        isPageLoaded = true
                        hideFallbackScreen()
                    }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        showFallbackScreen(getString(R.string.error_load_failed), allowRetry = true)
                    }
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    return true
                }
            }
        }

        webView = createdWebView
        rootContainer.addView(createdWebView)
        createdWebView.loadUrl(ENTRY_URL)
    }

    private fun showFallbackScreen(message: String, allowRetry: Boolean) {
        runOnUiThread {
            if (fallbackView == null) {
                val dark = repository.getTheme() == "dark"
                val container = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(64, 64, 64, 64)
                    setBackgroundColor(resolveBgColor(repository.getTheme()))
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
                val title = TextView(this).apply {
                    text = getString(R.string.app_name)
                    textSize = 22f
                    setTextColor(if (dark) Color.WHITE else Color.parseColor("#111827"))
                    gravity = Gravity.CENTER
                }
                val desc = TextView(this).apply {
                    text = message
                    textSize = 15f
                    setPadding(0, 24, 0, 36)
                    setTextColor(if (dark) Color.parseColor("#CBD5E1") else Color.parseColor("#475569"))
                    gravity = Gravity.CENTER
                }
                container.addView(title)
                container.addView(desc)

                if (allowRetry) {
                    val retryBtn = Button(this).apply {
                        text = getString(R.string.action_retry)
                        setOnClickListener {
                            hideFallbackScreen()
                            webView?.loadUrl(ENTRY_URL)
                        }
                    }
                    container.addView(retryBtn)
                }
                fallbackView = container
                rootContainer.addView(container)
            }
            fallbackView?.visibility = View.VISIBLE
        }
    }

    private fun hideFallbackScreen() {
        runOnUiThread {
            fallbackView?.visibility = View.GONE
        }
    }

    // ---------- Back Navigation ----------

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val wv = webView
                if (wv == null || !isPageLoaded) {
                    finish()
                    return
                }
                wv.evaluateJavascript(
                    "(function(){ return (window.__handleBackPress && window.__handleBackPress()) ? 'handled' : 'exit'; })()"
                ) { raw ->
                    val cleaned = raw?.trim('"') ?: "exit"
                    if (cleaned != "handled") {
                        val now = System.currentTimeMillis()
                        if (now - lastBackPressedMs < 2000L) {
                            finish()
                        } else {
                            lastBackPressedMs = now
                            Toast.makeText(
                                this@MainActivity,
                                "Press back again to exit",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
        })
    }

    // ---------- System Bars & Theme Sync ----------

    private fun applySystemBarTheme(theme: String) {
        val isDark = theme == "dark"
        val bgColor = resolveBgColor(theme)
        val navColor = if (isDark) {
            ContextCompat.getColor(this, R.color.cosmic_surface)
        } else {
            ContextCompat.getColor(this, R.color.lab_surface)
        }

        window.statusBarColor = bgColor
        window.navigationBarColor = navColor
        val insetsController = WindowInsetsControllerCompat(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = !isDark
        insetsController.isAppearanceLightNavigationBars = !isDark
    }

    private fun resolveBgColor(theme: String): Int {
        return if (theme == "dark") {
            ContextCompat.getColor(this, R.color.cosmic_bg)
        } else {
            ContextCompat.getColor(this, R.color.lab_bg)
        }
    }

    // ---------- Network State Monitoring ----------

    private fun registerNetworkMonitor() {
        if (networkCallbackRegistered) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            connectivityManager = cm
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        } catch (_: Exception) {
            // Ignore on restricted OEM devices
        }
    }

    private fun unregisterNetworkMonitor() {
        if (!networkCallbackRegistered) return
        try {
            connectivityManager?.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
            // Ignore
        } finally {
            networkCallbackRegistered = false
        }
    }

    private fun pushSettingsSnapshot() {
        if (!isPageLoaded) return
        try {
            jsBridge.pushEvent("settingsUpdated", JSONObject(repository.getSettingsJsonString()))
        } catch (_: Exception) {
            // Ignore
        }
    }

    private fun pushPermissionSnapshot() {
        if (!isPageLoaded) return
        jsBridge.pushEvent("permissionsUpdated", getPermissionStatusJson())
    }

    // ---------- SAF Backup Read / Write ----------

    private fun writeBackupToUri(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val jsonContent = repository.exportBackupJson()
                contentResolver.openOutputStream(uri)?.use { os ->
                    OutputStreamWriter(os, StandardCharsets.UTF_8).use { writer ->
                        writer.write(jsonContent)
                        writer.flush()
                    }
                } ?: throw IllegalStateException("Could not open destination file.")

                withContext(Dispatchers.Main) {
                    jsBridge.pushEvent(
                        "backupExported",
                        JSONObject()
                            .put("ok", true)
                            .put("message", getString(R.string.backup_export_success))
                    )
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    jsBridge.pushEvent(
                        "backupExported",
                        JSONObject()
                            .put("ok", false)
                            .put("message", e.message ?: getString(R.string.backup_export_failed))
                    )
                }
            }
        }
    }

    private fun readBackupFromUri(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val rawJson = contentResolver.openInputStream(uri)?.use { input ->
                    BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).use { it.readText() }
                } ?: throw IllegalStateException("Could not read selected file.")

                val result = repository.importBackupJson(rawJson)
                if (result.isSuccess) {
                    val count = result.getOrDefault(0)
                    val bootstrap = JSONObject(repository.getBootstrapStateJson()).apply {
                        put("appVersion", BuildConfig.VERSION_NAME)
                        put("versionCode", BuildConfig.VERSION_CODE)
                        put("permissions", getPermissionStatusJson())
                    }
                    withContext(Dispatchers.Main) {
                        applySystemBarTheme(repository.getTheme())
                        rootContainer.setBackgroundColor(resolveBgColor(repository.getTheme()))
                        webView?.setBackgroundColor(resolveBgColor(repository.getTheme()))
                        jsBridge.pushEvent(
                            "backupImported",
                            JSONObject()
                                .put("ok", true)
                                .put("restoredElements", count)
                                .put("message", getString(R.string.backup_import_success))
                                .put("bootstrap", bootstrap)
                        )
                    }
                } else {
                    val err = result.exceptionOrNull()?.message ?: getString(R.string.backup_import_failed)
                    withContext(Dispatchers.Main) {
                        jsBridge.pushEvent(
                            "backupImported",
                            JSONObject().put("ok", false).put("message", err)
                        )
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    jsBridge.pushEvent(
                        "backupImported",
                        JSONObject()
                            .put("ok", false)
                            .put("message", e.message ?: getString(R.string.backup_import_failed))
                    )
                }
            }
        }
    }

    // ---------- BridgeHostActions Implementation ----------

    override fun evaluateJs(script: String) {
        runOnUiThread {
            webView?.evaluateJavascript(script, null)
        }
    }

    override fun onThemeChanged(theme: String) {
        runOnUiThread {
            applySystemBarTheme(theme)
            val bg = resolveBgColor(theme)
            rootContainer.setBackgroundColor(bg)
            webView?.setBackgroundColor(bg)
        }
    }

    override fun onRequestExportBackup() {
        runOnUiThread {
            val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
            exportBackupLauncher.launch("ALKimiaMY-backup-$stamp.json")
        }
    }

    override fun onRequestImportBackup() {
        runOnUiThread {
            importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
    }

    override fun onShareLabCard(summaryText: String) {
        runOnUiThread {
            try {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, getString(R.string.share_lab_card_subject))
                    putExtra(Intent.EXTRA_TEXT, summaryText)
                }
                startActivity(Intent.createChooser(shareIntent, getString(R.string.share_lab_card_title)))
            } catch (_: Exception) {
                Toast.makeText(this, "No share app available.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onOpenUrlInBrowser(url: String) {
        runOnUiThread {
            try {
                val trimmed = url.trim()
                if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)))
                }
            } catch (_: Exception) {
                Toast.makeText(this, "Could not open browser.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onRequestInstallPermission() {
        runOnUiThread {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "Open Android Settings to allow app installs.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onRequestNotificationPermission() {
        runOnUiThread {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                pushPermissionSnapshot()
            }
        }
    }

    @SuppressLint("BatteryLife")
    override fun onRequestIgnoreBatteryOptimization() {
        runOnUiThread {
            try {
                val intent = Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (_: Exception) {
                    Toast.makeText(this, "Battery settings unavailable on this device.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun getPermissionStatusJson(): JSONObject {
        val canInstall = try {
            packageManager.canRequestPackageInstalls()
        } catch (_: Exception) {
            false
        }

        val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val ignoringBattery = try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(packageName) == true
        } catch (_: Exception) {
            false
        }

        return JSONObject().apply {
            put("canInstallPackages", canInstall)
            put("notificationsGranted", notificationsGranted)
            put("ignoringBatteryOptimizations", ignoringBattery)
        }
    }

    override fun getAppContext(): Context = applicationContext

    companion object {
        private const val BRIDGE_NAME = "AndroidBridge"
        private const val APP_ORIGIN = "https://appassets.androidplatform.net"
        private const val ENTRY_URL = "$APP_ORIGIN/assets/web/index.html"
    }
}
