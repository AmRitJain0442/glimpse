package ai.glimpse.vision

import ai.glimpse.perception.CameraGrounding
import ai.glimpse.perception.Detection
import ai.glimpse.perception.ObjectDetector
import ai.glimpse.perception.Snapshot
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Adapter to a Glimpse research worker. The worker receives the image, Vertex receives its tags. */
class LocateAnythingDetector(endpoint: String, private val token: String) : ObjectDetector {
    private val url = requireNotNull(endpoint.toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null
    })

    override suspend fun detect(snapshot: Snapshot, vocabulary: List<String>): List<Detection> {
        val payload = JsonObject(
            mapOf(
                "image" to JsonPrimitive(Base64.getEncoder().encodeToString(snapshot.jpeg)),
                "categories" to JsonArray(vocabulary.map(::JsonPrimitive)),
            ),
        )
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) throw IOException("LocateAnything worker returned HTTP ${it.code}")
                            val source = it.body.source()
                            if (source.request(65_537L)) throw IOException("LocateAnything response is too large")
                            val document = Json.parseToJsonElement(source.readUtf8()) as? JsonObject
                            val items = document?.get("items") as? JsonArray ?: error("Invalid LocateAnything response")
                            CameraGrounding.decodeBoxes(items)
                        }
                    }
                    result.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }
    }

    companion object {
        private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(12, TimeUnit.SECONDS).build()
    }
}
