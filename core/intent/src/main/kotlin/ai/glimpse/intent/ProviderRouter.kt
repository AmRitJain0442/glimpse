package ai.glimpse.intent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

data class ProviderRouterConfig(
    val preferredOrder: List<IntentProviderId> = listOf(
        IntentProviderId.WISPR_FLOW,
        IntentProviderId.GEMINI_CLEANUP,
        IntentProviderId.ON_DEVICE,
    ),
    val timeoutMs: Long = 10_000L,
    val offlineMode: Boolean = false,
    val profileProviderOrder: List<IntentProviderId> = preferredOrder,
) {
    companion object {
        /**
         * Sprint 1B preset for short push-to-talk reflex/navigation commands:
         * try on-device STT first for low latency before cloud cleanup.
         */
        fun forShortVoiceCommands(
            timeoutMs: Long = 5_000L,
            offlineMode: Boolean = false,
        ): ProviderRouterConfig = ProviderRouterConfig(
            preferredOrder = listOf(
                IntentProviderId.ON_DEVICE,
                IntentProviderId.GEMINI_CLEANUP,
                IntentProviderId.WISPR_FLOW,
            ),
            timeoutMs = timeoutMs,
            offlineMode = offlineMode,
            profileProviderOrder = listOf(
                IntentProviderId.WISPR_FLOW,
                IntentProviderId.GEMINI_CLEANUP,
                IntentProviderId.ON_DEVICE,
            ),
        )
    }
}

data class ProviderAttempt(
    val provider: IntentProviderId,
    val succeeded: Boolean,
    val latencyMs: Long,
    val failureReason: String? = null,
)

data class RoutedIntentResult(
    val result: IntentResult,
    val attempts: List<ProviderAttempt>,
)

class IntentRoutingException(
    val attempts: List<ProviderAttempt>,
    message: String = "All intent input providers failed: ${attempts.joinToString { "${it.provider}=${it.failureReason}" }}",
) : RuntimeException(message)

/**
 * Chooses an [IntentInputProvider] from [config], runs central [ContextRedactor.redact]
 * before every provider call, enforces offline and sensitive-screen exclusions,
 * and falls back on error or timeout.
 */
class ProviderRouter(
    providers: List<IntentInputProvider>,
    private val config: ProviderRouterConfig = ProviderRouterConfig(),
    private val speechProfile: suspend () -> SpeechProfile = { SpeechProfile() },
) {
    private val providerMap: Map<IntentProviderId, IntentInputProvider> =
        providers.associateBy { it.id }

    suspend fun transcribe(audio: AudioSource, ctx: IntentContext): IntentResult =
        transcribeWithMetrics(audio, ctx).result

    suspend fun transcribeWithMetrics(audio: AudioSource, ctx: IntentContext): RoutedIntentResult {
        val sensitiveScreen = ContextRedactor.isSensitive(ctx)
        val profile = if (sensitiveScreen) SpeechProfile() else {
            ctx.speechProfile.takeUnless { it == SpeechProfile() } ?: speechProfile()
        }
        val redactedCtx = ContextRedactor.redact(ctx)

        val order = if (profile.useCloudContext && profile.biasingTerms().isNotEmpty()) {
            config.profileProviderOrder
        } else config.preferredOrder
        val candidates = order.mapNotNull { providerId ->
            when {
                config.offlineMode && providerId != IntentProviderId.ON_DEVICE -> null
                // PRD §3.4: Wispr Flow is never used on banking, UPI, OTP, or payment screens
                sensitiveScreen && providerId == IntentProviderId.WISPR_FLOW -> null
                else -> providerMap[providerId]
            }
        }

        if (candidates.isEmpty()) {
            throw IntentRoutingException(
                attempts = emptyList(),
                message = "No eligible intent providers configured for current mode/context",
            )
        }

        val attempts = mutableListOf<ProviderAttempt>()
        for (provider in candidates) {
            val startNanos = System.nanoTime()
            try {
                val providerProfile = when {
                    provider.id == IntentProviderId.ON_DEVICE || profile.useCloudContext -> profile
                    provider.id == IntentProviderId.GEMINI_CLEANUP ->
                        SpeechProfile(patientListening = profile.patientListening)
                    else -> SpeechProfile()
                }
                val context = redactedCtx.copy(speechProfile = providerProfile)
                val result = withTimeout(config.timeoutMs) { provider.transcribe(audio, context) }
                val examples = if (provider.id == IntentProviderId.GEMINI_CLEANUP && providerProfile.useCloudContext) {
                    providerProfile.examplesFor(result.rawText.orEmpty()).map { it.meant }
                } else emptyList()
                val hints = providerProfile.biasingTerms() + examples
                val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
                val personalized = if (sensitiveScreen) result else profile.applyTo(result, hints)
                val recorded = personalized.copy(
                    provider = provider.id,
                    latencyMs = if (result.latencyMs > 0L) result.latencyMs else elapsedMs,
                )
                attempts.add(
                    ProviderAttempt(
                        provider = provider.id,
                        succeeded = true,
                        latencyMs = recorded.latencyMs,
                    ),
                )
                return RoutedIntentResult(result = recorded, attempts = attempts.toList())
            } catch (timeout: TimeoutCancellationException) {
                val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
                attempts.add(
                    ProviderAttempt(
                        provider = provider.id,
                        succeeded = false,
                        latencyMs = elapsedMs,
                        failureReason = "Timed out after ${config.timeoutMs}ms",
                    ),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
                attempts.add(
                    ProviderAttempt(
                        provider = provider.id,
                        succeeded = false,
                        latencyMs = elapsedMs,
                        failureReason = error.message ?: error::class.simpleName,
                    ),
                )
            }
        }

        throw IntentRoutingException(attempts.toList())
    }
}
