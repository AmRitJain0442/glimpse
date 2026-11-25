package ai.glimpse.intent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * Wispr Flow WebSocket client implementing https://api-docs.wisprflow.ai/websocket_api.
 *
 * Streams 16 kHz mono 16-bit PCM audio in ~1 s WAV-wrapped Base64 chunks,
 * sends `commit`, and awaits the final transcription.
 *
 * Always runs [ContextRedactor.redact] before transmitting context.
 */
class WisprFlowProvider(
    private val apiKeyProvider: () -> String,
    private val endpointUrl: String = DEFAULT_WS_ENDPOINT,
    private val httpClient: OkHttpClient = defaultOkHttpClient(),
    private val connectAndSessionTimeoutMs: Long = 30_000L,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : IntentInputProvider {

    override val id: IntentProviderId = IntentProviderId.WISPR_FLOW

    override suspend fun transcribe(audio: AudioSource, ctx: IntentContext): IntentResult {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            throw IntentProviderException(id, "Wispr Flow API key is not configured")
        }

        val redactedCtx = ContextRedactor.redact(ctx)
        val startNanos = System.nanoTime()

        val wsUrl = buildConnectionUrl(endpointUrl)
        val request = Request.Builder().url(wsUrl).build()

        val authDeferred = CompletableDeferred<Unit>()
        val finalDeferred = CompletableDeferred<FinalPayload>()
        var latestPartialText: String? = null
        var latestDetectedLanguage: String? = null

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val authJson = buildAuthMessage(apiKey, redactedCtx)
                webSocket.send(authJson)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                when (root["status"]?.jsonPrimitive?.contentOrNull) {
                    "auth" -> {
                        if (!authDeferred.isCompleted) authDeferred.complete(Unit)
                    }
                    "text" -> {
                        val body = root["body"] as? JsonObject
                        val transcript = body?.get("text")?.jsonPrimitive?.contentOrNull.orEmpty()
                        val lang = body?.get("detected_language")?.jsonPrimitive?.contentOrNull
                        val isFinal = (root["final"] as? JsonPrimitive)?.booleanOrNull == true
                        if (transcript.isNotEmpty()) {
                            latestPartialText = transcript
                            latestDetectedLanguage = lang
                        }
                        if (isFinal && !finalDeferred.isCompleted) {
                            finalDeferred.complete(FinalPayload(transcript, lang))
                        }
                    }
                    "error" -> {
                        val message = root["message"]?.toString()
                            ?: root["error"]?.toString()
                            ?: "Wispr Flow returned error response"
                        val ex = IntentProviderException(id, message)
                        if (!authDeferred.isCompleted) authDeferred.completeExceptionally(ex)
                        if (!finalDeferred.isCompleted) finalDeferred.completeExceptionally(ex)
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val ex = IntentProviderException(
                    id,
                    "Wispr Flow WebSocket failure: ${t.message ?: t::class.simpleName}",
                    t,
                )
                if (!authDeferred.isCompleted) authDeferred.completeExceptionally(ex)
                if (!finalDeferred.isCompleted) finalDeferred.completeExceptionally(ex)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!finalDeferred.isCompleted) {
                    val partial = latestPartialText
                    if (code == 1000 && partial != null) {
                        finalDeferred.complete(FinalPayload(partial, latestDetectedLanguage))
                    } else {
                        finalDeferred.completeExceptionally(
                            IntentProviderException(id, "WebSocket closed before final text (code=$code)"),
                        )
                    }
                }
            }
        }

        return withContext(Dispatchers.IO) {
            val webSocket = httpClient.newWebSocket(request, listener)
            try {
                withTimeout(connectAndSessionTimeoutMs) {
                    authDeferred.await()

                    val chunks = audio.chunkBytes(chunkDurationMs = 1_000)
                    for ((index, pcmChunk) in chunks.withIndex()) {
                        val appendJson = buildAppendMessage(
                            position = index,
                            pcmChunk = pcmChunk,
                            sampleRateHz = audio.sampleRateHz,
                            channels = audio.channels,
                        )
                        if (!webSocket.send(appendJson)) {
                            throw IntentProviderException(id, "Failed to send audio chunk $index")
                        }
                    }

                    val commitJson = buildCommitMessage(totalPackets = chunks.size)
                    if (!webSocket.send(commitJson)) {
                        throw IntentProviderException(id, "Failed to send commit message")
                    }

                    val payload = finalDeferred.await()
                    val latencyMs = (System.nanoTime() - startNanos) / 1_000_000L
                    IntentResult(
                        cleanText = payload.text.trim(),
                        provider = id,
                        detectedLanguage = payload.detectedLanguage,
                        latencyMs = latencyMs,
                        isOffline = false,
                    )
                }
            } finally {
                webSocket.close(1000, "done")
            }
        }
    }

    internal fun buildAuthMessage(apiKey: String, ctx: IntentContext): String {
        // TODO(wispr-flow): Request per-session zero-retention / privacy_mode flag once
        // Wispr Flow exposes it in the WebSocket auth schema (currently account-level; see PRD §3.4 & §10).
        val obj = buildJsonObject {
            put("type", "auth")
            put("access_token", apiKey)
            put("language", buildJsonArray {
                ctx.languages.forEach { add(JsonPrimitive(it)) }
            })
            put("context", buildJsonObject {
                put("app", buildJsonObject {
                    put("name", ctx.appName ?: "Glimpse")
                    put("type", mapAppType(ctx.appType))
                })
                put("dictionary_context", buildJsonArray {
                    val profileTerms = ctx.speechProfile.takeIf { it.useCloudContext }?.biasingTerms().orEmpty()
                    (profileTerms + ctx.dictionaryTerms).distinct().forEach { add(JsonPrimitive(it)) }
                })
                if (!ctx.userIdentifier.isNullOrBlank()) {
                    put("user_identifier", ctx.userIdentifier)
                }
                if (ctx.textbox != null) {
                    put("textbox_contents", buildJsonObject {
                        put("before_text", ctx.textbox.beforeText)
                        put("selected_text", ctx.textbox.selectedText)
                        put("after_text", ctx.textbox.afterText)
                    })
                }
                if (ctx.screenshot != null) {
                    put("screenshot", ctx.screenshot.base64Data)
                }
                if (ctx.conversation != null) {
                    put("conversation", buildJsonObject {
                        put("id", ctx.conversation.id)
                        put("participants", buildJsonArray {
                            ctx.conversation.participants.forEach { add(JsonPrimitive(it)) }
                        })
                        put("messages", buildJsonArray {
                            ctx.conversation.messages.forEach { msg ->
                                add(buildJsonObject {
                                    put("role", msg.role)
                                    put("content", msg.content)
                                })
                            }
                        })
                    })
                }
            })
        }
        return json.encodeToString(JsonObject.serializer(), obj)
    }

    internal fun buildAppendMessage(
        position: Int,
        pcmChunk: ByteArray,
        sampleRateHz: Int,
        channels: Int,
    ): String {
        val wavBytes = wrapPcm16AsWav(pcmChunk, sampleRateHz, channels)
        val base64Audio = Base64.getEncoder().encodeToString(wavBytes)
        val volume = computeNormalizedRms(pcmChunk)
        val packetDuration = pcmChunk.size.toDouble() / (sampleRateHz * channels * 2)

        val obj = buildJsonObject {
            put("type", "append")
            put("position", position)
            put("audio_packets", buildJsonObject {
                put("packets", buildJsonArray { add(JsonPrimitive(base64Audio)) })
                put("volumes", buildJsonArray { add(JsonPrimitive(volume)) })
                put("packet_duration", packetDuration)
                put("audio_encoding", "wav")
                put("byte_encoding", "base64")
            })
        }
        return json.encodeToString(JsonObject.serializer(), obj)
    }

    internal fun buildCommitMessage(totalPackets: Int): String {
        val obj = buildJsonObject {
            put("type", "commit")
            put("total_packets", totalPackets)
        }
        return json.encodeToString(JsonObject.serializer(), obj)
    }

    internal fun buildConnectionUrl(base: String): String {
        // TODO(wispr-auth): https://api-docs.wisprflow.ai/websocket_api shows `?api_key=Bearer%20<KEY>`
        // for browser WebSocket (which lacks headers) alongside `access_token` in the first `"auth"`
        // message, and does not clarify whether the WS upgrade accepts `auth.access_token` alone without
        // the query param. Keep credentials strictly in the `"auth"` message to prevent URL/proxy leaks,
        // and verify against the live endpoint during the week-1 bake-off.
        val httpEquivalent = base
            .replaceFirst("wss://", "https://")
            .replaceFirst("ws://", "http://")
        val parsed = httpEquivalent.toHttpUrlOrNull()
            ?: throw IntentProviderException(id, "Invalid Wispr Flow WebSocket URL")
        return parsed.toString()
    }

    private fun mapAppType(appType: AppType): String = when (appType) {
        AppType.EMAIL -> "email"
        AppType.AI -> "ai"
        else -> "other"
    }

    private data class FinalPayload(
        val text: String,
        val detectedLanguage: String?,
    )

    companion object {
        const val DEFAULT_WS_ENDPOINT = "wss://platform-api.wisprflow.ai/api/v1/dash/ws"

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        internal fun wrapPcm16AsWav(
            pcmData: ByteArray,
            sampleRateHz: Int = 16_000,
            channels: Int = 1,
        ): ByteArray {
            val bitsPerSample = 16
            val byteRate = sampleRateHz * channels * bitsPerSample / 8
            val blockAlign = channels * bitsPerSample / 8
            val dataSize = pcmData.size
            val chunkSize = 36 + dataSize

            val out = ByteArrayOutputStream(44 + dataSize)
            fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
            fun writeIntLE(v: Int) {
                out.write(v and 0xff)
                out.write((v shr 8) and 0xff)
                out.write((v shr 16) and 0xff)
                out.write((v shr 24) and 0xff)
            }
            fun writeShortLE(v: Int) {
                out.write(v and 0xff)
                out.write((v shr 8) and 0xff)
            }

            writeAscii("RIFF")
            writeIntLE(chunkSize)
            writeAscii("WAVE")
            writeAscii("fmt ")
            writeIntLE(16) // PCM subchunk size
            writeShortLE(1) // PCM format
            writeShortLE(channels)
            writeIntLE(sampleRateHz)
            writeIntLE(byteRate)
            writeShortLE(blockAlign)
            writeShortLE(bitsPerSample)
            writeAscii("data")
            writeIntLE(dataSize)
            out.write(pcmData)
            return out.toByteArray()
        }

        internal fun computeNormalizedRms(pcm16LE: ByteArray): Double {
            if (pcm16LE.size < 2) return 0.0
            val sampleCount = pcm16LE.size / 2
            var sumSq = 0.0
            for (i in 0 until sampleCount) {
                val low = pcm16LE[2 * i].toInt() and 0xff
                val high = pcm16LE[2 * i + 1].toInt()
                val sample = (high shl 8) or low
                val norm = sample / 32768.0
                sumSq += norm * norm
            }
            return sqrt(sumSq / sampleCount).coerceIn(0.0, 1.0)
        }
    }
}
