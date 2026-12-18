package com.findvideo.app.data.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ServerConfigState(
    val activeBaseUrl: String = SettingsStore.DEFAULT_PUBLIC_URL,
    val lanBaseUrl: String = SettingsStore.DEFAULT_LAN_URL,
    val publicBaseUrl: String = SettingsStore.DEFAULT_PUBLIC_URL,
    val onboardingCompleted: Boolean = false,
    val backendSkipped: Boolean = false,
    val sessionCookie: String = ""
)

class SettingsStore(context: Context) {

    private val prefs: SharedPreferences = createPrefs(context)

    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<ServerConfigState> = _state.asStateFlow()

    private fun createPrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "findvideo_secure_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            context.getSharedPreferences("findvideo_fallback_prefs", Context.MODE_PRIVATE)
        }
    }

    private fun loadState(): ServerConfigState {
        return ServerConfigState(
            activeBaseUrl = prefs.getString(KEY_ACTIVE_URL, DEFAULT_PUBLIC_URL) ?: DEFAULT_PUBLIC_URL,
            lanBaseUrl = prefs.getString(KEY_LAN_URL, DEFAULT_LAN_URL) ?: DEFAULT_LAN_URL,
            publicBaseUrl = prefs.getString(KEY_PUBLIC_URL, DEFAULT_PUBLIC_URL) ?: DEFAULT_PUBLIC_URL,
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_DONE, false),
            backendSkipped = prefs.getBoolean(KEY_BACKEND_SKIPPED, false),
            sessionCookie = prefs.getString(KEY_SESSION_COOKIE, "") ?: ""
        )
    }

    fun normalizeUrl(raw: String): String = normalizeServerUrl(raw)

    fun defaultAccessPassword(): String {
        return DEFAULT_ACCESS_MASK.map { (it xor DEFAULT_ACCESS_KEY).toChar() }.joinToString("")
    }

    fun updateServerUrls(activeUrl: String, lanUrl: String? = null, publicUrl: String? = null) {
        val normalizedActive = normalizeUrl(activeUrl)
        val editor = prefs.edit().putString(KEY_ACTIVE_URL, normalizedActive)
        if (lanUrl != null) editor.putString(KEY_LAN_URL, normalizeUrl(lanUrl))
        if (publicUrl != null) editor.putString(KEY_PUBLIC_URL, normalizeUrl(publicUrl))
        editor.apply()
        _state.value = loadState()
    }

    fun saveSessionCookie(cookieHeader: String) {
        prefs.edit().putString(KEY_SESSION_COOKIE, cookieHeader).apply()
        _state.value = loadState()
    }

    fun markOnboardingDone(skippedBackend: Boolean) {
        prefs.edit()
            .putBoolean(KEY_ONBOARDING_DONE, true)
            .putBoolean(KEY_BACKEND_SKIPPED, skippedBackend)
            .apply()
        _state.value = loadState()
    }

    fun clearSession() {
        prefs.edit().remove(KEY_SESSION_COOKIE).apply()
        _state.value = loadState()
    }

    companion object {
        const val DEFAULT_PUBLIC_URL = "https://ai.zsitai.xyz"
        const val DEFAULT_LAN_URL = "http://192.168.1.100:8000"

        private const val KEY_ACTIVE_URL = "active_base_url"
        private const val KEY_LAN_URL = "lan_base_url"
        private const val KEY_PUBLIC_URL = "public_base_url"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_BACKEND_SKIPPED = "backend_skipped"
        private const val KEY_SESSION_COOKIE = "fv_session_cookie"

        private const val DEFAULT_ACCESS_KEY = 0x5A
        private val DEFAULT_ACCESS_MASK = intArrayOf(
            0x36, 0x30, 0x36, 0x68, 0x6A, 0x6A, 0x6C, 0x6B, 0x6B, 0x6A, 0x6D
        )

        fun normalizeServerUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                return trimmed
            }
            val lower = trimmed.lowercase()
            val isLocalOrIp = lower.startsWith("localhost") ||
                lower.startsWith("127.") ||
                lower.startsWith("192.168.") ||
                lower.startsWith("10.") ||
                lower.startsWith("172.") ||
                ":" in lower
            return if (isLocalOrIp) "http://$trimmed" else "https://$trimmed"
        }
    }
}
