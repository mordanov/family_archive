package com.familyarchive.uploader.auth

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Persists the server base URL (`.../api/v1/`) and the device token. */
interface TokenStore {
    val serverUrl: String?
    val token: String?
    fun save(serverUrl: String, token: String)
    fun clear()
}

class EncryptedTokenStore(context: Context) : TokenStore {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "auth",
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    override val serverUrl: String? get() = prefs.getString("server_url", null)
    override val token: String? get() = prefs.getString("token", null)

    override fun save(serverUrl: String, token: String) {
        prefs.edit().putString("server_url", serverUrl).putString("token", token).apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }
}
