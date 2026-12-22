package io.github.uid000000001.sugardashboard

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.net.URI
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Manages app configuration and Android Keystore AES-256-GCM encrypted secrets
 * (live data passphrase, synced GitHub Actions token, and optional custom battery PAT).
 */
class SecurePrefs(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var liveDataUrl: String
        get() = prefs.getString(KEY_LIVE_DATA_URL, DEFAULT_LIVE_DATA_URL) ?: DEFAULT_LIVE_DATA_URL
        set(value) {
            prefs.edit().putString(KEY_LIVE_DATA_URL, value.trim()).apply()
        }

    var rememberPassphrase: Boolean
        get() = prefs.getBoolean(KEY_REMEMBER_PASS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_REMEMBER_PASS, value).apply()
        }

    var lastTheme: String
        get() = prefs.getString(KEY_LAST_THEME, "dark") ?: "dark"
        set(value) {
            val normalized = if (value == "light") "light" else "dark"
            prefs.edit().putString(KEY_LAST_THEME, normalized).apply()
        }

    var batteryEnabled: Boolean
        get() = prefs.getBoolean(KEY_BATTERY_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_BATTERY_ENABLED, value).apply()
        }

    var batteryDeviceId: String
        get() = prefs.getString(KEY_BATTERY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }
            ?: defaultDeviceId()
        set(value) {
            prefs.edit().putString(KEY_BATTERY_DEVICE_ID, sanitizeDeviceId(value)).apply()
        }

    var batteryDeviceName: String
        get() = prefs.getString(KEY_BATTERY_DEVICE_NAME, null)?.takeIf { it.isNotBlank() }
            ?: defaultDeviceName()
        set(value) {
            val clean = value.trim().take(40).ifBlank { defaultDeviceName() }
            prefs.edit().putString(KEY_BATTERY_DEVICE_NAME, clean).apply()
        }

    var batteryIcon: String
        get() = prefs.getString(KEY_BATTERY_ICON, null)?.takeIf { it in VALID_ICONS }
            ?: defaultDeviceIcon()
        set(value) {
            val clean = if (value in VALID_ICONS) value else "phone"
            prefs.edit().putString(KEY_BATTERY_ICON, clean).apply()
        }

    var batteryRepo: String
        get() = prefs.getString(KEY_BATTERY_REPO, null)?.takeIf { isValidRepo(it) }
            ?: deriveRepoFromUrl(liveDataUrl).takeIf { isValidRepo(it) }
            ?: DEFAULT_REPO
        set(value) {
            if (isValidRepo(value)) {
                prefs.edit().putString(KEY_BATTERY_REPO, value.trim()).apply()
            }
        }

    var lastBatteryReportAt: Long
        get() = prefs.getLong(KEY_LAST_BATTERY_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_BATTERY_AT, value).apply()
        }

    var lastBatteryReportLevel: Int
        get() = prefs.getInt(KEY_LAST_BATTERY_LEVEL, -1)
        set(value) {
            prefs.edit().putInt(KEY_LAST_BATTERY_LEVEL, value).apply()
        }

    var lastBatteryReportState: String
        get() = prefs.getString(KEY_LAST_BATTERY_STATE, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_LAST_BATTERY_STATE, value).apply()
        }

    var lastBatteryReportMsg: String
        get() = prefs.getString(KEY_LAST_BATTERY_MSG, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_LAST_BATTERY_MSG, value).apply()
        }

    fun getSavedPassphrase(): String {
        if (!rememberPassphrase) return ""
        return getSecret(KEY_ENC_PASSPHRASE)
    }

    fun savePassphrase(passphrase: String) {
        if (passphrase.isBlank()) {
            clearSavedPassphrase()
            return
        }
        putSecret(KEY_ENC_PASSPHRASE, passphrase)
    }

    fun clearSavedPassphrase() {
        prefs.edit().remove(KEY_ENC_PASSPHRASE).apply()
    }

    fun hasSavedPassphrase(): Boolean = getSecret(KEY_ENC_PASSPHRASE).isNotEmpty()

    fun getSyncToken(): String = getSecret(KEY_ENC_SYNC_TOKEN)

    fun saveSyncToken(token: String) {
        if (token.isBlank()) {
            prefs.edit().remove(KEY_ENC_SYNC_TOKEN).apply()
        } else {
            putSecret(KEY_ENC_SYNC_TOKEN, token.trim())
        }
    }

    fun hasSyncToken(): Boolean = getSyncToken().isNotEmpty()

    fun getCustomBatteryToken(): String = getSecret(KEY_ENC_BATTERY_TOKEN)

    fun saveCustomBatteryToken(token: String) {
        if (token.isBlank()) {
            prefs.edit().remove(KEY_ENC_BATTERY_TOKEN).apply()
        } else {
            putSecret(KEY_ENC_BATTERY_TOKEN, token.trim())
        }
    }

    fun hasCustomBatteryToken(): Boolean = getCustomBatteryToken().isNotEmpty()

    fun getEffectiveBatteryToken(): String {
        return getCustomBatteryToken().ifBlank { getSyncToken() }
    }

    private fun defaultDeviceName(): String {
        val manufacturer = (Build.MANUFACTURER ?: "").trim()
        val model = (Build.MODEL ?: "Android").trim()
        val full = if (manufacturer.isNotBlank() &&
            !model.startsWith(manufacturer, ignoreCase = true)
        ) {
            "${manufacturer.replaceFirstChar { it.uppercase() }} $model"
        } else {
            model
        }
        return full.take(40).ifBlank { "Android Phone" }
    }

    private fun defaultDeviceId(): String = sanitizeDeviceId(defaultDeviceName())

    private fun defaultDeviceIcon(): String {
        val smallestWidthDp = appContext.resources.configuration.smallestScreenWidthDp
        return if (smallestWidthDp >= 600) "tablet" else "phone"
    }

    private fun putSecret(key: String, plainText: String) {
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + encrypted.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
            val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
            prefs.edit().putString(key, encoded).apply()
        } catch (error: Exception) {
            // If keystore key became invalid, recreate once and retry
            recreateKey()
            runCatching {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
                val iv = cipher.iv
                val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
                val combined = ByteArray(1 + iv.size + encrypted.size)
                combined[0] = iv.size.toByte()
                System.arraycopy(iv, 0, combined, 1, iv.size)
                System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
                val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
                prefs.edit().putString(key, encoded).apply()
            }
        }
    }

    private fun getSecret(key: String): String {
        val encoded = prefs.getString(key, null) ?: return ""
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 14) return ""
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen <= 0 || combined.size <= 1 + ivLen) return ""
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (error: Exception) {
            prefs.edit().remove(key).apply()
            ""
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator =
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun recreateKey() {
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                keyStore.deleteEntry(KEY_ALIAS)
            }
        }
    }

    companion object {
        const val DEFAULT_REPO = "UID000000001/sugar-dashboard"
        const val DEFAULT_LIVE_DATA_URL =
            "https://uid000000001.github.io/sugar-dashboard/assets/live.enc.json"

        private const val PREFS_NAME = "sugar_dashboard_android_prefs"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "sugar_dashboard_master_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        private const val KEY_LIVE_DATA_URL = "live_data_url"
        private const val KEY_REMEMBER_PASS = "remember_passphrase"
        private const val KEY_LAST_THEME = "last_theme"
        private const val KEY_BATTERY_ENABLED = "battery_enabled"
        private const val KEY_BATTERY_DEVICE_ID = "battery_device_id"
        private const val KEY_BATTERY_DEVICE_NAME = "battery_device_name"
        private const val KEY_BATTERY_ICON = "battery_icon"
        private const val KEY_BATTERY_REPO = "battery_repo"
        private const val KEY_LAST_BATTERY_AT = "last_battery_at"
        private const val KEY_LAST_BATTERY_LEVEL = "last_battery_level"
        private const val KEY_LAST_BATTERY_STATE = "last_battery_state"
        private const val KEY_LAST_BATTERY_MSG = "last_battery_msg"

        private const val KEY_ENC_PASSPHRASE = "enc_passphrase"
        private const val KEY_ENC_SYNC_TOKEN = "enc_sync_token"
        private const val KEY_ENC_BATTERY_TOKEN = "enc_battery_token"

        private val VALID_ICONS = setOf("phone", "tablet", "watch")
        private val REPO_REGEX = Regex("^[^/\\s]+/[^/\\s]+$")

        fun sanitizeDeviceId(raw: String): String {
            val slug = raw.trim()
                .lowercase()
                .replace(Regex("[^a-z0-9-]+"), "-")
                .trim('-')
                .take(40)
            return slug.ifBlank { "android-phone" }
        }

        fun isValidHttpUrl(url: String): Boolean {
            return try {
                val uri = URI(url.trim())
                val scheme = uri.scheme?.lowercase()
                (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
            } catch (error: Exception) {
                false
            }
        }

        fun isValidRepo(repo: String): Boolean = REPO_REGEX.matches(repo.trim())

        fun deriveRepoFromUrl(url: String): String {
            return try {
                val uri = URI(url.trim())
                val host = uri.host?.lowercase() ?: return ""
                if (!host.endsWith(".github.io")) return ""
                val owner = host.removeSuffix(".github.io")
                val repo = uri.path?.split("/")?.firstOrNull { it.isNotBlank() } ?: return ""
                if (owner.isNotBlank() && repo.isNotBlank()) "$owner/$repo" else ""
            } catch (error: Exception) {
                ""
            }
        }
    }
}
