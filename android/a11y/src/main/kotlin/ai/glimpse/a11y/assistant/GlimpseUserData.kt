package ai.glimpse.a11y.assistant

import ai.glimpse.agent.trust.SpendRecord
import ai.glimpse.agent.trust.SpendStore
import ai.glimpse.assist.TrustedContact
import ai.glimpse.metering.Plan
import ai.glimpse.perception.Prescription
import ai.glimpse.policy.Paise
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/**
 * The user's own setup for the assistant: trusted contacts (SOS + human fallback), registered
 * medicines (medicine mode), and feature switches. App-private storage; backups are disabled
 * for this app, and nothing here is ever sent to a model.
 */
class GlimpseUserData(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("glimpse_user_data", Context.MODE_PRIVATE)

    var userName: String
        get() = prefs.getString(KEY_NAME, "").orEmpty()
        set(v) = prefs.edit().putString(KEY_NAME, v.trim()).apply()

    /** "Mummy, +919810000000" per line. */
    var trustedContactsText: String
        get() = prefs.getString(KEY_CONTACTS, "").orEmpty()
        set(v) = prefs.edit().putString(KEY_CONTACTS, v).apply()

    /** "Telma 40 mg" per line or comma. */
    var medicinesText: String
        get() = prefs.getString(KEY_MEDS, "").orEmpty()
        set(v) = prefs.edit().putString(KEY_MEDS, v).apply()

    /** On-phone agent for Zepto/Blinkit (beta). Spends are always confirmed and PIN-gated. */
    var letGlimpseDriveApps: Boolean
        get() = prefs.getBoolean(KEY_DRIVE, true)
        set(v) = prefs.edit().putBoolean(KEY_DRIVE, v).apply()

    var objectMemoryEnabled: Boolean
        get() = prefs.getBoolean(KEY_OBJECTS, false)
        set(v) = prefs.edit().putBoolean(KEY_OBJECTS, v).apply()

    /**
     * "Let my glasses work on their own": copies the Gemini/Wispr keys, trusted contacts and
     * medicines to paired glasses over the encrypted link. Off by default; turning it off wipes
     * them from the glasses at the next connection.
     */
    var glassesStandaloneAllowed: Boolean
        get() = prefs.getBoolean(KEY_GLASSES_STANDALONE, false)
        set(v) = prefs.edit().putBoolean(KEY_GLASSES_STANDALONE, v).apply()

    /** Optional HTTPS relay for SOS from glasses that have no SIM card. */
    var sosWebhookUrl: String
        get() = prefs.getString(KEY_SOS_WEBHOOK, "").orEmpty()
        set(v) = prefs.edit().putString(KEY_SOS_WEBHOOK, v.trim()).apply()

    var plan: Plan
        get() = runCatching { Plan.valueOf(prefs.getString(KEY_PLAN, Plan.FREE.name)!!) }.getOrDefault(Plan.FREE)
        set(v) = prefs.edit().putString(KEY_PLAN, v.name).apply()

    fun trustedContacts(): List<TrustedContact> = parseContacts(trustedContactsText)

    fun prescriptions(): List<Prescription> = parsePrescriptions(medicinesText)

    companion object {
        private const val KEY_NAME = "user_name"
        private const val KEY_CONTACTS = "trusted_contacts"
        private const val KEY_MEDS = "medicines"
        private const val KEY_DRIVE = "drive_apps"
        private const val KEY_OBJECTS = "object_memory"
        private const val KEY_PLAN = "plan"
        private const val KEY_GLASSES_STANDALONE = "glasses_standalone"
        private const val KEY_SOS_WEBHOOK = "sos_webhook"

        private val PHONE = Regex("""\+?\d[\d\s-]{8,}\d""")
        private val MED = Regex("""^(.*?)\s*(\d+(?:\.\d+)?\s*(?:mg|mcg|g|ml|iu|%))?$""", RegexOption.IGNORE_CASE)

        fun parseContacts(text: String): List<TrustedContact> = text.lines().mapNotNull { line ->
            val phone = PHONE.find(line)?.value ?: return@mapNotNull null
            val name = line.replace(phone, "").trim().trim(',', '-', ':').trim().ifEmpty { "Contact" }
            val digits = phone.filter { it.isDigit() }
            val e164 = if (phone.trim().startsWith("+")) "+$digits" else if (digits.length == 10) "+91$digits" else "+$digits"
            TrustedContact(name, e164)
        }

        fun parsePrescriptions(text: String): List<Prescription> = text.split('\n', ',', ';')
            .map { it.trim() }.filter { it.isNotEmpty() }
            .mapNotNull { entry ->
                val m = MED.find(entry) ?: return@mapNotNull null
                val name = m.groupValues[1].trim().ifEmpty { return@mapNotNull null }
                Prescription(brandName = name, strength = m.groupValues[2].trim().ifEmpty { null })
            }
    }
}

/**
 * Persisted spend ledger: daily and per-merchant caps must survive a service restart, or a
 * crash could reset them (PRD §9.3).
 */
class FileSpendStore(private val file: File) : SpendStore {
    override suspend fun load(): List<SpendRecord> = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext emptyList()
        file.readLines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size != 3) return@mapNotNull null
            runCatching { SpendRecord(LocalDate.parse(p[0]), p[1], Paise(p[2].toLong())) }.getOrNull()
        }.filter { it.date.isAfter(LocalDate.now().minusDays(35)) }
    }

    override suspend fun append(record: SpendRecord) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        file.appendText("${record.date}\t${record.merchant.replace('\t', ' ')}\t${record.amount.value}\n")
    }
}
