package ai.glimpse.a11y.assistant

import ai.glimpse.a11y.GlimpseServiceController
import ai.glimpse.a11y.look.LiveMode
import ai.glimpse.a11y.look.LookCoordinator
import ai.glimpse.vision.LookPipeline
import ai.glimpse.agent.AgentEarcon
import ai.glimpse.agent.ProviderRegistry
import ai.glimpse.agent.RouteEnvironment
import ai.glimpse.agent.skillpack.BuiltInSkillPacks
import ai.glimpse.assist.GeoFix
import ai.glimpse.assistant.AssistantPorts
import ai.glimpse.assistant.LIVE_WINDOW_SECONDS
import ai.glimpse.perception.PerceptionQueryKind
import ai.glimpse.perception.CameraGrounding
import ai.glimpse.perception.WatchTarget
import ai.glimpse.voice.Earcon
import ai.glimpse.voice.SpeechOutput
import ai.glimpse.voice.SpeechPriority
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android implementation of the assistant's platform port. Everything is spoken through the
 * single TalkBack-safe [SpeechOutput]; replies come from the user's next push-to-talk.
 */
class AndroidAssistantPorts(
    private val context: Context,
    private val controller: GlimpseServiceController,
    private val speech: SpeechOutput,
    private val driver: AccessibilityUiDriver,
    private val look: ai.glimpse.vision.LookPipeline?,
    private val userData: GlimpseUserData,
    /** Provider ids whose official API / MCP connection is configured. */
    private val connectedApis: () -> Set<String>,
    /** Connected AI glasses, if any: then they are the camera and the compass. */
    private val glasses: ai.glimpse.a11y.glasses.GlassesHub? = null,
    /** The chat title of the focused message box right now (null when none is focused). */
    private val currentChat: () -> String? = { null },
    /** Walking directions (OpenStreetMap + GPS + compass). */
    private val walking: ai.glimpse.a11y.nav.WalkingNavigator? = null,
) : AssistantPorts {

    override suspend fun startWalkingNavigation(destination: String): String =
        walking?.start(destination) ?: super.startWalkingNavigation(destination)
    override suspend fun stopWalkingNavigation(): String = walking?.stop() ?: super.stopWalkingNavigation()
    override suspend fun walkingStatus(): String = walking?.status() ?: super.walkingStatus()
    override suspend fun whereAmI(): String = walking?.whereAmI() ?: super.whereAmI()
    override suspend fun openWalkingDirectionsInMaps(): String = walking?.openInMaps() ?: super.openWalkingDirectionsInMaps()

    override suspend fun recheckRecipient(expected: String): Boolean = currentChat() == expected

    override suspend fun say(text: String) = speech.speak(text, priority = SpeechPriority.ANSWER)

    override suspend fun earcon(earcon: AgentEarcon) = speech.playEarcon(
        when (earcon) {
            AgentEarcon.WORKING -> Earcon.WORKING
            AgentEarcon.AGENT_DRIVING -> Earcon.AGENT_DRIVING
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
        // Glasses first: no aiming needed. Their shutter cue plays on the glasses themselves.
        val hub = glasses
        if (hub != null && hub.hasCamera) {
            val frame = hub.captureStill()
            if (frame != null) return pipeline.answer(kind, question, frame.jpeg)
            say("The glasses camera didn't answer, so I'm using your phone.")
        }
        speech.playEarcon(Earcon.SHUTTER)
        val capture = LookCoordinator.capture(context) ?: return "I couldn't use the camera. Check that Glimpse has camera permission."
        return pipeline.answer(kind, question, capture.jpeg)
    }

    override suspend fun startLive(question: String?): String {
        if (look == null) return "Set up Gemini in Glimpse settings to use Live View."
        if (!runLive(LIVE_WINDOW_SECONDS, LiveMode.LIVE)) return "I couldn't start Live View. Check the camera permission or stop the current session first."
        // Short: Live View stays quiet while Glimpse talks, so a long intro eats the window.
        say("Live View on, $LIVE_WINDOW_SECONDS seconds. Keep using your cane or guide.")
        return ""
    }

    /** The assistant speaks walk mode's own introduction (after the route), so nothing is said here. */
    override suspend fun startWalkMode(seconds: Int): String {
        if (look == null) return "Set up Gemini in Glimpse settings to use walk mode."
        LookCoordinator.stopLive() // a running Live View hands over to walk mode
        return if (runLive(seconds, LiveMode.WALK)) "" else "I couldn't start the camera. Check the camera permission and try again."
    }

    override suspend fun walkingNavigationActive(): Boolean = walking?.isActive == true

    override suspend fun startReadMode(seconds: Int): String {
        val pipeline = look ?: return "Set up Gemini in Glimpse settings to use read mode."
        LookCoordinator.stopLive() // a running Live View hands over to read mode
        var lastRead = emptySet<String>()
        var failures = 0
        val started = LookCoordinator.startLive(context, seconds, LiveMode.READ) frameLoop@{ frame ->
            controller.cameraBusyReason()?.takeIf { it != "speaking" }
                ?.let { return@frameLoop cameraLog("frame skipped: $it") }
            if (SystemClock.elapsedRealtime() - frame.capturedAt > 2_500) return@frameLoop cameraLog("frame skipped: stale")
            try {
                val began = SystemClock.elapsedRealtime()
                val lines = withTimeoutOrNull(8_000) { pipeline.liveText(frame.jpeg) } ?: error("Text reading timed out")
                failures = 0
                LookCoordinator.publishText(lines)
                cameraLog("read ${lines.size} lines in ${SystemClock.elapsedRealtime() - began} ms") // never the text itself
                if (lines.isEmpty() || !controller.canNarrateCamera()) return@frameLoop
                // Transcripts jitter frame to frame: only clearly new text is read again.
                val words = lines.joinToString(" ").lowercase().split(Regex("\\W+")).filter { it.length > 1 }.toSet()
                val overlap = if (words.isEmpty() || lastRead.isEmpty()) 0.0 else (words intersect lastRead).size.toDouble() / (words union lastRead).size
                if (overlap >= 0.6) return@frameLoop
                say(pipeline.readAloud(lines))
                lastRead = words
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                cameraLog("reading failed: ${e::class.simpleName}: ${e.message?.take(160)}")
                if (++failures == 2 && controller.canNarrateCamera()) say("Reading is temporarily unavailable.")
            }
        }
        return if (started) "" else "I couldn't start the camera. Check the camera permission and try again."
    }

    private suspend fun runLive(seconds: Int, mode: LiveMode): Boolean {
        val pipeline = look ?: return false
        var lastSpoken = emptyList<String>()
        var lastSentence = ""
        var failures = 0
        return LookCoordinator.startLive(context, seconds, mode) frameLoop@{ frame ->
            // Analysing is silent, so it may run while Glimpse is still talking; only the spoken
            // narration waits. Skip analysis while the user is talking to Glimpse.
            controller.cameraBusyReason()?.takeIf { it != "speaking" }
                ?.let { return@frameLoop cameraLog("frame skipped: $it") }
            if (SystemClock.elapsedRealtime() - frame.capturedAt > 2_500) return@frameLoop cameraLog("frame skipped: stale")
            try {
                val began = SystemClock.elapsedRealtime()
                val detections = withTimeoutOrNull(6_000) { pipeline.liveObservations(frame.jpeg) }
                    ?: error("Camera analysis timed out")
                failures = 0
                LookCoordinator.publish(detections)
                val visible = CameraGrounding.sightings(detections)
                cameraLog("detected in ${SystemClock.elapsedRealtime() - began} ms: ${visible.ifEmpty { listOf("nothing") }.joinToString("; ")}")
                if (visible.toSet() == lastSpoken.toSet() || !controller.canNarrateCamera()) return@frameLoop // order jitters with box size
                val answer = withTimeoutOrNull(2_000) { pipeline.narrateLive(detections) }.orEmpty()
                if (controller.canNarrateCamera() && SystemClock.elapsedRealtime() - frame.capturedAt <= 8_000) {
                    if (answer.isNotBlank()) {
                        if (answer != lastSentence) say(answer) // the top three may not have changed
                        lastSentence = answer
                        lastSpoken = visible
                    } else if (visible.isEmpty()) {
                        lastSpoken = emptyList()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                cameraLog("analysis failed: ${e::class.simpleName}: ${e.message?.take(160)}")
                if (++failures == 2 && controller.canNarrateCamera()) say("Camera analysis is temporarily unavailable.")
            }
        }
    }

    /** Labels, timings and error types only; never image or speech content. */
    private fun cameraLog(message: String) {
        val debuggable = context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable) android.util.Log.i("GlimpseCamera", message)
    }

    override suspend fun stopLive(): String =
        if (LookCoordinator.stopLive()) "Live View off." else "Live View is already off."

    override suspend fun armWatcher(target: WatchTarget): String? =
        glasses?.armWatcher(target) ?: if (glasses == null) "Watching for ${target.spokenName} needs AI glasses connected, so the camera faces the road." else null

    override suspend fun disarmWatchers() { glasses?.disarmWatchers() }

    override suspend fun pairGlasses(): String = glasses?.startPairing() ?: "Glasses support isn't running. Restart the Glimpse service."

    override suspend fun insertIntoFocusedField(text: String): Boolean = driver.setFocusedText(text)

    override suspend fun pressSend(): Boolean = driver.pressSend()

    override suspend fun openLink(url: String): Boolean = openIntent(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    override suspend fun currentLocation(): GeoFix? = AndroidSosChannels.lastKnownLocation(context)

    /** Heading only from glasses that really know north; otherwise compass directions, never a guessed clock face. */
    override suspend fun headingDegrees(): Double? = glasses?.headingDegrees()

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
