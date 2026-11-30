package ai.glimpse.perception

import ai.glimpse.common.TextNormalizer

enum class PerceptionQueryKind {
    CURRENCY,
    SHORT_TEXT,
    SCENE,
    MENU,
    DOCUMENT,
    MEDICINE,
    EXPIRY,
    TRAFFIC_SIGNAL,
    ABSENCE,
    PRIVATE_OR_OFFLINE,
}

enum class PerceptionTier { ON_DEVICE, CLOUD_SNAPSHOT, CLOUD_FLASH, LIVE }

data class PerceptionRoute(
    val kind: PerceptionQueryKind,
    val tiers: List<PerceptionTier>,
    val latencyBudgetMs: Long?,
    val hardLine: String,
    /** True when the answer must never come from a VLM alone. */
    val requiresDeterministicVerifier: Boolean,
    /** True when no frame may leave the device. */
    val onDeviceOnly: Boolean,
    /** Lab-only kinds are refused outside the closed O&M beta. */
    val labOnly: Boolean = false,
)

/**
 * The router table from PRD §8.2. Continuous perception runs on device; the cloud is
 * called on demand and never for currency or private/offline requests.
 */
class PerceptionRouter(
    private val hazardLabBetaEnabled: Boolean = false,
) {
    fun route(kind: PerceptionQueryKind, offline: Boolean = false, privateMode: Boolean = false): PerceptionRoute {
        if (offline || privateMode) return table.getValue(PerceptionQueryKind.PRIVATE_OR_OFFLINE).copy(kind = kind)
        return table.getValue(kind)
    }

    /** Lab gating for hazard-adjacent kinds (PRD §6.2, D4). */
    fun isAllowed(route: PerceptionRoute): Boolean = !route.labOnly || hazardLabBetaEnabled

    /** Deterministic keyword classification of a LOOK request, EN/HI/Hinglish. */
    fun classify(utterance: String): PerceptionQueryKind {
        val t = " " + TextNormalizer.normalize(utterance) + " "
        fun has(vararg words: String) = words.any { t.contains(it) }
        return when {
            has(" signal", "safe to cross", "cross the road", "traffic light") -> PerceptionQueryKind.TRAFFIC_SIGNAL
            has("is there no", "are there no", "nothing in front", "is it clear", "any stairs", "koi nahi") -> PerceptionQueryKind.ABSENCE
            has(" menu ", " menu?", " menu.", " मेनू", " मेन्यु") && CameraGrounding.target(utterance) != "menu" -> PerceptionQueryKind.MENU
            has(" note", "notes", "currency", "rupee", "kitne paise", "count money", "count cash", "nota", "नोट", "पैसे गिन") -> PerceptionQueryKind.CURRENCY
            has("medicine", "tablet", "strip", "dawai", "dawa", "goli", "दवा", "दवाई", "गोली") -> PerceptionQueryKind.MEDICINE
            has("expire", "expiry", "best before", "use by", "kharab", "एक्सपायर") -> PerceptionQueryKind.EXPIRY
            has("document", "letter", "page", "pdf", "form", "bill ", "chitthi", "पत्र") -> PerceptionQueryKind.DOCUMENT
            has("read this", "read the", "what does it say", "label", "padho", "kya likha", "पढ़ो", "क्या लिखा") -> PerceptionQueryKind.SHORT_TEXT
            else -> PerceptionQueryKind.SCENE
        }
    }

    private val table: Map<PerceptionQueryKind, PerceptionRoute> = listOf(
        PerceptionRoute(PerceptionQueryKind.CURRENCY, listOf(PerceptionTier.ON_DEVICE), 500,
            "Two frames and both faces. Never decided by the VLM alone", requiresDeterministicVerifier = true, onDeviceOnly = true),
        PerceptionRoute(PerceptionQueryKind.SHORT_TEXT, listOf(PerceptionTier.ON_DEVICE, PerceptionTier.CLOUD_SNAPSHOT), 700,
            "OCR and VLM must agree", requiresDeterministicVerifier = true, onDeviceOnly = false),
        PerceptionRoute(PerceptionQueryKind.SCENE, listOf(PerceptionTier.CLOUD_SNAPSHOT, PerceptionTier.ON_DEVICE), 1_500,
            "T0 detector labels injected as grounding", requiresDeterministicVerifier = false, onDeviceOnly = false),
        PerceptionRoute(PerceptionQueryKind.MENU, listOf(PerceptionTier.ON_DEVICE, PerceptionTier.CLOUD_FLASH), 3_000,
            "Speak only OCR lines selected for the question. Do not infer missing prices", requiresDeterministicVerifier = true, onDeviceOnly = false),
        PerceptionRoute(PerceptionQueryKind.DOCUMENT, listOf(PerceptionTier.CLOUD_FLASH), 3_000,
            "Verbatim spans come from OCR, not paraphrase", requiresDeterministicVerifier = true, onDeviceOnly = false),
        PerceptionRoute(PerceptionQueryKind.MEDICINE, listOf(PerceptionTier.ON_DEVICE, PerceptionTier.CLOUD_SNAPSHOT), 3_000,
            "Never infers a dosage. Disagreement goes to a human", requiresDeterministicVerifier = true, onDeviceOnly = false),
        PerceptionRoute(PerceptionQueryKind.EXPIRY, listOf(PerceptionTier.ON_DEVICE, PerceptionTier.CLOUD_SNAPSHOT), 1_500,
            "Relative dates only from a parsed date", requiresDeterministicVerifier = true, onDeviceOnly = false),
        PerceptionRoute(PerceptionQueryKind.TRAFFIC_SIGNAL, listOf(PerceptionTier.ON_DEVICE), null,
            "Never says \"safe to cross\"", requiresDeterministicVerifier = true, onDeviceOnly = true, labOnly = true),
        PerceptionRoute(PerceptionQueryKind.ABSENCE, emptyList(), null,
            "The VLM is never allowed to assert absence", requiresDeterministicVerifier = true, onDeviceOnly = true),
        PerceptionRoute(PerceptionQueryKind.PRIVATE_OR_OFFLINE, listOf(PerceptionTier.ON_DEVICE), null,
            "No frames leave the device", requiresDeterministicVerifier = false, onDeviceOnly = true),
    ).associateBy { it.kind }
}
