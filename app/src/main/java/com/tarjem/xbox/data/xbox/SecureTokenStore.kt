package com.tarjem.xbox.data.xbox

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Stores Xbox OAuth2 / GSSV tokens encrypted via Android Keystore (AES-256-GCM).
 * Tokens never leave the device except when authenticating directly with Microsoft / Xbox servers.
 */
class SecureTokenStore(context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    private val prefs: SharedPreferences = run {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "tarjem_xbox_secure_tokens",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun load(): XboxTokens {
        val raw = prefs.getString(KEY_TOKENS, null) ?: return XboxTokens()
        return runCatching { json.decodeFromString<XboxTokens>(raw) }.getOrDefault(XboxTokens())
    }

    fun save(tokens: XboxTokens) {
        prefs.edit().putString(KEY_TOKENS, json.encodeToString(tokens)).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_TOKENS).apply()
    }

    companion object {
        private const val KEY_TOKENS = "xbox_tokens_json"
    }
}
