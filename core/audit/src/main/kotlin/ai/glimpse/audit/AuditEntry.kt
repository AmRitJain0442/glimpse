package ai.glimpse.audit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

@Serializable
enum class AuditKind {
    @SerialName("task_spec") TASK_SPEC,
    @SerialName("policy_decision") POLICY_DECISION,
    @SerialName("action") ACTION,
    @SerialName("confirmation") CONFIRMATION,
    @SerialName("receipt") RECEIPT,
    @SerialName("error") ERROR,
    @SerialName("screen_sight") SCREEN_SIGHT,
    @SerialName("voice_command") VOICE_COMMAND,
}

/**
 * Append-only hash-chained audit entry (PRD §9.5).
 *
 * `hash = SHA-256(prevHash || canonical(entry-without-hash))`
 */
@Serializable
data class AuditEntry(
    val seq: Long,
    val timestampUtc: String,
    val kind: AuditKind,
    val payloadJson: String,
    val prevHash: String,
    val hash: String,
)

@Serializable
internal data class CanonicalAuditEntryBody(
    val seq: Long,
    val timestampUtc: String,
    val kind: AuditKind,
    val payloadJson: String,
    val prevHash: String,
)

object AuditHasher {
    val GENESIS_HASH: String = "0".repeat(64)

    private val canonicalJson = Json {
        encodeDefaults = true
        prettyPrint = false
    }

    fun canonicalBody(
        seq: Long,
        timestampUtc: String,
        kind: AuditKind,
        payloadJson: String,
        prevHash: String,
    ): String = canonicalJson.encodeToString(
        CanonicalAuditEntryBody(
            seq = seq,
            timestampUtc = timestampUtc,
            kind = kind,
            payloadJson = payloadJson,
            prevHash = prevHash,
        ),
    )

    fun computeHash(
        seq: Long,
        timestampUtc: String,
        kind: AuditKind,
        payloadJson: String,
        prevHash: String,
    ): String {
        val canonical = canonicalBody(seq, timestampUtc, kind, payloadJson, prevHash)
        val input = (prevHash + canonical).toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        return digest.joinToString(separator = "") { byte ->
            "%02x".format(byte.toInt() and 0xff)
        }
    }

    fun computeHash(entry: AuditEntry): String = computeHash(
        seq = entry.seq,
        timestampUtc = entry.timestampUtc,
        kind = entry.kind,
        payloadJson = entry.payloadJson,
        prevHash = entry.prevHash,
    )
}
