package io.github.uid000000001.sugardashboard

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.webkit.WebResourceResponse
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Intercepts requests for /www/assets/live.enc.json inside the WebView,
 * fetches the real-time encrypted payload from the configured remote URL,
 * caches the latest valid payload on disk, and falls back to offline cache
 * whenever the network is unavailable.
 */
class LiveDataProxy(
    context: Context,
    private val prefs: SecurePrefs
) {
    private val appContext = context.applicationContext
    private val cacheFile = File(appContext.filesDir, CACHE_FILE_NAME)

    fun fetchAsWebResource(cacheBustQuery: String?): WebResourceResponse {
        val remoteBytes = if (hasNetworkConnection()) fetchRemoteBytes(cacheBustQuery) else null
        if (remoteBytes != null) {
            saveCache(remoteBytes)
            return jsonResponse(remoteBytes, cacheHeader = "network")
        }

        val cachedBytes = readCache()
        if (cachedBytes != null) {
            return jsonResponse(cachedBytes, cacheHeader = "offline-cache")
        }

        val notFound = """{"error":"live data unavailable"}""".toByteArray(Charsets.UTF_8)
        return WebResourceResponse(
            "application/json",
            "utf-8",
            404,
            "Not Found",
            mapOf(
                "Cache-Control" to "no-store",
                "Access-Control-Allow-Origin" to "*"
            ),
            ByteArrayInputStream(notFound)
        )
    }

    fun clearCache() {
        runCatching {
            if (cacheFile.exists()) cacheFile.delete()
        }
    }

    private fun hasNetworkConnection(): Boolean {
        return runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching true
            val network = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    private fun fetchRemoteBytes(cacheBustQuery: String?): ByteArray? {
        val baseUrl = prefs.liveDataUrl
        if (!SecurePrefs.isValidHttpUrl(baseUrl)) return null

        val targetUrl = buildTargetUrl(baseUrl, cacheBustQuery)
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("User-Agent", "SugarDashboard-Android/${BuildConfig.VERSION_NAME}")
            }

            if (connection.responseCode !in 200..299) {
                return null
            }

            val bytes = connection.inputStream.use { it.readBytes() }
            if (isValidEncryptedPayload(bytes)) bytes else null
        } catch (error: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun saveCache(bytes: ByteArray) {
        runCatching {
            val tmp = File(cacheFile.parentFile, "$CACHE_FILE_NAME.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(cacheFile)) {
                cacheFile.writeBytes(bytes)
                tmp.delete()
            }
        }
    }

    private fun readCache(): ByteArray? {
        return runCatching {
            if (!cacheFile.exists()) return null
            val bytes = cacheFile.readBytes()
            if (isValidEncryptedPayload(bytes)) bytes else null
        }.getOrNull()
    }

    private fun jsonResponse(bytes: ByteArray, cacheHeader: String): WebResourceResponse {
        return WebResourceResponse(
            "application/json",
            "utf-8",
            200,
            "OK",
            mapOf(
                "Cache-Control" to "no-store",
                "Access-Control-Allow-Origin" to "*",
                "X-Sugar-Source" to cacheHeader
            ),
            ByteArrayInputStream(bytes)
        )
    }

    companion object {
        private const val CACHE_FILE_NAME = "live_cache.enc.json"
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 10_000

        internal fun buildTargetUrl(baseUrl: String, query: String?): String {
            val q = query?.trim().orEmpty()
            if (q.isEmpty()) return baseUrl
            val sep = if (baseUrl.contains("?")) "&" else "?"
            return "$baseUrl$sep$q"
        }

        internal fun isValidEncryptedPayload(bytes: ByteArray): Boolean {
            if (bytes.isEmpty() || bytes.size > 2 * 1024 * 1024) return false
            return try {
                val json = JSONObject(String(bytes, Charsets.UTF_8))
                json.optInt("v", -1) == 1 && json.optString("data", "").isNotBlank()
            } catch (error: Exception) {
                false
            }
        }
    }
}
