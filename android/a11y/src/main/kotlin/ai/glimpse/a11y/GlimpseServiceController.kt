package ai.glimpse.a11y

import ai.glimpse.intent.AppType
import ai.glimpse.intent.CommandRouter
import ai.glimpse.intent.IntentContext
import ai.glimpse.intent.ProviderRouter
import ai.glimpse.intent.ScreenSensitivity
import ai.glimpse.intent.VoiceCommand
import ai.glimpse.screensight.FocusHealInput
import ai.glimpse.screensight.FocusHealer
import ai.glimpse.screensight.IndexedScreenNode
import ai.glimpse.screensight.NodeFindInput
import ai.glimpse.screensight.NodeFinder
import ai.glimpse.screensight.PrivacyGuard
import ai.glimpse.screensight.ScreenNode
import ai.glimpse.screensight.ScreenSightAuditLogger
import ai.glimpse.screensight.ScreenSummaryEngine
import ai.glimpse.screensight.ScreenSummaryInput
import ai.glimpse.voice.AudioCapture
import ai.glimpse.voice.AudioCaptureConfig
import ai.glimpse.voice.Earcon
import ai.glimpse.voice.PttAction
import ai.glimpse.voice.PushToTalkStateMachine
import ai.glimpse.voice.SpeechOutput
import ai.glimpse.voice.SpeechPriority
import ai.glimpse.policy.SpeechReadback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A non-reflex utterance handed to the assistant (errands, compose, look, safety...). */
data class AssistantInvocation(
    val utterance: String,
    val heard: SpeechReadback?,
    val snapshot: CurrentScreenSnapshot?,
    val isSensitiveScreen: Boolean,
)

data class CurrentScreenSnapshot(
    val packageName: String,
    val appVersionCode: Long,
    val appDisplayName: String? = null,
    val screenWidth: Int,
    val screenHeight: Int,
    val rootNode: ScreenNode?,
    val focusedIndexedNode: IndexedScreenNode? = null,
    val focusedPathIndexes: List<Int>? = null,
    val isFlagSecure: Boolean = false,
    val windowTitle: String? = null,
)

/**
 * Pure-Kotlin coordinator behind [GlimpseAccessibilityService], orchestrating
 * volume-down push-to-talk, TalkBack-safe speech, command routing, FocusHealer,
 * ScreenSummaryEngine, NodeFinder, and encrypted audit logging.
 */
private const val DOUBLE_TAP_MS = 400L

