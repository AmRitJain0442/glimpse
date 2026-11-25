package ai.glimpse.audit

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import java.time.Instant

@DisplayName("AuditLog")
class AuditLogTest {

    private var tickSeconds = 1_795_600_000L
    private val fixedClock = { Instant.ofEpochSecond(tickSeconds++) }

    @Nested
    @DisplayName("Hash chain & verification")
    inner class HashChain {

        @Test
        fun `empty log verifies as valid with zero entries`() = runTest {
            val log = AuditLog(InMemoryAuditStorage(), fixedClock)
            val result = log.verify()
            assertEquals(AuditVerificationResult.Valid(0), result)
        }

        @Test
        fun `appended entries form valid SHA-256 hash chain`() = runTest {
            val storage = InMemoryAuditStorage()
            val log = AuditLog(storage, fixedClock)

            val e0 = log.append(AuditKind.TASK_SPEC, """{"intent":"grocery.order"}""")
            val e1 = log.append(AuditKind.POLICY_DECISION, """{"decision":"RequireConfirmation"}""")
            val e2 = log.append(AuditKind.RECEIPT, """{"merchant":"Zepto","total_paise":22100}""")

            assertEquals(0L, e0.seq)
            assertEquals(AuditHasher.GENESIS_HASH, e0.prevHash)
            assertEquals(1L, e1.seq)
            assertEquals(e0.hash, e1.prevHash)
            assertEquals(2L, e2.seq)
            assertEquals(e1.hash, e2.prevHash)
            assertEquals(64, e0.hash.length)

            assertEquals(AuditVerificationResult.Valid(3), log.verify())
        }

        @Test
        fun `verify detects tampered entry payload`() = runTest {
            val entries = mutableListOf<AuditEntry>()
            val storage = MutableListAuditStorage(entries)
            val log = AuditLog(storage, fixedClock)

            log.append(AuditKind.TASK_SPEC, """{"intent":"grocery.order"}""")
            log.append(AuditKind.RECEIPT, """{"merchant":"Zepto","total_paise":22100}""")
            log.append(AuditKind.ACTION, """{"action":"done"}""")

            // Tamper with middle entry's payload without recomputing hash
            entries[1] = entries[1].copy(payloadJson = """{"merchant":"Zepto","total_paise":99900}""")

            val result = log.verify()
            assertTrue(result is AuditVerificationResult.Invalid)
            val invalid = result as AuditVerificationResult.Invalid
            assertEquals(1L, invalid.failedAtSeq)
            assertTrue(invalid.reason.contains("tamper", ignoreCase = true))
        }

        @Test
        fun `verify detects deleted middle entry`() = runTest {
            val entries = mutableListOf<AuditEntry>()
            val storage = MutableListAuditStorage(entries)
            val log = AuditLog(storage, fixedClock)

            log.append(AuditKind.TASK_SPEC, """{"intent":"grocery.order"}""")
            log.append(AuditKind.POLICY_DECISION, """{"decision":"Allow"}""")
            log.append(AuditKind.RECEIPT, """{"total_paise":10000}""")

            // Delete middle entry
            entries.removeAt(1)

            val result = log.verify()
            assertTrue(result is AuditVerificationResult.Invalid)
            val invalid = result as AuditVerificationResult.Invalid
            assertEquals(2L, invalid.failedAtSeq)
        }

        @Test
        fun `verify detects deleted first entry`() = runTest {
            val entries = mutableListOf<AuditEntry>()
            val storage = MutableListAuditStorage(entries)
            val log = AuditLog(storage, fixedClock)

            log.append(AuditKind.TASK_SPEC, """{"intent":"grocery.order"}""")
            log.append(AuditKind.RECEIPT, """{"total_paise":10000}""")

            entries.removeAt(0)

            val result = log.verify()
            assertTrue(result is AuditVerificationResult.Invalid)
            assertEquals(1L, (result as AuditVerificationResult.Invalid).failedAtSeq)
        }

        @Test
        fun `verify detects reordered entries`() = runTest {
            val entries = mutableListOf<AuditEntry>()
            val storage = MutableListAuditStorage(entries)
            val log = AuditLog(storage, fixedClock)

            log.append(AuditKind.TASK_SPEC, """{"intent":"a"}""")
            log.append(AuditKind.POLICY_DECISION, """{"intent":"b"}""")
            log.append(AuditKind.ACTION, """{"intent":"c"}""")

            // Swap entries 1 and 2
            val tmp = entries[1]
            entries[1] = entries[2]
            entries[2] = tmp

            val result = log.verify()
            assertTrue(result is AuditVerificationResult.Invalid)
            assertEquals(2L, (result as AuditVerificationResult.Invalid).failedAtSeq)
        }
    }

