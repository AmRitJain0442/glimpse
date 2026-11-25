package ai.glimpse.screensight

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
data class CachedLabel(
    val label: String,
    val role: String,
    val confidence: Double,
    val cachedAtEpochMs: Long = 0L,
)

@Serializable
data class LabelCacheKey(
    val packageName: String,
    val appVersionCode: Long,
    val nodeKey: String,
) {
    fun serializeKey(): String = "$packageName|$appVersionCode|$nodeKey"

    companion object {
        private const val BOUNDS_BUCKET_PX = 32

        fun fromNode(
            packageName: String,
            appVersionCode: Long,
            indexedNode: IndexedScreenNode,
        ): LabelCacheKey {
            val viewId = indexedNode.node.viewIdResourceName?.trim()?.takeIf { it.isNotEmpty() }
            val nodeKey = if (viewId != null) {
                "id:$viewId"
            } else {
                "fp:${structuralFingerprint(indexedNode)}"
            }
            return LabelCacheKey(
                packageName = packageName.trim(),
                appVersionCode = appVersionCode,
                nodeKey = nodeKey,
            )
        }

        /**
         * Structural fingerprint = normalized class + child index path + quantized bounds bucket.
         * Quantization absorbs minor layout jitter (e.g. a few pixels of margin/status-bar offset)
         * while distinguishing different controls on the same screen.
         */
        fun structuralFingerprint(indexedNode: IndexedScreenNode): String {
            val node = indexedNode.node
            val simpleClass = node.className?.substringAfterLast('.')?.trim().orEmpty().ifEmpty { "View" }
            val path = indexedNode.pathIndexes.joinToString(".")
            val cxBucket = node.bounds.centerX / BOUNDS_BUCKET_PX
            val cyBucket = node.bounds.centerY / BOUNDS_BUCKET_PX
            val wBucket = node.bounds.width / BOUNDS_BUCKET_PX
            val hBucket = node.bounds.height / BOUNDS_BUCKET_PX
            val raw = "$simpleClass|$path|$cxBucket,$cyBucket,${wBucket}x$hBucket"
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(raw.toByteArray(Charsets.UTF_8))
                .take(12)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            return "$simpleClass#$digest"
        }
    }
}

interface LabelCache {
    suspend fun get(key: LabelCacheKey): CachedLabel?
    suspend fun put(key: LabelCacheKey, value: CachedLabel)
    suspend fun clearPackage(packageName: String)
}

class InMemoryLabelCache : LabelCache {
    private val mutex = Mutex()
    private val store = LinkedHashMap<String, CachedLabel>()

    override suspend fun get(key: LabelCacheKey): CachedLabel? = mutex.withLock {
        store[key.serializeKey()]
    }

    override suspend fun put(key: LabelCacheKey, value: CachedLabel) {
        mutex.withLock {
            store[key.serializeKey()] = value
        }
    }

    override suspend fun clearPackage(packageName: String) {
        val prefix = "${packageName.trim()}|"
        mutex.withLock {
            store.keys.removeAll { it.startsWith(prefix) }
        }
    }
}

/**
 * JSON-persisted version-scoped [LabelCache].
 * Only stores inferred UI labels, roles, confidence, and node keys — never screenshot bytes.
 */
class FileLabelCache(
    private val file: File,
    private val json: Json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
    },
) : LabelCache {

    @Serializable
    private data class StoredEntry(
        val key: LabelCacheKey,
        val value: CachedLabel,
    )

    private val mutex = Mutex()

    override suspend fun get(key: LabelCacheKey): CachedLabel? = mutex.withLock {
        val entries = loadLocked()
        entries[key.serializeKey()]?.value
    }

    override suspend fun put(key: LabelCacheKey, value: CachedLabel) {
        mutex.withLock {
            val entries = loadLocked()
            entries[key.serializeKey()] = StoredEntry(key = key, value = value)
            saveLocked(entries.values.toList())
        }
    }

    override suspend fun clearPackage(packageName: String) {
        val normalized = packageName.trim()
        mutex.withLock {
            val entries = loadLocked()
            val filtered = entries.values.filterNot { it.key.packageName == normalized }
            saveLocked(filtered)
        }
    }

    private fun loadLocked(): MutableMap<String, StoredEntry> {
        if (!file.exists()) return LinkedHashMap()
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty().trim()
        if (raw.isEmpty()) return LinkedHashMap()
        val list = runCatching { json.decodeFromString<List<StoredEntry>>(raw) }.getOrDefault(emptyList())
        val map = LinkedHashMap<String, StoredEntry>(list.size)
        for (entry in list) {
            map[entry.key.serializeKey()] = entry
        }
        return map
    }

    private fun saveLocked(entries: List<StoredEntry>) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(entries), Charsets.UTF_8)
    }
}