class GlimpseServiceController(
    private val scope: CoroutineScope,
    private val isPttEnabled: () -> Boolean,
    private val pttStateMachine: PushToTalkStateMachine,
    private val audioCapture: AudioCapture,
    private val speechOutput: SpeechOutput,
    private val volumeAdjuster: VolumeAdjuster,
    private val commandRouter: CommandRouter,
    private val focusHealer: FocusHealer,
    private val screenSummaryEngine: ScreenSummaryEngine,
    private val nodeFinder: NodeFinder,
    private val auditLogger: ScreenSightAuditLogger,
    private val providerRouterFactory: () -> ProviderRouter,
    private val snapshotProvider: () -> CurrentScreenSnapshot?,
    private val onMissingMicPermissionSpeech: String = "Microphone permission is needed for push to talk.",
    private val speechProfileTerms: suspend () -> List<String> = { emptyList() },
    /**
     * Handles everything that isn't a reflex. When null, Glimpse falls back to the Sprint 1B
     * behaviour ("That's coming soon.").
     */
    private val assistantHandler: (suspend (AssistantInvocation) -> Unit)? = null,
    /** Event-type diagnostics only (never transcripts, screen text or audio). */
    private val log: (String) -> Unit = {},
    /** Moving around the phone by voice: open, tap, scroll, back, home, recents, notifications. */
    private val phoneNavigator: (suspend (VoiceCommand, CurrentScreenSnapshot?, Boolean) -> String?)? = null,
) {
    private val stateLock = Any()
    private var timeoutJob: Job? = null
    private var activeVoiceCommandJob: Job? = null
    private var assistantJob: Job? = null
    private var pendingReply: CompletableDeferred<String?>? = null

    /** Which device's button opened the mic: speech is captured from that device. */
    private enum class InputDevice { PHONE, GLASSES }
    @Volatile private var activeInput = InputDevice.PHONE
    private var captureInUse: AudioCapture = audioCapture
    private var lookJob: Job? = null
    private var lastLookUpMs = Long.MIN_VALUE / 2
    @Volatile private var lastPttEventMs = 0L

    /** Set while glasses are connected; their mic is used when their button is pressed. */
    @Volatile var glassesAudioCapture: AudioCapture? = null

    /** Notified on every PIN-silence change so connected glasses go silent too (PRD §9.3). */
    @Volatile var pinSilenceListener: ((Boolean) -> Unit)? = null

    /**
     * PRD §9.3: while the user enters their UPI PIN, Glimpse says nothing and watches nothing.
     */
    @Volatile
    var isPinSilence: Boolean = false
        private set

    fun setPinSilence(on: Boolean) {
        isPinSilence = on
        runCatching { pinSilenceListener?.invoke(on) }
        if (on) focusHealer.onFocusCleared()
    }

    /**
     * Speak [prompt], then return the user's next push-to-talk utterance (or null on timeout
     * or hush). The reply is never routed as a new command.
     */
    suspend fun awaitReply(prompt: String, timeoutMs: Long): String? {
        if (isPinSilence) return null
        val deferred = CompletableDeferred<String?>()
        synchronized(stateLock) {
            pendingReply?.complete(null)
            pendingReply = deferred
        }
        speechOutput.speak(prompt, priority = SpeechPriority.ANSWER)
        // Allow time for the prompt itself to be spoken (~2.5 words per second).
        val speakingMs = prompt.split(' ').size * 400L
        return try {
            withTimeoutOrNull(timeoutMs + speakingMs) { deferred.await() }
        } finally {
            synchronized(stateLock) { if (pendingReply === deferred) pendingReply = null }
        }
    }

    val isAwaitingReply: Boolean get() = synchronized(stateLock) { pendingReply?.isActive == true }

    @Volatile
    private var volumeUpHeld = false

    /**
     * Volume-up is never consumed. If it goes down while volume-down is held, the user is
     * reaching for the system "hold both volume keys" accessibility shortcut (which toggles
     * TalkBack). Glimpse must never get in the way of that, so any push-to-talk press or
     * capture in progress is cancelled silently, and volume-down passes straight through
     * until volume-up is released.
     */
    fun onVolumeUpEvent(isDown: Boolean, isUp: Boolean): Boolean {
        if (isDown) {
            volumeUpHeld = true
            synchronized(stateLock) {
                timeoutJob?.cancel()
                timeoutJob = null
                pttStateMachine.reset()
            }
            if (captureInUse.isCapturing) {
                cancelAllCapture()
                speechOutput.onMicClosed()
            }
        } else if (isUp) {
            volumeUpHeld = false
        }
        return false
    }

    fun onVolumeDownEvent(
        isDown: Boolean,
        isUp: Boolean,
        repeatCount: Int,
        eventTimeMs: Long,
    ): Boolean {
        if (!isPttEnabled() || volumeUpHeld) {
            return false
        }
        if (isDown && repeatCount == 0) activeInput = InputDevice.PHONE
        if (repeatCount == 0) lastPttEventMs = eventTimeMs
        if (isDown) {
            if (repeatCount > 0) {
                return true
            }
            val actions = synchronized(stateLock) {
                val res = pttStateMachine.onKeyDown(
                    nowMs = eventTimeMs,
                    isSpeaking = speechOutput.isSpeaking,
                )
                scheduleNextTimeoutLocked(eventTimeMs)
                res
            }
            handlePttActions(actions)
            return true
        }
        if (isUp) {
            val actions = synchronized(stateLock) {
                timeoutJob?.cancel()
                timeoutJob = null
                pttStateMachine.onKeyUp(nowMs = eventTimeMs)
            }
            handlePttActions(actions)
            return true
        }
        return false
    }

    fun onAccessibilityFocused(snapshot: CurrentScreenSnapshot) {
        if (isPinSilence) return
        val focused = snapshot.focusedIndexedNode ?: return
        focusHealer.onAccessibilityFocusChanged(
            FocusHealInput(
                packageName = snapshot.packageName,
                appVersionCode = snapshot.appVersionCode,
                screenWidth = snapshot.screenWidth,
                screenHeight = snapshot.screenHeight,
                indexedNode = focused,
                rootNode = snapshot.rootNode,
                isFlagSecure = snapshot.isFlagSecure,
                windowTitle = snapshot.windowTitle,
            ),
        )
    }

    fun onWindowChanged() {
        focusHealer.onFocusCleared()
    }

    fun shutdown() {
        ai.glimpse.a11y.look.LookCoordinator.stopLive()
        synchronized(stateLock) {
            timeoutJob?.cancel()
            timeoutJob = null
            pttStateMachine.reset()
        }
        activeVoiceCommandJob?.cancel()
        activeVoiceCommandJob = null
        cancelAssistant()
        focusHealer.onFocusCleared()
        cancelAllCapture()
        speechOutput.onMicClosed()
        speechOutput.stop()
    }

    /** Runs one utterance through the assistant and returns when it has finished. */
    suspend fun runAssistantAndWait(invocation: AssistantInvocation) {
        launchAssistant(invocation)
        assistantJob?.join()
    }

    private fun cancelAllCapture() {
        audioCapture.cancelCapture()
        glassesAudioCapture?.cancelCapture()
    }

    /**
     * A button on connected glasses. SPEAK follows exactly the volume-down grammar (hold to
     * talk, triple-press hush, held triple-press SOS); LOOK tap takes a snapshot, double-tap
     * opens Live view; HUSH stops everything. [atMs] is the phone's own uptime clock.
     */
    fun onGlassesTrigger(key: ai.glimpse.devices.TriggerKey, down: Boolean, atMs: Long) {
        when (key) {
            ai.glimpse.devices.TriggerKey.SPEAK -> {
                if (down) activeInput = InputDevice.GLASSES
                lastPttEventMs = atMs
                val actions = synchronized(stateLock) {
                    if (down) {
                        val res = pttStateMachine.onKeyDown(nowMs = atMs, isSpeaking = speechOutput.isSpeaking)
                        scheduleNextTimeoutLocked(atMs)
                        res
                    } else {
                        timeoutJob?.cancel()
                        timeoutJob = null
                        pttStateMachine.onKeyUp(nowMs = atMs)
                    }
                }
                handlePttActions(actions)
            }
            ai.glimpse.devices.TriggerKey.LOOK -> {
                if (down) {
                    if (speechOutput.isSpeaking) speechOutput.stop()
                    return
                }
                if (assistantHandler == null) return
                if (atMs - lastLookUpMs <= DOUBLE_TAP_MS) {
                    lookJob?.cancel()
                    lastLookUpMs = Long.MIN_VALUE / 2
                    launchAssistant(AssistantInvocation("live view", null, snapshotProvider(), isSensitiveScreen = false))
                } else {
                    lastLookUpMs = atMs
                    lookJob?.cancel()
                    lookJob = scope.launch {
                        delay(DOUBLE_TAP_MS)
                        launchAssistant(AssistantInvocation("look", null, snapshotProvider(), isSensitiveScreen = false))
                    }
                }
            }
            ai.glimpse.devices.TriggerKey.HUSH -> if (down) hushEverything()
        }
    }

    private fun cancelAssistant() {
        synchronized(stateLock) {
            pendingReply?.complete(null)
            pendingReply = null
        }
        assistantJob?.cancel()
        assistantJob = null
        isPinSilence = false
    }

    fun canNarrateCamera(): Boolean = cameraBusyReason() == null

    /** Why Live View must stay quiet right now, or null when it may speak. */
    fun cameraBusyReason(): String? = when {
        isPinSilence -> "PIN silence"
        speechOutput.isSpeaking -> "speaking"
        speechOutput.isMicOpen -> "listening"
        assistantJob?.isActive == true -> "assistant running"
        activeVoiceCommandJob?.isActive == true -> "voice command running"
        else -> null
    }

    private fun launchAssistant(invocation: AssistantInvocation) {
        log("assistant: invoked (sensitiveScreen=${invocation.isSensitiveScreen})")
        val handler = assistantHandler ?: return
        assistantJob?.cancel()
        assistantJob = scope.launch {
            try {
                handler(invocation)
            } finally {
                isPinSilence = false
            }
        }
    }

    private fun scheduleNextTimeoutLocked(baseTimeMs: Long) {
        timeoutJob?.cancel()
        timeoutJob = null
        val delayMs = pttStateMachine.nextTimeoutDelayMs(baseTimeMs) ?: return
        timeoutJob = scope.launch {
            delay(delayMs)
            val tickNow = baseTimeMs + delayMs
            val actions = synchronized(stateLock) {
                val res = pttStateMachine.onTick(nowMs = tickNow)
                scheduleNextTimeoutLocked(tickNow)
                res
            }
            handlePttActions(actions)
        }
    }

    private fun handlePttActions(actions: List<PttAction>) {
        if (actions.isNotEmpty()) log("ptt: ${actions.joinToString { it::class.simpleName ?: "?" }} input=$activeInput")
        for (action in actions) {
            when (action) {
                PttAction.StopSpeech -> {
                    speechOutput.stop()
                }
                PttAction.AdjustVolumeDown -> {
                    // A short press on the glasses must never change the phone's volume.
                    if (activeInput == InputDevice.PHONE) volumeAdjuster.adjustVolumeDown()
                }
                PttAction.StartListening -> {
                    startListeningFlow()
                }
                is PttAction.StopListeningAndSubmit -> {
                    stopListeningAndExecuteCommand()
                }
                PttAction.HushStopEverything -> {
                    hushEverything()
                    // The hush must not cancel the held-triple-press SOS timer armed by the same press.
                    synchronized(stateLock) { scheduleNextTimeoutLocked(lastPttEventMs) }
                }
                PttAction.TriggerSos -> {
                    if (assistantHandler != null) {
                        val snapshot = snapshotProvider()
                        launchAssistant(AssistantInvocation("sos", null, snapshot, isSensitiveScreen = false))
                    }
                }
            }
        }
    }

    private fun startListeningFlow() {
        speechOutput.playEarcon(Earcon.LISTENING_START)
        speechOutput.onMicOpened()
        captureInUse = if (activeInput == InputDevice.GLASSES) glassesAudioCapture ?: audioCapture else audioCapture
        val started = captureInUse.startCapture(AudioCaptureConfig())
        if (!started) {
            synchronized(stateLock) {
                timeoutJob?.cancel()
                timeoutJob = null
                pttStateMachine.reset()
            }
            speechOutput.onMicClosed()
            speechOutput.playEarcon(Earcon.ERROR)
            speechOutput.speak(onMissingMicPermissionSpeech, priority = SpeechPriority.SYSTEM)
        }
    }

    private fun stopListeningAndExecuteCommand() {
        speechOutput.playEarcon(Earcon.LISTENING_STOP)
        activeVoiceCommandJob?.cancel()
        activeVoiceCommandJob = scope.launch {
            val audio = try {
                captureInUse.stopCapture()
            } finally {
                speechOutput.onMicClosed()
            }

            processAudio(audio)
        }
    }

    /** A finished recording from a test harness: the same path as releasing push-to-talk. */
    fun submitRecordedAudio(pcm: ByteArray) {
        if (isPinSilence) return
        activeVoiceCommandJob?.cancel()
        activeVoiceCommandJob = scope.launch { processAudio(ai.glimpse.intent.AudioSource(pcm)) }
    }

    /**
     * An utterance captured after the wake word (phone or glasses). It takes exactly the same
     * path as a push-to-talk release: transcription, pending question, reflexes, assistant.
     */
    fun submitWakeUtterance(pcm: ByteArray, wakePhrase: String = "Hey Glimpse") {
        speechOutput.onMicClosed()
        speechOutput.playEarcon(Earcon.LISTENING_STOP)
        if (isPinSilence) return
        activeVoiceCommandJob?.cancel()
        activeVoiceCommandJob = scope.launch { processAudio(ai.glimpse.intent.AudioSource(pcm), wakePhrase = wakePhrase) }
    }

    /** The wake word was heard: same cue and TalkBack ducking as holding the button. */
    fun onWakeWordHeard(): Boolean {
        log("wake: heard (busy=$isBusyForWakeWord)")
        if (isPinSilence || audioCapture.isCapturing || glassesAudioCapture?.isCapturing == true) return false
        // Still working on the last request: a second wake would talk over its answer.
        if (activeVoiceCommandJob?.isActive == true) return false
        if (speechOutput.isSpeaking) speechOutput.stop()
        speechOutput.playEarcon(Earcon.LISTENING_START)
        speechOutput.onMicOpened()
        return true
    }

    /** Wake word heard but nothing followed. */
    fun onWakeUtteranceTimeout() {
        speechOutput.onMicClosed()
        speechOutput.playEarcon(Earcon.LISTENING_STOP)
    }

    /** True while Glimpse itself is using the mic or speaking: the wake word listener pauses. */
    val isBusyForWakeWord: Boolean
        get() = isPinSilence || speechOutput.isSpeaking || audioCapture.isCapturing || glassesAudioCapture?.isCapturing == true ||
            activeVoiceCommandJob?.isActive == true

    private suspend fun processAudio(audio: ai.glimpse.intent.AudioSource, wakePhrase: String? = null) {
        log("capture: ${audio.pcm16MonoBytes.size / 32} ms, peak ${peakDbfs(audio.pcm16MonoBytes)} dBFS")
        if (audio.pcm16MonoBytes.isEmpty()) {
            return
        }

        speechOutput.playEarcon(Earcon.WORKING)
        val snapshot = snapshotProvider()
        val privacy = PrivacyGuard.evaluate(
            packageName = snapshot?.packageName,
            root = snapshot?.rootNode,
            isFlagSecure = snapshot?.isFlagSecure ?: false,
            windowTitle = snapshot?.windowTitle,
        )

        val intentCtx = IntentContext(
            appName = snapshot?.appDisplayName ?: snapshot?.packageName,
            appType = if (privacy.isSensitive) AppType.BANKING else AppType.OTHER,
            languages = listOf("en", "hi"),
            sensitivity = if (privacy.isSensitive) ScreenSensitivity.BANKING else ScreenSensitivity.NORMAL,
        )

        val routed = try {
            providerRouterFactory().transcribeWithMetrics(audio, intentCtx)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            log("speech: failed (${failure.message})")
            speechOutput.playEarcon(Earcon.ERROR)
            speechOutput.speak("Didn't catch that.", priority = SpeechPriority.SYSTEM)
            runCatching {
                auditLogger.logVoiceCommand(
                    command = "transcription_error",
                    provider = null,
                    latencyMs = 0L,
                    packageName = snapshot?.packageName,
                )
            }
            return
        }

        val result = if (wakePhrase != null) routed.result.copy(cleanText = stripWakePhrase(routed.result.cleanText, wakePhrase)) else routed.result
        if (result.cleanText.isBlank()) { speechOutput.playEarcon(Earcon.LISTENING_STOP); return }
        log("speech: provider=${result.provider} latencyMs=${result.latencyMs} attempts=${routed.attempts.size} heard=\"${result.cleanText}\"")
        handleRecognized(result, snapshot, privacy)
    }

    /**
     * Text typed or dictated into the app's "Ask Glimpse" box (for example with the Wispr Flow
     * app's keyboard bubble). Takes the same path as speech after transcription: a pending
     * question gets it as its answer, reflexes run, then the assistant with all its gates.
     */
    fun submitTypedRequest(text: String, source: String = "typed") {
        val clean = text.trim()
        if (clean.isEmpty() || isPinSilence) return
        activeVoiceCommandJob?.cancel()
        activeVoiceCommandJob = scope.launch {
            speechOutput.playEarcon(Earcon.WORKING)
            val snapshot = snapshotProvider()
            val privacy = PrivacyGuard.evaluate(
                packageName = snapshot?.packageName,
                root = snapshot?.rootNode,
                isFlagSecure = snapshot?.isFlagSecure ?: false,
                windowTitle = snapshot?.windowTitle,
            )
            log("typed: source=$source text=\"$clean\"")
            handleRecognized(
                ai.glimpse.intent.IntentResult(cleanText = clean, provider = ai.glimpse.intent.IntentProviderId.ON_DEVICE, rawText = clean),
                snapshot,
                privacy,
            )
        }
    }

    private suspend fun handleRecognized(
        result: ai.glimpse.intent.IntentResult,
        snapshot: CurrentScreenSnapshot?,
        privacy: ai.glimpse.screensight.ScreenPrivacyVerdict,
    ) {
        // A question is waiting ("Say confirm order"): this utterance is its answer.
        val waiting = synchronized(stateLock) { pendingReply?.takeIf { it.isActive } }
        if (waiting != null) {
            waiting.complete(result.cleanText)
            return
        }

        // Preserve a direct stop/repeat command before consulting learned corrections.
        val originalCommand = result.speechReadback?.heard?.let(commandRouter::route)
        val command = when (originalCommand) {
            VoiceCommand.Stop, VoiceCommand.Repeat, VoiceCommand.ReadSpeechProfile -> originalCommand
            else -> commandRouter.route(result.cleanText)
        }
        if (command is VoiceCommand.Unsupported && assistantHandler != null) {
            launchAssistant(AssistantInvocation(result.cleanText, result.speechReadback, snapshot, privacy.isSensitive))
            runCatching {
                auditLogger.logVoiceCommand(
                    command = "assistant",
                    provider = result.provider.name.lowercase(),
                    latencyMs = result.latencyMs,
                    packageName = snapshot?.packageName,
                    isSensitiveScreen = privacy.isSensitive,
                )
            }
            return
        }
        executeVoiceCommand(
            command = command,
            providerName = result.provider.name.lowercase(),
            latencyMs = result.latencyMs,
            snapshot = snapshot,
            isSensitiveScreen = privacy.isSensitive,
            readback = result.speechReadback?.render(),
        )
    }

    private suspend fun executeVoiceCommand(
        command: VoiceCommand,
        providerName: String,
        latencyMs: Long,
        snapshot: CurrentScreenSnapshot?,
        isSensitiveScreen: Boolean,
        readback: String?,
    ) {
        when (command) {
            VoiceCommand.Stop -> {
                // One-gesture take-back: "stop" also halts an errand or compose in progress.
                cancelAssistant()
                ai.glimpse.a11y.look.LookCoordinator.stopLive()
                speechOutput.stop()
                auditLogger.logVoiceCommand(
                    command = "stop",
                    provider = providerName,
                    latencyMs = latencyMs,
                    packageName = snapshot?.packageName,
                )
            }
            VoiceCommand.Repeat -> {
                if (!speechOutput.repeatLast()) {
                    speechOutput.speak("Nothing to repeat yet.", priority = SpeechPriority.SYSTEM)
                }
                auditLogger.logVoiceCommand(
                    command = "repeat",
                    provider = providerName,
                    latencyMs = latencyMs,
                    packageName = snapshot?.packageName,
                )
            }
            VoiceCommand.WhatsOnScreen -> {
                val summary = screenSummaryEngine.summarize(
                    ScreenSummaryInput(
                        packageName = snapshot?.packageName.orEmpty(),
                        appVersionCode = snapshot?.appVersionCode ?: 0L,
                        rootNode = snapshot?.rootNode,
                        isFlagSecure = snapshot?.isFlagSecure ?: false,
                        windowTitle = snapshot?.windowTitle,
                        appDisplayName = snapshot?.appDisplayName,
                    ),
                )
                speechOutput.speak(listOfNotNull(readback, summary.spokenSummary).joinToString(" "), priority = SpeechPriority.ANSWER)
                auditLogger.logScreenSummary(
                    packageName = snapshot?.packageName.orEmpty(),
                    screenshotSent = summary.screenshotSent,
                    blockedByPrivacy = summary.privacyVerdict.isSensitive,
                )
                auditLogger.logVoiceCommand(
                    command = "whats_on_screen",
                    provider = providerName,
                    latencyMs = latencyMs,
                    packageName = snapshot?.packageName,
                )
            }
            VoiceCommand.ReadSpeechProfile -> {
                val reply = if (isSensitiveScreen || readback != null) {
                    "Open Speak your way in Settings to review your saved words."
                } else {
                    val terms = speechProfileTerms()
                    when {
                        terms.isEmpty() -> "Your speech profile has no saved words."
                        terms.size > 15 -> "First saved words: ${terms.take(15).joinToString(", ")}. Open Settings for the full list."
                        else -> "Saved words: ${terms.joinToString(", ")}."
                    }
                }
                speechOutput.speak(reply, priority = SpeechPriority.ANSWER)
            }
            is VoiceCommand.WhereIs -> {
                val findResult = nodeFinder.find(
                    NodeFindInput(
                        query = command.targetQuery,
                        packageName = snapshot?.packageName.orEmpty(),
                        appVersionCode = snapshot?.appVersionCode ?: 0L,
                        rootNode = snapshot?.rootNode,
                        screenWidth = snapshot?.screenWidth ?: 0,
                        screenHeight = snapshot?.screenHeight ?: 0,
                        focusedPathIndexes = snapshot?.focusedPathIndexes,
                        isFlagSecure = snapshot?.isFlagSecure ?: false,
                        windowTitle = snapshot?.windowTitle,
                    ),
                )
                speechOutput.speak(listOfNotNull(readback, findResult.spokenReply).joinToString(" "), priority = SpeechPriority.ANSWER)
                auditLogger.logVoiceCommand(
                    command = "where_is",
                    provider = providerName,
                    latencyMs = latencyMs,
                    packageName = snapshot?.packageName,
                    targetQuery = command.targetQuery.takeIf { readback == null },
                    isSensitiveScreen = isSensitiveScreen,
                )
            }
            is VoiceCommand.OpenApp, is VoiceCommand.Tap, is VoiceCommand.Scroll,
            VoiceCommand.GoBack, VoiceCommand.GoHome, VoiceCommand.RecentApps, VoiceCommand.ReadNotifications -> {
                val reply = phoneNavigator?.invoke(command, snapshot, isSensitiveScreen) ?: "I can't control the phone from here."
                log("phone: ${command::class.simpleName}")
                speechOutput.speak(listOfNotNull(readback, reply).joinToString(" "), priority = SpeechPriority.ANSWER)
                runCatching {
                    auditLogger.logVoiceCommand(
                        command = "phone_${command::class.simpleName?.lowercase()}",
                        provider = providerName,
                        latencyMs = latencyMs,
                        packageName = snapshot?.packageName,
                        isSensitiveScreen = isSensitiveScreen,
                    )
                }
            }
            is VoiceCommand.Unsupported -> {
                speechOutput.speak(listOfNotNull(readback, command.spokenReply).joinToString(" "), priority = SpeechPriority.ANSWER)
                auditLogger.logVoiceCommand(
                    command = "unsupported",
                    provider = providerName,
                    latencyMs = latencyMs,
                    packageName = snapshot?.packageName,
                    targetQuery = command.rawUtterance.takeIf { readback == null },
                    isSensitiveScreen = isSensitiveScreen,
                )
            }
        }
    }

    private fun hushEverything() {
        ai.glimpse.a11y.look.LookCoordinator.stopLive()
        synchronized(stateLock) {
            timeoutJob?.cancel()
            timeoutJob = null
        }
        activeVoiceCommandJob?.cancel()
        activeVoiceCommandJob = null
        cancelAssistant()
        focusHealer.onFocusCleared()
        cancelAllCapture()
        speechOutput.onMicClosed()
        speechOutput.stop()
        speechOutput.playEarcon(Earcon.LISTENING_STOP)
    }

    private fun peakDbfs(pcm: ByteArray): Int {
        var peak = 1
        var i = 0
        while (i + 1 < pcm.size) {
            val v = kotlin.math.abs(((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toInt())
            if (v > peak) peak = v
            i += 2
        }
        return (20 * kotlin.math.log10(peak / 32768.0)).toInt()
    }

    companion object {
        /**
         * The recording after a wake word can still hold its tail ("Hey Gleams, what time is it").
         * Strips leading words that sound like the wake phrase (same first two letters, or a
         * greeting standing in for "hey"), and nothing else.
         */
        fun stripWakePhrase(text: String, wakePhrase: String): String {
            val phrase = wakePhrase.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
            val words = text.trim().split(Regex("\\s+"))
            val greetings = setOf("hey", "hi", "hay", "he", "a", "ok", "okay", "hello")
            fun norm(w: String) = w.lowercase().trim { !it.isLetterOrDigit() }
            fun alike(heard: String, want: String): Boolean {
                val h = norm(heard)
                if (h.isEmpty()) return false
                if (want in greetings) return h in greetings
                return h.take(2) == want.take(2)
            }
            // The greeting is often lost at the start of the recording: "Glimpse, what time is it".
            val target = if (phrase.size > 1 && phrase[0] in greetings && norm(words.firstOrNull().orEmpty()) !in greetings) phrase.drop(1) else phrase
            var i = 0
            while (i < words.size && i < target.size && alike(words[i], target[i])) i++
            if (i == 0) return text.trim()
            if (target !== phrase) return words.drop(i).joinToString(" ").trim().trimStart(',', '.', '!', '?', ' ')
            // Only a stripped greeting on its own isn't the wake phrase ("Hi, how are you").
            if (i == 1 && phrase.size > 1 && norm(words[0]) in greetings) return text.trim()
            return words.drop(i).joinToString(" ").trim().trimStart(',', '.', '!', '?', ' ')
        }
    }
}
