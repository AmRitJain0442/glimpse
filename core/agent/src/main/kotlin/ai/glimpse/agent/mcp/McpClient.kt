package ai.glimpse.agent.mcp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.atomic.AtomicLong

class McpException(message: String, val code: Int? = null, cause: Throwable? = null) : RuntimeException(message, cause)

/** Sends one JSON-RPC 2.0 message and returns the response object. */
interface McpTransport {
    suspend fun send(message: JsonObject): JsonObject
}

/**
 * MCP Streamable HTTP transport (JSON-RPC 2.0 over POST, response as JSON or SSE).
 * Carries the user's OAuth bearer token and the server's `Mcp-Session-Id`.
 */
class HttpMcpTransport(
    private val endpoint: String,
    private val http: OkHttpClient,
    private val accessToken: suspend () -> String?,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : McpTransport {
    @Volatile private var sessionId: String? = null

    override suspend fun send(message: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        val token = accessToken()
        val request = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json, text/event-stream")
            .apply {
                if (token != null) header("Authorization", "Bearer $token")
                sessionId?.let { header("Mcp-Session-Id", it) }
            }
            .post(message.toString().toRequestBody("application/json".toMediaType()))
            .build()
        try {
            http.newCall(request).execute().use { response ->
                response.header("Mcp-Session-Id")?.let { sessionId = it }
                val body = response.body.string()
                if (response.code == 401) throw McpException("Not signed in to this service", 401)
                if (!response.isSuccessful) throw McpException("MCP server returned HTTP ${response.code}", response.code)
                val contentType = response.header("Content-Type").orEmpty()
                val payload = if (contentType.contains("text/event-stream")) lastSseData(body) else body
                json.parseToJsonElement(payload).jsonObject
            }
        } catch (e: McpException) {
            throw e
        } catch (e: java.io.IOException) {
            throw McpException("Network error talking to the service", cause = e)
        } catch (e: Exception) {
            throw McpException("Invalid MCP response: ${e.message}", cause = e)
        }
    }

    private fun lastSseData(body: String): String =
        body.lineSequence().filter { it.startsWith("data:") }.map { it.removePrefix("data:").trim() }.lastOrNull()
            ?: throw McpException("Empty event stream from MCP server")
}

data class McpTool(val name: String, val description: String?)

/** Minimal MCP client: initialize, tools/list, tools/call. */
class McpClient(
    private val transport: McpTransport,
    private val clientName: String = "glimpse-android",
    private val clientVersion: String = "0.2.0",
) {
    private val ids = AtomicLong(1)
    @Volatile private var initialized = false

    suspend fun initialize() {
        if (initialized) return
        rpc("initialize", buildJsonObject {
            put("protocolVersion", "2025-06-18")
            putJsonObject("capabilities") {}
            putJsonObject("clientInfo") {
                put("name", clientName)
                put("version", clientVersion)
            }
        })
        notify("notifications/initialized")
        initialized = true
    }

    suspend fun listTools(): List<McpTool> {
        initialize()
        val result = rpc("tools/list", buildJsonObject {})
        val tools = result["tools"] as? JsonArray ?: return emptyList()
        return tools.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val name = (o["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            McpTool(name, (o["description"] as? JsonPrimitive)?.contentOrNull)
        }
    }

    /**
     * Call a tool and return its structured result: `structuredContent` when present,
     * else the first text content parsed as JSON, else the text wrapped as {"text": ...}.
     */
    suspend fun callTool(name: String, arguments: JsonObject): JsonElement {
        initialize()
        val result = rpc("tools/call", buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        })
        if ((result["isError"] as? JsonPrimitive)?.contentOrNull == "true") {
            throw McpException("Tool $name failed: ${firstText(result) ?: "unknown error"}")
        }
        result["structuredContent"]?.let { return it }
        val text = firstText(result) ?: return result
        return runCatching { Json.parseToJsonElement(text) }.getOrElse { buildJsonObject { put("text", text) } }
    }

    private fun firstText(result: JsonObject): String? =
        (result["content"] as? JsonArray)?.firstNotNullOfOrNull { c ->
            (c as? JsonObject)?.takeIf { (it["type"] as? JsonPrimitive)?.contentOrNull == "text" }
                ?.let { (it["text"] as? JsonPrimitive)?.contentOrNull }
        }

    private suspend fun rpc(method: String, params: JsonObject): JsonObject {
        val response = transport.send(buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", ids.getAndIncrement())
            put("method", method)
            put("params", params)
        })
        (response["error"] as? JsonObject)?.let { err ->
            val msg = (err["message"] as? JsonPrimitive)?.contentOrNull ?: "error"
            val code = (err["code"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
            throw McpException("MCP $method failed: $msg", code)
        }
        return response["result"] as? JsonObject ?: throw McpException("MCP $method returned no result")
    }

    private suspend fun notify(method: String) {
        runCatching {
            transport.send(buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", method)
            })
        }
    }
}