    @Nested
    @DisplayName("File-backed JSONL & encryption")
    inner class FileStorageTests {

        @Test
        fun `file-backed JSONL persists across AuditLog instances`(@TempDir tempDir: Path) = runTest {
            val file = tempDir.resolve("audit.jsonl").toFile()

            val log1 = AuditLog(FileAuditStorage(file), fixedClock)
            log1.append(AuditKind.TASK_SPEC, """{"intent":"bill.pay","merchant":"BSES"}""")
            log1.append(AuditKind.CONFIRMATION, """{"phrase":"confirm","total_paise":184000}""")

            val lines = file.readLines()
            assertEquals(2, lines.size)

            // Reopen from disk and append another entry
            val log2 = AuditLog(FileAuditStorage(file), fixedClock)
            val e2 = log2.append(AuditKind.RECEIPT, """{"merchant":"BSES","total_paise":184000}""")
            assertEquals(2L, e2.seq)
            assertEquals(AuditVerificationResult.Valid(3), log2.verify())
        }

        @Test
        fun `encrypted file storage hides plaintext on disk and verifies on read`(@TempDir tempDir: Path) = runTest {
            val file = tempDir.resolve("audit.enc.jsonl").toFile()
            val cipher = TestXorCipher(key = 0x5A)
            val storage = FileAuditStorage(file, cipher = cipher)
            val log = AuditLog(storage, fixedClock)

            log.append(AuditKind.RECEIPT, """{"merchant":"Zepto","total_paise":22100}""")
            log.append(AuditKind.ACTION, """{"action":"completed"}""")

            val rawDiskText = file.readText()
            assertFalse(rawDiskText.contains("Zepto"))
            assertFalse(rawDiskText.contains("22100"))

            assertEquals(AuditVerificationResult.Valid(2), log.verify())
        }

        @Test
        fun `tampering raw JSONL file on disk fails verify`(@TempDir tempDir: Path) = runTest {
            val file = File(tempDir.toFile(), "audit.jsonl")
            val log = AuditLog(FileAuditStorage(file), fixedClock)
            log.append(AuditKind.TASK_SPEC, """{"intent":"grocery.order"}""")
            log.append(AuditKind.RECEIPT, """{"total_paise":22100}""")

            val updated = file.readText().replace("22100", "99900")
            file.writeText(updated)

            val result = log.verify()
            assertTrue(result is AuditVerificationResult.Invalid)
        }
    }

    @Nested
    @DisplayName("Speakable summaries")
    inner class SpeakableTests {

        @Test
        fun `speakable uses explicit summary when present`() = runTest {
            val log = AuditLog(InMemoryAuditStorage(), fixedClock)
            val entry = log.append(
                AuditKind.RECEIPT,
                """{"summary":"Ordered milk and bread from Zepto for ₹221."}""",
            )
            assertEquals("Ordered milk and bread from Zepto for ₹221.", log.speakable(entry))
        }

        @Test
        fun `speakable formats structured fields with Indian rupee grouping`() = runTest {
            val log = AuditLog(InMemoryAuditStorage(), fixedClock)
            val receipt = log.append(
                AuditKind.RECEIPT,
                """{"merchant":"BSES","total_paise":10000000}""",
            )
            val policy = log.append(
                AuditKind.POLICY_DECISION,
                """{"decision":"Refuse","reason":"UPI PIN entry cannot be automated"}""",
            )

            assertEquals(
                "Completed payment or order on BSES for ₹1,00,000.",
                log.speakable(receipt),
            )
            assertEquals(
                "Policy check: Refuse (UPI PIN entry cannot be automated).",
                log.speakable(policy),
            )
        }

        @Test
        fun `speakable formats SCREEN_SIGHT and VOICE_COMMAND entries`() = runTest {
            val log = AuditLog(InMemoryAuditStorage(), fixedClock)
            val sight = log.append(
                AuditKind.SCREEN_SIGHT,
                """{"package_name":"com.zepto","node_key":"id:add_btn","label":"Add to cart","confidence":0.95,"screenshot_sent":true}""",
            )
            val voice = log.append(
                AuditKind.VOICE_COMMAND,
                """{"command":"whats_on_screen","provider":"ON_DEVICE"}""",
            )

            assertEquals("Screen Sight labelled control as Add to cart in com.zepto.", log.speakable(sight))
            assertEquals("Voice command: whats_on_screen.", log.speakable(voice))
            assertEquals(AuditVerificationResult.Valid(2), log.verify())
        }
    }

    private class MutableListAuditStorage(
        private val backing: MutableList<AuditEntry>,
    ) : AuditStorage {
        override suspend fun append(entry: AuditEntry) {
            backing.add(entry)
        }

        override suspend fun readAll(): List<AuditEntry> = backing.toList()
    }

    private class TestXorCipher(private val key: Int) : AuditCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray =
            ByteArray(plaintext.size) { i -> (plaintext[i].toInt() xor key).toByte() }

        override fun decrypt(ciphertext: ByteArray): ByteArray =
            ByteArray(ciphertext.size) { i -> (ciphertext[i].toInt() xor key).toByte() }
    }
}
