package ai.glimpse.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Where and how Gemini is called. Glimpse talks to Gemini models ONLY (no partner or other
 * Google models), either through the AI Studio API with a key, or through Vertex AI with a
 * service account.
 */
interface GeminiEndpoint {
    val isConfigured: Boolean

    /** URL and auth headers for `models/{model}:{method}`. */
    suspend fun target(model: String, method: String = "generateContent"): Pair<String, Map<String, String>>
}

class ApiKeyEndpoint(private val apiKeyProvider: () -> String, private val baseUrl: String = ModelConfig().baseUrl) : GeminiEndpoint {
    override val isConfigured: Boolean get() = apiKeyProvider().isNotBlank()

    override suspend fun target(model: String, method: String): Pair<String, Map<String, String>> {
        val key = apiKeyProvider().trim()
        if (key.isEmpty()) throw LlmException.InvalidResponseException("Gemini API key is not configured")
        return "${baseUrl.trimEnd('/')}/models/$model:$method" to mapOf("x-goog-api-key" to key)
    }
}

/**
 * The public Glimpse demo gateway (services/demo): Gemini on Vertex AI behind Cloudflare. The phone
 * holds no credential at all; the server allows only Glimpse's models and methods and rate-limits.
 * Used only when the user hasn't set up their own key.
 */
class DemoServerEndpoint(private val baseUrl: String) : GeminiEndpoint {
    override val isConfigured: Boolean get() = baseUrl.startsWith("https://")

    override suspend fun target(model: String, method: String): Pair<String, Map<String, String>> {
        require(model.startsWith("gemini-")) { "Only Gemini models are served by the demo gateway (got $model)" }
        if (!isConfigured) throw LlmException.InvalidResponseException("No Glimpse demo server in this build")
        return "${baseUrl.trimEnd('/')}/v1/models/$model:$method" to emptyMap()
    }
}

/** The fields Glimpse needs from a Google Cloud service-account JSON key. */
class ServiceAccount(val projectId: String, val clientEmail: String, val privateKeyPem: String, val tokenUri: String) {
    companion object {
        fun parse(json: String): ServiceAccount? = runCatching {
            val o = Json.parseToJsonElement(json) as JsonObject
            fun f(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            if (f("type") != "service_account") return null
            ServiceAccount(f("project_id")!!, f("client_email")!!, f("private_key")!!, f("token_uri") ?: "https://oauth2.googleapis.com/token")
        }.getOrNull()
    }
}

/**
 * Gemini on Vertex AI with a service account: an RS256-signed JWT is exchanged for a 1-hour
 * access token (cached), and requests go to the Google publisher endpoint for Gemini models.
 * Only `gemini-*` model IDs are allowed through.
 */
class VertexEndpoint(
    private val serviceAccount: () -> ServiceAccount?,
    private val location: String = "global",
    private val http: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build(),
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) : GeminiEndpoint {
    private val lock = Mutex()
    private var token: String? = null
    private var tokenExpiresAt = 0L
    private var tokenFor: String? = null

    override val isConfigured: Boolean get() = serviceAccount() != null

    override suspend fun target(model: String, method: String): Pair<String, Map<String, String>> {
        require(model.startsWith("gemini-")) { "Only Gemini models may be called with this credential (got $model)" }
        val sa = serviceAccount() ?: throw LlmException.InvalidResponseException("Vertex AI service account is not configured")
        val host = if (location == "global") "aiplatform.googleapis.com" else "$location-aiplatform.googleapis.com"
        val url = "https://$host/v1/projects/${sa.projectId}/locations/$location/publishers/google/models/$model:$method"
        return url to mapOf("Authorization" to "Bearer ${accessToken(sa)}")
    }

    private suspend fun accessToken(sa: ServiceAccount): String = lock.withLock {
        val now = clockSeconds()
        token?.takeIf { now < tokenExpiresAt - 120 && tokenFor == sa.clientEmail }?.let { return it }
        val assertion = signedJwt(sa, now)
        val body = FormBody.Builder()
            .add("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer")
            .add("assertion", assertion)
            .build()
        val response = withContext(Dispatchers.IO) {
            http.newCall(Request.Builder().url(sa.tokenUri).post(body).build()).execute().use { it.code to it.body.string() }
        }
        if (response.first !in 200..299) throw LlmException.HttpException(response.first, response.second, "Vertex AI sign-in failed (HTTP ${response.first}): ${response.second.take(300)}")
        val o = Json.parseToJsonElement(response.second) as JsonObject
        val t = (o["access_token"] as? JsonPrimitive)?.contentOrNull ?: throw LlmException.InvalidResponseException("No access token from Google")
        token = t
        tokenFor = sa.clientEmail
        tokenExpiresAt = now + ((o["expires_in"] as? JsonPrimitive)?.longOrNull ?: 3_600)
        t
    }

    internal fun signedJwt(sa: ServiceAccount, now: Long): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val header = enc.encodeToString("""{"alg":"RS256","typ":"JWT"}""".toByteArray())
        val claims = buildJsonObject {
            put("iss", sa.clientEmail)
            put("scope", "https://www.googleapis.com/auth/cloud-platform")
            put("aud", sa.tokenUri)
            put("iat", now)
            put("exp", now + 3_600)
        }
        val payload = enc.encodeToString(claims.toString().toByteArray())
        val signer = Signature.getInstance("SHA256withRSA").apply { initSign(privateKey(sa.privateKeyPem)); update("$header.$payload".toByteArray()) }
        return "$header.$payload.${enc.encodeToString(signer.sign())}"
    }

    private fun privateKey(pem: String) = KeyFactory.getInstance("RSA").generatePrivate(
        PKCS8EncodedKeySpec(Base64.getMimeDecoder().decode(pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "").trim())),
    )
}
