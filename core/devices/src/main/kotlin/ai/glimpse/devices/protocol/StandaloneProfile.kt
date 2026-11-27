package ai.glimpse.devices.protocol

import kotlinx.serialization.Serializable

@Serializable
data class ProfileContact(val name: String, val phoneE164: String)

@Serializable
data class ProfileMedicine(val brandName: String, val strength: String? = null)

/**
 * What the glasses need to work without the phone. Copied from the phone only when the user
 * turns on "Let my glasses work on their own", over the paired AES-GCM link, and stored on the
 * glasses encrypted with the Android Keystore. Cleared when the user turns it off.
 */
@Serializable
data class StandaloneProfile(
    val enabled: Boolean,
    val geminiApiKey: String = "",
    val wisprFlowApiKey: String = "",
    /** Gemini on Vertex AI (service-account JSON); preferred over the API key when present. */
    val vertexServiceAccountJson: String = "",
    /** Prebuilt Gemini voice for spoken answers. */
    val voiceName: String = "Sulafat",
    val userName: String = "",
    val trustedContacts: List<ProfileContact> = emptyList(),
    val medicines: List<ProfileMedicine> = emptyList(),
    /** Optional HTTPS endpoint for SOS from glasses with no SIM (e.g. an NGO helpline relay). */
    val sosWebhookUrl: String = "",
    val languageTag: String = "en-IN",
) {
    companion object {
        val DISABLED = StandaloneProfile(enabled = false)
    }
}

/** One request saved on the glasses for the phone. */
@Serializable
data class DeferredItem(val id: String, val utterance: String, val reason: String, val askedAtMs: Long)
