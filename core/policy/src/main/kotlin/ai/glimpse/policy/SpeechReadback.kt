package ai.glimpse.policy

/** Locally attached transcript provenance for confirmation. Never parsed from model output. */
data class SpeechReadback(val heard: String?, val interpreted: String) {
    fun render(language: ReadbackTemplate.Language = ReadbackTemplate.Language.ENGLISH): String =
        when (language) {
            ReadbackTemplate.Language.ENGLISH -> if (heard == null) {
                "I understood: $interpreted."
            } else {
                "I heard \"$heard\" as \"$interpreted\"."
            }
            ReadbackTemplate.Language.HINDI -> if (heard == null) {
                "मैंने समझा: $interpreted।"
            } else {
                "मैंने \"$heard\" को \"$interpreted\" समझा।"
            }
        }
}
