package ai.glimpse.audit

import ai.glimpse.common.IndianCurrencyFormatter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

sealed class AuditVerificationResult {
    data class Valid(val entryCount: Int) : AuditVerificationResult()
    data class Invalid(val reason: String, val failedAtSeq: Long? = null) : AuditVerificationResult()
}

/**
 * Append-only hash-chained audit log (PRD §9.5).
 *
 * Each entry's hash is `SHA-256(prevHash || canonical(entry-without-hash))`.
 */
class AuditLog(
    private val storage: AuditStorage,
    private val clock: () -> Instant = { Instant.now() },
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val appendMutex = Mutex()

    suspend fun append(kind: AuditKind, payloadJson: String): AuditEntry = appendMutex.withLock {
        val existing = storage.readAll()
        val last = existing.lastOrNull()
        val nextSeq = if (last == null) 0L else last.seq + 1L
        val prevHash = last?.hash ?: AuditHasher.GENESIS_HASH
        val timestampUtc = DateTimeFormatter.ISO_INSTANT.format(clock().atOffset(ZoneOffset.UTC))

        val hash = AuditHasher.computeHash(
            seq = nextSeq,
            timestampUtc = timestampUtc,
            kind = kind,
            payloadJson = payloadJson,
            prevHash = prevHash,
        )

        val entry = AuditEntry(
            seq = nextSeq,
            timestampUtc = timestampUtc,
            kind = kind,
            payloadJson = payloadJson,
            prevHash = prevHash,
            hash = hash,
        )
        storage.append(entry)
        entry
    }

    suspend fun entries(): List<AuditEntry> = storage.readAll()

    /**
     * Verify the full hash chain.
     * Detects tampered entries, deleted entries (head/middle, or tail when [expectedCount] is provided),
     * and reordered entries.
     */
    suspend fun verify(expectedCount: Int? = null): AuditVerificationResult {
        val allEntries = try {
            storage.readAll()
        } catch (e: Exception) {
            return AuditVerificationResult.Invalid(
                reason = "Failed to read audit log: ${e.message ?: e::class.simpleName}",
                failedAtSeq = null,
            )
        }

        if (expectedCount != null && allEntries.size != expectedCount) {
            return AuditVerificationResult.Invalid(
                reason = "Entry count mismatch: expected $expectedCount, found ${allEntries.size}",
                failedAtSeq = allEntries.lastOrNull()?.seq,
            )
        }

        var expectedPrevHash = AuditHasher.GENESIS_HASH
        for ((index, entry) in allEntries.withIndex()) {
            val expectedSeq = index.toLong()
            if (entry.seq != expectedSeq) {
                return AuditVerificationResult.Invalid(
                    reason = "Sequence mismatch at index $index: expected seq $expectedSeq, found ${entry.seq} (deleted or reordered entry)",
                    failedAtSeq = entry.seq,
                )
            }
            if (entry.prevHash != expectedPrevHash) {
                return AuditVerificationResult.Invalid(
                    reason = "Broken prevHash link at seq ${entry.seq}: expected $expectedPrevHash, found ${entry.prevHash} (deleted or reordered entry)",
                    failedAtSeq = entry.seq,
                )
            }
            val recomputedHash = AuditHasher.computeHash(entry)
            if (entry.hash != recomputedHash) {
                return AuditVerificationResult.Invalid(
                    reason = "Hash mismatch at seq ${entry.seq}: entry was tampered with",
                    failedAtSeq = entry.seq,
                )
            }
            expectedPrevHash = entry.hash
        }

        return AuditVerificationResult.Valid(entryCount = allEntries.size)
    }

    /**
     * Render a concise, speakable summary of an [AuditEntry] for "what did I just do?".
     */
    fun speakable(entry: AuditEntry): String {
        val obj = runCatching {
            json.parseToJsonElement(entry.payloadJson) as? JsonObject
        }.getOrNull()

        val summary = obj?.stringField("summary")
        if (!summary.isNullOrBlank()) {
            return summary
        }

        val intent = obj?.stringField("intent")
        val merchant = obj?.stringField("merchant") ?: obj?.stringField("provider")
        val reason = obj?.stringField("reason")
        val decision = obj?.stringField("decision")
        val amountPaise = obj?.longField("total_paise")
            ?: obj?.longField("amount_paise")
            ?: obj?.longField("cap_paise")
        val amountSuffix = amountPaise?.let {
            " for ₹${IndianCurrencyFormatter.formatPaiseAsRupees(it)}"
        }.orEmpty()
        val merchantSuffix = merchant?.let { " on $it" }.orEmpty()

        return when (entry.kind) {
            AuditKind.TASK_SPEC -> {
                val label = intent ?: "a task"
                "Understood request $label$merchantSuffix$amountSuffix."
            }
            AuditKind.POLICY_DECISION -> {
                when {
                    decision != null && reason != null -> "Policy check: $decision ($reason)."
                    decision != null -> "Policy check: $decision."
                    reason != null -> "Policy check blocked action: $reason."
                    else -> "Policy check completed for ${intent ?: "request"}."
                }
            }
            AuditKind.ACTION -> {
                val actionDesc = obj?.stringField("action") ?: intent ?: "action"
                "Executed $actionDesc$merchantSuffix$amountSuffix."
            }
            AuditKind.CONFIRMATION -> {
                val confirmed = obj?.stringField("phrase") ?: "confirmed"
                "You said $confirmed$merchantSuffix$amountSuffix."
            }
            AuditKind.RECEIPT -> {
                "Completed payment or order$merchantSuffix$amountSuffix."
            }
            AuditKind.ERROR -> {
                "Error${reason?.let { ": $it" } ?: " occurred"}."
            }
            AuditKind.SCREEN_SIGHT -> {
                val pkg = obj?.stringField("package_name") ?: "app"
                val label = obj?.stringField("label")
                if (label != null) {
                    "Screen Sight labelled control as $label in $pkg."
                } else {
                    "Screen Sight checked unlabelled control in $pkg."
                }
            }
            AuditKind.VOICE_COMMAND -> {
                val cmd = obj?.stringField("command") ?: "voice command"
                "Voice command: $cmd."
            }
        }
    }

    private fun JsonObject.stringField(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.longField(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull
}
