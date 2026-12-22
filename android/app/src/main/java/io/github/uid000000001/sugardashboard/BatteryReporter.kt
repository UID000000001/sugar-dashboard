package io.github.uid000000001.sugardashboard

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

data class BatterySnapshot(
    val level: Int,
    val state: String,
    val stateLabel: String,
    val model: String
)

data class BatteryReportResult(
    val ok: Boolean,
    val message: String,
    val skipped: Boolean = false
)

/**
 * Reads native Android battery state (no extra permissions required) and
 * dispatches repository_dispatch event_type="battery" to GitHub Actions.
 */
class BatteryReporter(
    context: Context,
    private val prefs: SecurePrefs
) {
    private val appContext = context.applicationContext

    fun readSnapshot(): BatterySnapshot {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val rawLevel = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val rawScale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1

        val level = if (rawLevel >= 0 && rawScale > 0) {
            ((rawLevel * 100f) / rawScale).toInt().coerceIn(0, 100)
        } else {
            val manager = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: -1
        }

        val (state, stateLabel) = when (status) {
            BatteryManager.BATTERY_STATUS_FULL -> "full" to "已充满"
            BatteryManager.BATTERY_STATUS_CHARGING -> "charging" to "充电中"
            else -> "unplugged" to "使用中"
        }

        val model = (Build.MODEL ?: "Android").trim().ifBlank { "Android" }
        return BatterySnapshot(level = level, state = state, stateLabel = stateLabel, model = model)
    }

    fun report(force: Boolean): BatteryReportResult {
        val snapshot = readSnapshot()
        if (snapshot.level < 0) {
            return BatteryReportResult(ok = false, message = "无法读取本机电量")
        }

        val token = prefs.getEffectiveBatteryToken()
        if (token.isBlank()) {
            val msg = "缺少上报 Token：请先解锁实时数据或填写独立 PAT"
            if (force) prefs.lastBatteryReportMsg = msg
            return BatteryReportResult(ok = false, message = msg)
        }

        val repo = prefs.batteryRepo
        if (!SecurePrefs.isValidRepo(repo)) {
            val msg = "仓库地址无效，请检查数据源配置"
            if (force) prefs.lastBatteryReportMsg = msg
            return BatteryReportResult(ok = false, message = msg)
        }

        val now = System.currentTimeMillis()
        if (!force && shouldSkipDuplicate(snapshot, now)) {
            return BatteryReportResult(ok = true, message = "电量未变化，跳过重复上报", skipped = true)
        }

        val body = JSONObject().apply {
            put("event_type", "battery")
            put("client_payload", JSONObject().apply {
                put("deviceId", prefs.batteryDeviceId)
                put("name", prefs.batteryDeviceName)
                put("level", snapshot.level)
                put("icon", prefs.batteryIcon)
                put("state", snapshot.state)
            })
        }.toString()

        var connection: HttpURLConnection? = null
        return try {
            connection = (URL("https://api.github.com/repos/$repo/dispatches").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 12_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("User-Agent", "SugarDashboard-Android/${BuildConfig.VERSION_NAME}")
            }

            connection.outputStream.use { out ->
                out.write(body.toByteArray(Charsets.UTF_8))
            }

            val code = connection.responseCode
            if (code in 200..299) {
                val stamp = formatShanghaiTime(now)
                val msg = "已上报 ${snapshot.level}%（${snapshot.stateLabel}）· $stamp"
                prefs.lastBatteryReportAt = now
                prefs.lastBatteryReportLevel = snapshot.level
                prefs.lastBatteryReportState = snapshot.state
                prefs.lastBatteryReportMsg = msg
                BatteryReportResult(ok = true, message = msg)
            } else {
                val hint = when (code) {
                    401, 403 -> "Token 无效或缺少 Actions: write 权限（HTTP $code）"
                    404 -> "仓库 $repo 未找到或 Token 无权访问（HTTP 404）"
                    else -> "GitHub Dispatch 失败（HTTP $code）"
                }
                prefs.lastBatteryReportMsg = hint
                BatteryReportResult(ok = false, message = hint)
            }
        } catch (error: Exception) {
            val msg = "网络异常，电量上报失败"
            prefs.lastBatteryReportMsg = msg
            BatteryReportResult(ok = false, message = msg)
        } finally {
            connection?.disconnect()
        }
    }

    private fun shouldSkipDuplicate(snapshot: BatterySnapshot, now: Long): Boolean {
        val lastAt = prefs.lastBatteryReportAt
        if (lastAt <= 0L) return false
        val elapsedMs = now - lastAt
        val levelDelta = abs(snapshot.level - prefs.lastBatteryReportLevel)
        val sameState = snapshot.state == prefs.lastBatteryReportState
        return elapsedMs < MIN_AUTO_INTERVAL_MS && levelDelta < 2 && sameState
    }

    private fun formatShanghaiTime(millis: Long): String {
        val formatter = SimpleDateFormat("HH:mm", Locale.CHINA)
        formatter.timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        return formatter.format(Date(millis))
    }

    companion object {
        private const val MIN_AUTO_INTERVAL_MS = 10 * 60 * 1000L
    }
}
