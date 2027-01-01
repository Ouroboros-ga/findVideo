package com.storybridge.app.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.storybridge.app.BuildConfig
import com.storybridge.app.data.model.AccountDto

data class SavedSession(
    val apiBaseUrl: String,
    val accessToken: String,
    val refreshToken: String,
    val account: AccountDto,
)

interface AuthStore {
    fun getApiBaseUrl(): String
    fun setApiBaseUrl(url: String)
    fun getSession(): SavedSession?
    fun saveSession(session: SavedSession)
    fun clearSession()
}

class AppPrivateAuthStore(context: Context, useEncryption: Boolean = true) : AuthStore {
    private val prefs: SharedPreferences = createPrefs(context, useEncryption)

    private fun createPrefs(context: Context, useEncryption: Boolean): SharedPreferences {
        if (!useEncryption) {
            return context.getSharedPreferences("storybridge_auth_plain", Context.MODE_PRIVATE)
        }
        return runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "storybridge_auth_secure",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrElse {
            context.getSharedPreferences("storybridge_auth_fallback", Context.MODE_PRIVATE)
        }
    }

    override fun getApiBaseUrl(): String =
        prefs.getString(KEY_API_BASE_URL, BuildConfig.DEFAULT_API_BASE_URL)
            ?.trimEnd('/')
            ?.ifBlank { BuildConfig.DEFAULT_API_BASE_URL }
            ?: BuildConfig.DEFAULT_API_BASE_URL

    override fun setApiBaseUrl(url: String) {
        prefs.edit().putString(KEY_API_BASE_URL, url.trim().trimEnd('/')).apply()
    }

    override fun getSession(): SavedSession? {
        val access = prefs.getString(KEY_ACCESS_TOKEN, null) ?: return null
        val refresh = prefs.getString(KEY_REFRESH_TOKEN, null) ?: return null
        val accountId = prefs.getString(KEY_ACCOUNT_ID, null) ?: return null
        val username = prefs.getString(KEY_USERNAME, null) ?: return null
        return SavedSession(
            apiBaseUrl = getApiBaseUrl(),
            accessToken = access,
            refreshToken = refresh,
            account = AccountDto(
                id = accountId,
                username = username,
                displayName = prefs.getString(KEY_DISPLAY_NAME, username) ?: username,
                slot = prefs.getInt(KEY_SLOT, 1),
                stHandle = prefs.getString(KEY_ST_HANDLE, username) ?: username,
                newApiAdminUrl = prefs.getString(KEY_NEW_API_ADMIN, "") ?: "",
            ),
        )
    }

    override fun saveSession(session: SavedSession) {
        prefs.edit()
            .putString(KEY_API_BASE_URL, session.apiBaseUrl.trimEnd('/'))
            .putString(KEY_ACCESS_TOKEN, session.accessToken)
            .putString(KEY_REFRESH_TOKEN, session.refreshToken)
            .putString(KEY_ACCOUNT_ID, session.account.id)
            .putString(KEY_USERNAME, session.account.username)
            .putString(KEY_DISPLAY_NAME, session.account.displayName)
            .putInt(KEY_SLOT, session.account.slot)
            .putString(KEY_ST_HANDLE, session.account.stHandle)
            .putString(KEY_NEW_API_ADMIN, session.account.newApiAdminUrl)
            .apply()
    }

    override fun clearSession() {
        val baseUrl = getApiBaseUrl()
        prefs.edit()
            .clear()
            .putString(KEY_API_BASE_URL, baseUrl)
            .apply()
    }

    companion object {
        private const val KEY_API_BASE_URL = "api_base_url"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_ACCOUNT_ID = "account_id"
        private const val KEY_USERNAME = "username"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_SLOT = "slot"
        private const val KEY_ST_HANDLE = "st_handle"
        private const val KEY_NEW_API_ADMIN = "new_api_admin_url"
    }
}
