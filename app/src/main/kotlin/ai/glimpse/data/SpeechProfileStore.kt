package ai.glimpse.data

import ai.glimpse.audit.AuditCipher
import ai.glimpse.intent.SpeechProfile
import ai.glimpse.security.KeystoreAesGcmCipher
import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.Base64

private val Context.speechProfileDataStore by preferencesDataStore(name = "glimpse_speech_profile")

class SpeechProfileStore(
    context: Context,
    private val cipher: AuditCipher = KeystoreAesGcmCipher,
) {
    private val store = context.applicationContext.speechProfileDataStore
    val profileFlow = store.data.map { preferences ->
        val encoded = preferences[PROFILE] ?: return@map SpeechProfile()
        val plaintext = cipher.decrypt(Base64.getDecoder().decode(encoded))
        SpeechProfile.fromJson(plaintext.toString(Charsets.UTF_8))
    }

    suspend fun load(): SpeechProfile = profileFlow.first()

    suspend fun save(profile: SpeechProfile) {
        val encrypted = cipher.encrypt(profile.toJson().toByteArray(Charsets.UTF_8))
        store.edit { it[PROFILE] = Base64.getEncoder().encodeToString(encrypted) }
    }

    suspend fun clear() {
        store.edit { it.remove(PROFILE) }
    }

    private companion object {
        val PROFILE = stringPreferencesKey("profile_enc")
    }
}
