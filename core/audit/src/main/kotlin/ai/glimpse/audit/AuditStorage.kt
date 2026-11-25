package ai.glimpse.audit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Base64

/**
 * Encryption-at-rest abstraction for the audit log.
 * The `:app` module provides an Android Keystore AES-GCM implementation.
 */
interface AuditCipher {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray
}

/**
 * Pluggable append-only storage backend for [AuditEntry] records.
 */
interface AuditStorage {
    suspend fun append(entry: AuditEntry)
    suspend fun readAll(): List<AuditEntry>
}

/**
 * In-memory [AuditStorage] useful for tests and ephemeral sessions.
 */
class InMemoryAuditStorage : AuditStorage {
    private val mutex = Mutex()
    private val entries = mutableListOf<AuditEntry>()

    override suspend fun append(entry: AuditEntry) {
        mutex.withLock {
            entries.add(entry)
        }
    }

    override suspend fun readAll(): List<AuditEntry> = mutex.withLock {
        entries.toList()
    }
}

/**
 * Append-only file-backed JSONL [AuditStorage].
 *
 * When [cipher] is null, each line is a plain JSON object.
 * When [cipher] is provided, each JSON line is encrypted independently and
 * Base64-encoded per line so appends remain O(1) without rewriting history.
 */
class FileAuditStorage(
    private val file: File,
    private val cipher: AuditCipher? = null,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : AuditStorage {

    private val mutex = Mutex()

    override suspend fun append(entry: AuditEntry) {
        val serialized = json.encodeToString(entry)
        val line = if (cipher != null) {
            val encrypted = cipher.encrypt(serialized.toByteArray(Charsets.UTF_8))
            Base64.getEncoder().encodeToString(encrypted)
        } else {
            serialized
        }

        withContext(Dispatchers.IO) {
            mutex.withLock {
                file.parentFile?.mkdirs()
                file.appendText(line + "\n", Charsets.UTF_8)
            }
        }
    }

    override suspend fun readAll(): List<AuditEntry> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!file.exists()) return@withLock emptyList()
            file.readLines(Charsets.UTF_8)
                .asSequence()
                .filter { it.isNotBlank() }
                .map { line ->
                    val rawJson = if (cipher != null) {
                        val decoded = Base64.getDecoder().decode(line.trim())
                        cipher.decrypt(decoded).toString(Charsets.UTF_8)
                    } else {
                        line
                    }
                    json.decodeFromString<AuditEntry>(rawJson)
                }
                .toList()
        }
    }
}
