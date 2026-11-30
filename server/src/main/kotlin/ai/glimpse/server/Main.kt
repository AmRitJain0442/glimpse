package ai.glimpse.server

import ai.glimpse.llm.GeminiRestClient
import ai.glimpse.llm.LlmClient
import ai.glimpse.llm.ModelConfig
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

@Serializable
private data class AskRequest(val session: String, val text: String = "")

@Serializable
private data class Status(val gemini: Boolean, val model: String, val site: Boolean)

/**
 * Glimpse in a browser: `docker compose up`, then open http://localhost:3000.
 *
 * Environment (all optional; the app starts without any of them):
 *  - PORT            port to listen on (default 3000)
 *  - GEMINI_API_KEY  enables answers to open questions and errand understanding
 *  - GEMINI_MODEL    overrides the fast model (default from ModelConfig)
 *  - GLIMPSE_SITE_DIR the built landing site, served at /about/ (default /app/site)
 */
fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 3000
    // The .env.example placeholder ("your-…") counts as not set.
    val key = System.getenv("GEMINI_API_KEY")?.trim().orEmpty().takeUnless { it.startsWith("your-") }.orEmpty()
    val models = System.getenv("GEMINI_MODEL")?.takeIf { it.startsWith("gemini-") }
        ?.let { ModelConfig(flashLite = it) } ?: ModelConfig()
    val llm: LlmClient? = key.takeIf { it.isNotEmpty() }?.let { GeminiRestClient(apiKeyProvider = { it }, modelConfig = models) }
    val siteDir = File(System.getenv("GLIMPSE_SITE_DIR") ?: "/app/site").takeIf { File(it, "index.html").isFile }

    val app = GlimpseWebApp(llm, models, siteDir)
    val server = HttpServer.create(InetSocketAddress("0.0.0.0", port), 0)
    server.createContext("/") { ex -> app.route(ex) }
    server.executor = Executors.newFixedThreadPool(32)
    server.start()
    println("Glimpse is running on http://localhost:$port (Gemini ${if (llm != null) "on" else "key not set"})")
}

class GlimpseWebApp(
    private val llm: LlmClient?,
    private val models: ModelConfig,
    private val siteDir: File?,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessions = ConcurrentHashMap<String, WebSession>()

    fun route(ex: HttpExchange) {
        try {
            val path = ex.requestURI.path
            when {
                ex.requestMethod == "POST" && path == "/api/ask" -> api(ex) { s, req -> runBlocking { s.submit(req.text) } }
                ex.requestMethod == "POST" && path == "/api/poll" -> api(ex) { s, _ -> s.poll() }
                ex.requestMethod == "GET" && path == "/api/status" ->
                    send(ex, 200, "application/json", json.encodeToString(Status.serializer(), Status(llm != null, models.flashLite, siteDir != null)).toByteArray())
                ex.requestMethod == "GET" && path == "/healthz" -> send(ex, 200, "text/plain", "ok".toByteArray())
                ex.requestMethod == "GET" && (path == "/about" || path.startsWith("/about/")) -> site(ex, path.removePrefix("/about"))
                ex.requestMethod == "GET" -> asset(ex, if (path == "/") "/index.html" else path)
                else -> send(ex, 405, "text/plain", "Method not allowed".toByteArray())
            }
        } catch (e: Exception) {
            runCatching { send(ex, 500, "text/plain", "Something went wrong.".toByteArray()) }
            System.err.println("request failed: ${e::class.simpleName}")
        } finally {
            ex.close()
        }
    }

    private fun api(ex: HttpExchange, handle: (WebSession, AskRequest) -> WebReply) {
        val body = ex.requestBody.readNBytes(MAX_BODY_BYTES).toString(Charsets.UTF_8)
        val req = runCatching { json.decodeFromString(AskRequest.serializer(), body) }.getOrNull()
        if (req == null || !SESSION_ID.matches(req.session)) return send(ex, 400, "text/plain", "Bad request".toByteArray())
        val reply = handle(session(req.session), req)
        send(ex, 200, "application/json", json.encodeToString(WebReply.serializer(), reply).toByteArray())
    }

    private fun session(id: String): WebSession {
        sessions[id]?.let { return it }
        // Visitors who left: drop idle sessions before adding one.
        val cutoff = System.currentTimeMillis() - SESSION_IDLE_MS
        sessions.entries.removeIf { it.value.lastUsedMs < cutoff }
        if (sessions.size >= MAX_SESSIONS) sessions.entries.minByOrNull { it.value.lastUsedMs }?.let { sessions.remove(it.key) }
        return sessions.computeIfAbsent(id) { WebSession(scope, llm, models) }
    }

    /** The browser app, bundled in the jar under /web. */
    private fun asset(ex: HttpExchange, path: String) {
        if (!SAFE_PATH.matches(path)) return send(ex, 404, "text/plain", "Not found".toByteArray())
        val bytes = javaClass.getResourceAsStream("/web$path")?.use { it.readBytes() }
            ?: return send(ex, 404, "text/plain", "Not found".toByteArray())
        send(ex, 200, contentType(path), bytes)
    }

    /** The public landing site (web/), built into the image. */
    private fun site(ex: HttpExchange, sub: String) {
        val dir = siteDir ?: return send(ex, 404, "text/plain", "The landing site isn't in this build.".toByteArray())
        if (sub.isEmpty()) {
            ex.responseHeaders.add("Location", "/about/")
            return send(ex, 301, "text/plain", ByteArray(0))
        }
        val rel = if (sub == "/") "index.html" else sub.removePrefix("/")
        val file = File(dir, rel).canonicalFile
        if (!file.path.startsWith(dir.canonicalPath) || !file.isFile) return send(ex, 404, "text/plain", "Not found".toByteArray())
        send(ex, 200, contentType(file.name), file.readBytes())
    }

    private fun send(ex: HttpExchange, code: Int, type: String, body: ByteArray) {
        ex.responseHeaders.add("Content-Type", type)
        ex.responseHeaders.add("Cache-Control", "no-store")
        ex.responseHeaders.add("X-Content-Type-Options", "nosniff")
        ex.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) ex.responseBody.use { it.write(body) }
    }

    private fun contentType(name: String) = when (name.substringAfterLast('.').lowercase()) {
        "html" -> "text/html; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "js", "mjs" -> "text/javascript; charset=utf-8"
        "json" -> "application/json"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "ico" -> "image/x-icon"
        "woff2" -> "font/woff2"
        "webmanifest" -> "application/manifest+json"
        else -> "application/octet-stream"
    }

    private companion object {
        val SESSION_ID = Regex("^[A-Za-z0-9-]{8,64}$")
        val SAFE_PATH = Regex("^/[A-Za-z0-9._-]+$")
        const val MAX_BODY_BYTES = 8 * 1024
        const val MAX_SESSIONS = 500
        const val SESSION_IDLE_MS = 30 * 60 * 1000L
    }
}
