package ai.glimpse.data

import ai.glimpse.audit.AuditCipher
import ai.glimpse.security.KeystoreAesGcmCipher
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Base64

private val Context.secureSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "glimpse_secure_settings",
)

data class ApiKeySettings(
    val geminiApiKey: String = "",
    val wisprFlowApiKey: String = "",
) {
    val hasGeminiKey: Boolean get() = geminiApiKey.isNotBlank()
    val hasWisprKey: Boolean get() = wisprFlowApiKey.isNotBlank()
}

/**
 * Stores Gemini and optional Wispr Flow API keys in Jetpack DataStore,
 * encrypted at rest with an Android Keystore AES-GCM key.
 *
 * Never logs key material.
 */
class ApiKeyStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: AuditCipher = KeystoreAesGcmCipher,
) {
    constructor(context: Context, cipher: AuditCipher = KeystoreAesGcmCipher) : this(
        dataStore = context.applicationContext.secureSettingsDataStore,
        cipher = cipher,
    )

    val settingsFlow: Flow<ApiKeySettings> = dataStore.data.map { prefs ->
        ApiKeySettings(
            geminiApiKey = decryptValue(prefs[GEMINI_KEY_PREF]),
            wisprFlowApiKey = decryptValue(prefs[WISPR_KEY_PREF]),
        )
    }

    suspend fun saveKeys(geminiApiKey: String, wisprFlowApiKey: String) {
        val trimmedGemini = geminiApiKey.trim()
        val trimmedWispr = wisprFlowApiKey.trim()
        dataStore.edit { prefs ->
            if (trimmedGemini.isEmpty()) {
                prefs.remove(GEMINI_KEY_PREF)
            } else {
                prefs[GEMINI_KEY_PREF] = encryptValue(trimmedGemini)
            }
            if (trimmedWispr.isEmpty()) {
                prefs.remove(WISPR_KEY_PREF)
            } else {
                prefs[WISPR_KEY_PREF] = encryptValue(trimmedWispr)
            }
        }
    }

    suspend fun clearKeys() {
        dataStore.edit { prefs ->
            prefs.remove(GEMINI_KEY_PREF)
            prefs.remove(WISPR_KEY_PREF)
        }
    }

    private fun encryptValue(plaintext: String): String {
        val encrypted = cipher.encrypt(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }

    private fun decryptValue(encoded: String?): String {
        if (encoded.isNullOrBlank()) return ""
        return runCatching {
            val bytes = Base64.getDecoder().decode(encoded)
            cipher.decrypt(bytes).toString(Charsets.UTF_8)
        }.getOrDefault("")
    }

    private companion object {
        val GEMINI_KEY_PREF = stringPreferencesKey("gemini_api_key_enc")
        val WISPR_KEY_PREF = stringPreferencesKey("wispr_flow_api_key_enc")
    }
}
