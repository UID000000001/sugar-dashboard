package io.github.uid000000001.sugardashboard

import android.os.Build
import android.webkit.JavascriptInterface
import org.json.JSONObject

/**
 * JavascriptInterface exposed as `window.SugarAndroid` exclusively to the
 * bundled dashboard origin (https://appassets.androidplatform.net).
 */
class SugarJsBridge(
    private val prefs: SecurePrefs,
    private val batteryReporter: BatteryReporter,
    private val liveDataProxy: LiveDataProxy,
    private val host: HostCallbacks
) {
    interface HostCallbacks {
        fun onThemeChanged(theme: String)
        fun onSwipeRefreshEnabledChanged(enabled: Boolean)
        fun onRefreshComplete()
        fun onTriggerBatteryReportNow()
        fun onScheduleBatteryWorker(enabled: Boolean)
        fun onLiveUnlockedMaybeReportBattery()
        fun onOpenExternalUrl(url: String)
    }

    @JavascriptInterface
    fun getAppInfoJson(): String {
        return JSONObject().apply {
            put("versionName", BuildConfig.VERSION_NAME)
            put("versionCode", BuildConfig.VERSION_CODE)
            put("sdkInt", Build.VERSION.SDK_INT)
            put("model", Build.MODEL ?: "Android")
            put("defaultLiveUrl", SecurePrefs.DEFAULT_LIVE_DATA_URL)
        }.toString()
    }

    @JavascriptInterface
    fun getConfigJson(): String {
        return JSONObject().apply {
            put("liveDataUrl", prefs.liveDataUrl)
            put("rememberPassphrase", prefs.rememberPassphrase)
            put("hasSavedPassphrase", prefs.hasSavedPassphrase())
            put("batteryEnabled", prefs.batteryEnabled)
            put("batteryDeviceId", prefs.batteryDeviceId)
            put("batteryDeviceName", prefs.batteryDeviceName)
            put("batteryIcon", prefs.batteryIcon)
            put("batteryRepo", prefs.batteryRepo)
            put("hasSyncToken", prefs.hasSyncToken())
            put("hasCustomToken", prefs.hasCustomBatteryToken())
            put("lastBatteryReportMsg", prefs.lastBatteryReportMsg)
        }.toString()
    }

    @JavascriptInterface
    fun getSavedPassphrase(): String = prefs.getSavedPassphrase()

    @JavascriptInterface
    fun savePassphrase(passphrase: String?) {
        if (passphrase != null) {
            prefs.savePassphrase(passphrase)
        }
    }

    @JavascriptInterface
    fun clearSavedPassphrase() {
        prefs.clearSavedPassphrase()
    }

    @JavascriptInterface
    fun setRememberPassphrase(enabled: Boolean) {
        prefs.rememberPassphrase = enabled
        if (!enabled) {
            prefs.clearSavedPassphrase()
        }
    }

    @JavascriptInterface
    fun setLiveDataUrl(url: String?): Boolean {
        val candidate = url?.trim().orEmpty()
        if (!SecurePrefs.isValidHttpUrl(candidate)) return false
        prefs.liveDataUrl = candidate
        val derived = SecurePrefs.deriveRepoFromUrl(candidate)
        if (SecurePrefs.isValidRepo(derived)) {
            prefs.batteryRepo = derived
        }
        liveDataProxy.clearCache()
        return true
    }

    @JavascriptInterface
    fun resetLiveDataUrl(): String {
        prefs.liveDataUrl = SecurePrefs.DEFAULT_LIVE_DATA_URL
        prefs.batteryRepo = SecurePrefs.DEFAULT_REPO
        liveDataProxy.clearCache()
        return SecurePrefs.DEFAULT_LIVE_DATA_URL
    }

    @JavascriptInterface
    fun onLiveUnlocked(repo: String?, syncToken: String?) {
        if (!repo.isNullOrBlank() && SecurePrefs.isValidRepo(repo)) {
            prefs.batteryRepo = repo.trim()
        }
        if (!syncToken.isNullOrBlank()) {
            prefs.saveSyncToken(syncToken)
        }
        host.onLiveUnlockedMaybeReportBattery()
    }

    @JavascriptInterface
    fun getBatteryInfoJson(): String {
        val snapshot = batteryReporter.readSnapshot()
        return JSONObject().apply {
            put("level", snapshot.level)
            put("state", snapshot.state)
            put("stateLabel", snapshot.stateLabel)
            put("model", snapshot.model)
        }.toString()
    }

    @JavascriptInterface
    fun saveBatteryConfig(
        enabled: Boolean,
        deviceId: String?,
        deviceName: String?,
        icon: String?,
        customToken: String?,
        clearCustomToken: Boolean
    ) {
        prefs.batteryEnabled = enabled
        if (!deviceId.isNullOrBlank()) prefs.batteryDeviceId = deviceId
        if (!deviceName.isNullOrBlank()) prefs.batteryDeviceName = deviceName
        if (!icon.isNullOrBlank()) prefs.batteryIcon = icon
        if (clearCustomToken) {
            prefs.saveCustomBatteryToken("")
        } else if (!customToken.isNullOrBlank()) {
            prefs.saveCustomBatteryToken(customToken)
        }
        host.onScheduleBatteryWorker(enabled)
    }

    @JavascriptInterface
    fun reportBatteryNow() {
        host.onTriggerBatteryReportNow()
    }

    @JavascriptInterface
    fun clearLiveCache() {
        liveDataProxy.clearCache()
    }

    @JavascriptInterface
    fun onThemeChanged(theme: String?) {
        val resolved = if (theme == "light") "light" else "dark"
        prefs.lastTheme = resolved
        host.onThemeChanged(resolved)
    }

    @JavascriptInterface
    fun setSwipeRefreshEnabled(enabled: Boolean) {
        host.onSwipeRefreshEnabledChanged(enabled)
    }

    @JavascriptInterface
    fun onRefreshComplete(ignored: String?) {
        host.onRefreshComplete()
    }

    @JavascriptInterface
    fun openExternalUrl(url: String?) {
        if (!url.isNullOrBlank() && SecurePrefs.isValidHttpUrl(url)) {
            host.onOpenExternalUrl(url.trim())
        }
    }
}
