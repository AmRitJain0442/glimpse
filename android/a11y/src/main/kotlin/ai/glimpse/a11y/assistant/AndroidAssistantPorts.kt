package ai.glimpse.a11y.assistant

import ai.glimpse.a11y.GlimpseServiceController
import ai.glimpse.a11y.look.LookCoordinator
import ai.glimpse.a11y.look.LookPipeline
import ai.glimpse.agent.AgentEarcon
import ai.glimpse.agent.ProviderRegistry
import ai.glimpse.agent.RouteEnvironment
import ai.glimpse.agent.skillpack.BuiltInSkillPacks
import ai.glimpse.assist.GeoFix
import ai.glimpse.assistant.AssistantPorts
import ai.glimpse.perception.PerceptionQueryKind
import ai.glimpse.perception.WatchTarget
import ai.glimpse.voice.Earcon
import ai.glimpse.voice.SpeechOutput
import ai.glimpse.voice.SpeechPriority
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Android implementation of the assistant's platform port. Everything is spoken through the
 * single TalkBack-safe [SpeechOutput]; replies come from the user's next push-to-talk.
 */
class AndroidAssistantPorts(
    private val context: Context,
    private val controller: GlimpseServiceController,
    private val speech: SpeechOutput,
    private val driver: AccessibilityUiDriver,
    private val look: LookPipeline?,
    private val userData: GlimpseUserData,
    /** Provider ids whose official API / MCP connection is configured. */
    private val connectedApis: () -> Set<String>,
) : AssistantPorts {

    override suspend fun say(text: String) = speech.speak(text, priority = SpeechPriority.ANSWER)

    override suspend fun earcon(earcon: AgentEarcon) = speech.playEarcon(
        when (earcon) {
            AgentEarcon.WORKING, AgentEarcon.AGENT_DRIVING -> Earcon.WORKING
            AgentEarcon.SURE, AgentEarcon.DONE -> Earcon.SURE
            AgentEarcon.PROBABLY -> Earcon.PROBABLY
            AgentEarcon.CANT_TELL -> Earcon.CANT_TELL
            AgentEarcon.ERROR -> Earcon.ERROR
        },
    )

    override suspend fun ask(prompt: String, timeoutMs: Long): String? = controller.awaitReply(prompt, timeoutMs)

    override suspend fun enterPinSilence(announcement: String) {
        speech.speak(announcement, priority = SpeechPriority.SYSTEM)
        controller.setPinSilence(true)
    }

    override suspend fun exitPinSilence() = controller.setPinSilence(false)

    override suspend fun launchUpiIntent(uri: String): Boolean = openIntent(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))

    override suspend fun look(kind: PerceptionQueryKind, question: String): String {
        val pipeline = look ?: return "Looking needs your Gemini key in Glimpse settings for now."
        speech.playEarcon(Earcon.WORKING)
        val capture = LookCoordinator.capture(context) ?: return "I couldn't use the camera. Check that Glimpse has camera permission."
        return pipeline.answer(kind, question, capture)
    }

    override suspend fun startLive(question: String?): String =
        "Live view isn't in this build yet. Tap look for a snapshot instead."

    override suspend fun armWatcher(target: WatchTarget): String? =
        "Watching for ${target.spokenName} needs the on-device text reader, which isn't in this build yet."

    override suspend fun disarmWatchers() = Unit

    override suspend fun insertIntoFocusedField(text: String): Boolean = driver.setFocusedText(text)

    override suspend fun pressSend(): Boolean = driver.pressSend()

    override suspend fun openLink(url: String): Boolean = openIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    override suspend fun currentLocation(): GeoFix? = AndroidSosChannels.lastKnownLocation(context)

    /** No fused compass yet: guidance falls back to compass directions, never a guessed clock face. */
    override suspend fun headingDegrees(): Double? = null

    override suspend fun routeEnvironment(): RouteEnvironment {
        val installed = ProviderRegistry.ALL.mapNotNull { it.androidPackage }.filter(driver::isInstalled).toSet()
        val skillReady = if (!userData.letGlimpseDriveApps) emptySet() else BuiltInSkillPacks.ALL
            .filter { it.packageName in installed && it.supports(driver.versionCode(it.packageName)) }
            .map { it.providerId }.toSet()
        return RouteEnvironment(installedPackages = installed, connectedApis = connectedApis(), skillPacksReady = skillReady)
    }

    override suspend fun waitMs(ms: Long) = delay(ms)

    private suspend fun openIntent(intent: Intent): Boolean = withContext(Dispatchers.Main) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.isSuccess
    }
}
