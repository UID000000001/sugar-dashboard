package io.github.uid000000001.sugardashboard

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MainActivity : AppCompatActivity(), SugarJsBridge.HostCallbacks {

    private lateinit var prefs: SecurePrefs
    private lateinit var liveDataProxy: LiveDataProxy
    private lateinit var batteryReporter: BatteryReporter
    private lateinit var assetLoader: WebViewAssetLoader
    private lateinit var rootContainer: FrameLayout
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var webView: WebView

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pageReady = false
    private var overlayOpen = false
    private var topInsetDp = 0
    private var bottomInsetDp = 0
    private var lastBackPressedAt = 0L

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = filePathCallback
            filePathCallback = null
            if (callback == null) return@registerForActivityResult

            val uris = extractResultUris(result.resultCode, result.data)
            callback.onReceiveValue(uris)
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        prefs = SecurePrefs(this)
        liveDataProxy = LiveDataProxy(this, prefs)
        batteryReporter = BatteryReporter(this, prefs)

        configureEdgeToEdge()

        assetLoader = WebViewAssetLoader.Builder()
            .setDomain(APP_DOMAIN)
            .addPathHandler("/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        rootContainer = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        swipeRefresh = SwipeRefreshLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setColorSchemeColors(
                Color.parseColor("#FF9EC7"),
                Color.parseColor("#BDA7FF"),
                Color.parseColor("#8FE3D5")
            )
            setOnRefreshListener {
                if (pageReady) {
                    webView.evaluateJavascript("window.__sugarAndroidRefresh && window.__sugarAndroidRefresh();", null)
                } else {
                    isRefreshing = false
                }
            }
        }

        webView = createWebView()
        swipeRefresh.addView(
            webView,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        swipeRefresh.setOnChildScrollUpCallback { _, _ ->
            overlayOpen || webView.scrollY > 0
        }

        rootContainer.addView(swipeRefresh)
        setContentView(rootContainer)

        applyNativeThemeChrome(prefs.lastTheme)
        setupWindowInsets()
        setupBackNavigation()

        if (prefs.batteryEnabled) {
            BatterySyncWorker.syncSchedule(this, true)
        }

        if (savedInstanceState == null) {
            webView.loadUrl(APP_ENTRY_URL)
        } else {
            webView.restoreState(savedInstanceState)
        }
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        if (pageReady) {
            pushInsetsToWeb()
            webView.evaluateJavascript("window.__sugarOnResume && window.__sugarOnResume();", null)
        }
        if (prefs.batteryEnabled) {
            lifecycleScope.launch(Dispatchers.IO) {
                batteryReporter.report(force = false)
            }
        }
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        swipeRefresh.removeView(webView)
        webView.stopLoading()
        webView.removeJavascriptInterface("SugarAndroid")
        webView.destroy()
        super.onDestroy()
    }

    private fun configureEdgeToEdge() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, windowInsets ->
            val systemBars = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val imeInsets = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
            val density = resources.displayMetrics.density.coerceAtLeast(1f)

            topInsetDp = (systemBars.top / density + 0.5f).toInt()
            bottomInsetDp = if (imeInsets.bottom > 0) 0 else (systemBars.bottom / density + 0.5f).toInt()

            // Resize container bottom for soft keyboard while preserving edge-to-edge under nav bar
            view.setPadding(0, 0, 0, imeInsets.bottom)

            swipeRefresh.setProgressViewOffset(
                true,
                systemBars.top + (12 * density).toInt(),
                systemBars.top + (68 * density).toInt()
            )

            pushInsetsToWeb()
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(rootContainer)
    }

    private fun pushInsetsToWeb() {
        if (!pageReady) return
        webView.evaluateJavascript(
            "window.__sugarApplyInsets && window.__sugarApplyInsets($topInsetDp, $bottomInsetDp);",
            null
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        return WebView(this).apply {
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = WebView.OVER_SCROLL_NEVER

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = true
                setSupportMultipleWindows(true)
                javaScriptCanOpenWindowsAutomatically = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = WebSettings.LOAD_DEFAULT
                textZoom = 100
            }

            addJavascriptInterface(
                SugarJsBridge(prefs, batteryReporter, liveDataProxy, this@MainActivity),
                "SugarAndroid"
            )

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    val uri = request.url
                    if (uri.host == APP_DOMAIN) {
                        if (uri.path == LIVE_DATA_ASSET_PATH) {
                            return liveDataProxy.fetchAsWebResource(uri.encodedQuery)
                        }
                        val response = assetLoader.shouldInterceptRequest(uri)
                        if (response != null) {
                            // Ensure WOFF2 font MIME type is set consistently across all Android API levels
                            if (uri.path?.endsWith(".woff2", ignoreCase = true) == true) {
                                response.mimeType = "font/woff2"
                            }
                            return response
                        }
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    val uri = request.url ?: return false
                    if (uri.host == APP_DOMAIN) {
                        return false
                    }
                    val scheme = uri.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https" || scheme == "mailto") {
                        openInExternalBrowser(uri)
                        return true
                    }
                    return false
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    pageReady = true
                    pushInsetsToWeb()
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView,
                    callback: ValueCallback<Array<Uri>>,
                    params: FileChooserParams
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback

                    val allowMultiple = params.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                    val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
                        putExtra(
                            Intent.EXTRA_MIME_TYPES,
                            arrayOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/avif")
                        )
                    }

                    return try {
                        fileChooserLauncher.launch(Intent.createChooser(intent, "选择背景图片"))
                        true
                    } catch (error: Exception) {
                        filePathCallback?.onReceiveValue(null)
                        filePathCallback = null
                        Toast.makeText(this@MainActivity, "无法打开图片选择器", Toast.LENGTH_SHORT).show()
                        false
                    }
                }

                override fun onCreateWindow(
                    view: WebView,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    val href = view.hitTestResult.extra
                    if (!href.isNullOrBlank() && SecurePrefs.isValidHttpUrl(href)) {
                        openInExternalBrowser(Uri.parse(href))
                        return false
                    }

                    // Fallback for JS/anchor target="_blank" when HitTestResult has no URL
                    val tempWebView = WebView(this@MainActivity).apply {
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                v: WebView,
                                req: WebResourceRequest
                            ): Boolean {
                                req.url?.let { openInExternalBrowser(it) }
                                v.destroy()
                                return true
                            }
                        }
                    }
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    transport.webView = tempWebView
                    resultMsg.sendToTarget()
                    return true
                }
            }
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!pageReady) {
                    handleDoubleBackExit()
                    return
                }

                webView.evaluateJavascript(
                    "(function(){ return Boolean(window.__sugarAndroidHandleBack && window.__sugarAndroidHandleBack()); })()"
                ) { result ->
                    if (result == "true") {
                        return@evaluateJavascript
                    }
                    if (webView.canGoBack()) {
                        webView.goBack()
                    } else {
                        handleDoubleBackExit()
                    }
                }
            }
        })
    }

    private fun handleDoubleBackExit() {
        val now = System.currentTimeMillis()
        if (now - lastBackPressedAt <= 2000L) {
            finish()
        } else {
            lastBackPressedAt = now
            Toast.makeText(this, "再按一次退出 Sugar Life", Toast.LENGTH_SHORT).show()
        }
    }

    private fun extractResultUris(resultCode: Int, data: Intent?): Array<Uri>? {
        if (resultCode != Activity.RESULT_OK || data == null) return null
        val clip = data.clipData
        if (clip != null && clip.itemCount > 0) {
            return Array(clip.itemCount) { index -> clip.getItemAt(index).uri }
        }
        val single = data.data
        return if (single != null) arrayOf(single) else null
    }

    private fun applyNativeThemeChrome(theme: String) {
        val isLight = theme == "light"
        val bgColor = Color.parseColor(if (isLight) "#FBF7FF" else "#0B0813")
        val refreshBg = Color.parseColor(if (isLight) "#FFFFFF" else "#1D142E")

        window.decorView.setBackgroundColor(bgColor)
        rootContainer.setBackgroundColor(bgColor)
        webView.setBackgroundColor(bgColor)
        swipeRefresh.setProgressBackgroundColorSchemeColor(refreshBg)

        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = isLight
        controller.isAppearanceLightNavigationBars = isLight
    }

    private fun openInExternalBrowser(uri: Uri) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        }.onFailure {
            Toast.makeText(this, "无法打开外部链接", Toast.LENGTH_SHORT).show()
        }
    }

    /* ---------------------------------------------------------
       SugarJsBridge.HostCallbacks
       --------------------------------------------------------- */

    override fun onThemeChanged(theme: String) {
        runOnUiThread {
            applyNativeThemeChrome(theme)
        }
    }

    override fun onSwipeRefreshEnabledChanged(enabled: Boolean) {
        runOnUiThread {
            overlayOpen = !enabled
            swipeRefresh.isEnabled = enabled
            if (!enabled && swipeRefresh.isRefreshing) {
                swipeRefresh.isRefreshing = false
            }
        }
    }

    override fun onRefreshComplete() {
        runOnUiThread {
            swipeRefresh.isRefreshing = false
        }
    }

    override fun onTriggerBatteryReportNow() {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                batteryReporter.report(force = true)
            }
            val payload = JSONObject().apply {
                put("ok", result.ok)
                put("message", result.message)
            }.toString()
            val quoted = JSONObject.quote(payload)
            webView.evaluateJavascript(
                "window.__sugarOnBatteryReportResult && window.__sugarOnBatteryReportResult($quoted);",
                null
            )
        }
    }

    override fun onScheduleBatteryWorker(enabled: Boolean) {
        BatterySyncWorker.syncSchedule(this, enabled)
    }

    override fun onLiveUnlockedMaybeReportBattery() {
        if (!prefs.batteryEnabled) return
        lifecycleScope.launch(Dispatchers.IO) {
            batteryReporter.report(force = false)
        }
    }

    override fun onOpenExternalUrl(url: String) {
        runOnUiThread {
            openInExternalBrowser(Uri.parse(url))
        }
    }

    companion object {
        private const val APP_DOMAIN = "appassets.androidplatform.net"
        private const val APP_ENTRY_URL = "https://$APP_DOMAIN/www/index.html"
        private const val LIVE_DATA_ASSET_PATH = "/www/assets/live.enc.json"
    }
}
