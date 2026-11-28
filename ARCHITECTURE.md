# Glimpse Architecture

> **Sprint 2+ (Do, See, Trust, and the assistant)** is described in [§4](#4-sprint-2-do-see-trust-and-the-assistant) below. Sections 1–3 describe the Sprint 1 foundations, which are unchanged. Feature-by-feature status is in [docs/FEATURES.md](docs/FEATURES.md).

## Sprint 1A Foundations & Sprint 1B Screen Sight

Glimpse is a voice-first Android assistant for blind and low-vision users (`ai.glimpse`, `minSdk 30`, `compileSdk`/`targetSdk 36`). Sprint 1A established the pure-Kotlin core engines (`policy`, `audit`, `intent`, `llm`, `common`) and encrypted storage. Sprint 1B adds pure-Kotlin voice & Screen Sight engines (`:core:voice`, `:core:screensight`), the Android verified accessibility service module (`:android:a11y`), and onboarding/PTT escape-hatch UI in `:app`.

---

## 1. Module Graph and Dependency Direction

```text
                        ┌──────────────┐
                        │     :app     │  Compose UI (Onboarding, Settings, Status) + Keystore + App wiring
                        └──────┬───────┘
                               │
                               ▼
                        ┌──────────────┐
                        │ :android:a11y│  GlimpseAccessibilityService, AudioRecord, AudioTrack, TTS focus, Bitmap crop
                        └──────┬───────┘
       ┌──────────────┬────────┴────────┬──────────────┬──────────────┐
       ▼              ▼                 ▼              ▼              ▼
┌─────────────┐ ┌───────────┐    ┌────────────┐ ┌───────────┐ ┌────────────┐
│:core:screens│ │:core:voice│    │:core:intent│ │:core:audit│ │:core:policy│
│    ight     │ │           │    │            │ │           │ │            │
└──────┬──────┘ └─────┬─────┘    └─────┬──────┘ └─────┬─────┘ └─────┬──────┘
       │              │                │              │             │
       ├──────────────┴────────────────┼──────────────┴─────────────┘
       │                               ▼
       │                        ┌────────────┐
       └───────────────────────►│ :core:llm  │
                                └─────┬──────┘
                                      ▼
                               ┌──────────────┐
                               │ :core:common │
                               └──────────────┘
```

### Rules
- **Pure JVM `:core:*` modules:** `:core:common`, `:core:policy`, `:core:audit`, `:core:intent`, `:core:llm`, `:core:voice`, and `:core:screensight` contain **zero Android framework dependencies**. They compile against JVM bytecode (`jvmTarget = 17`) and run fast JUnit 5 tests without an emulator.
- **Dependency direction:**
  - `:core:common` — zero dependencies. Hosts shared utilities such as `IndianCurrencyFormatter`.
  - `:core:policy` — depends only on `:core:common`. Single source of truth for `Intent`, `TaskSpec`, `ActionTier`, `PolicyContext`, `PolicyDecision`, `PolicyReasonCode`, `PolicyEngine`, `ReadbackTemplate`, and `SpokenCopy` (deterministic EN/HI T1 readback).
  - `:core:audit` — depends only on `:core:common` (independent of `:core:policy`). Defines `AuditEntry`, `AuditKind` (including `SCREEN_SIGHT` and `VOICE_COMMAND`), `AuditHasher`, `AuditLog`, `AuditStorage`, `FileAuditStorage`, and `AuditCipher`.
  - `:core:llm` — zero internal module dependencies. Defines `ModelConfig`, `LlmClient`, `LlmRequest`/`LlmResponse`/`LlmPart`, `GeminiRestClient`, and `FakeLlmClient`.
  - `:core:intent` — depends on `:core:llm` and `:core:policy`. Defines `IntentInputProvider`, `ContextRedactor`, `WisprFlowProvider`, `GeminiCleanupProvider`, `OnDeviceSpeechProvider`, `ProviderRouter` (with `forShortVoiceCommands()` preferring `ON_DEVICE` first), `CommandRouter` (EN/HI/Hinglish PTT reflexes), and `TaskCompiler`.
  - `:core:voice` — depends on `:core:intent`. Pure-Kotlin `PushToTalkStateMachine` (short press volume replay, ≥400 ms long press listen, triple-press hush, barge-in, 60 s cap), `AudioCapture` interface (`AudioCaptureConfig` 16 kHz mono PCM16), `EarconCatalogue` (pure-Kotlin PCM16 tone synthesis), and `CoordinatedSpeechOutput` (single channel, `HAZARD > SYSTEM > ANSWER` priority queue, `TRANSIENT_MAY_DUCK` vs `TRANSIENT_EXCLUSIVE` audio focus).
  - `:core:screensight` — depends on `:core:common`, `:core:llm`, `:core:audit`, and `:core:voice`. Defines `ScreenNode` / `ScreenNodeDetector` (TalkBack-mirroring unlabelled-control heuristics), `ScreenCropper`, `LabelCache` (`InMemoryLabelCache`, `FileLabelCache` keyed by `packageName + appVersionCode + viewId/structuralFingerprint`), `PrivacyGuard` (blocks screenshots on banking/UPI/OTP/`FLAG_SECURE` & redacts digits/UPI IDs), `ScreenLabeler` (Gemini Flash-Lite JSON schema), `FocusHealer` (cache fast-path + debounced inference), `ScreenSummaryEngine` (≤3 sentences), `NodeFinder` (region + clock-face + swipe delta), and `ScreenSightAuditLogger`.
  - `:android:a11y` — Android library module (`minSdk 30`) providing `GlimpseAccessibilityService` (`android:isAccessibilityTool="true"`), `glimpse_accessibility_service.xml`, `GlimpseServiceController`, `AccessibilityNodeMapper`, `ScreenBitmapCropper` (`AccessibilityService.takeScreenshot`), `AndroidAudioCapture` (`AudioRecord` + `AcousticEchoCanceler`), `AndroidEarconPlayer` (`AudioTrack`), `AndroidSpeechOutput` (`TextToSpeech` + `AudioManager`), `AndroidVolumeAdjuster`, and `AccessibilityPreferences`.
  - `:app` — depends on `:android:a11y` and `:core:*`. Provides `GlimpseApplication` (`GlimpseA11yDependenciesProvider`), `KeystoreAesGcmCipher`, `ApiKeyStore`, `AndroidOnDeviceSpeechRecognizer`, and accessible Compose screens (`OnboardingScreen`, `SettingsScreen` with PTT escape hatch, `AboutStatusScreen`, `GlimpseTheme`).

---

## 2. End-to-End Pipelines & Trust Boundaries

### 2.1 Push-to-Talk & Voice Command Flow
```text
KEYCODE_VOLUME_DOWN ─► AccessibilityPreferences.isPttEnabled?
   ├─ false (escape hatch) ──► return false (native Android volume)
   └─ true ──► PushToTalkStateMachine (fake-clock pure Kotlin)
                  ├─ short press (<400ms, idle) ──► AudioManager.adjustSuggestedStreamVolume(ADJUST_LOWER)
                  ├─ press while speaking ───────► SpeechOutput.stop() (instant barge-in)
                  ├─ triple press (<800ms) ──────► hushEverything() (stop speech & cancel capture)
                  └─ hold ≥400ms (max 60s) ──────► LISTENING_START earcon
                                                      ─► TRANSIENT_EXCLUSIVE focus (silences TalkBack/TTS)
                                                      ─► AndroidAudioCapture (16kHz mono PCM16 + AEC)
                                                      ─► release ─► TRANSIENT_EXCLUSIVE abandoned
                                                      ─► ProviderRouter.forShortVoiceCommands()
                                                      ─► CommandRouter (Stop / Repeat / WhatsOnScreen / WhereIs / "That's coming soon.")
                                                      ─► AuditLog (VOICE_COMMAND; never logs raw audio)
```

### 2.1a Wake word (the second way in) and the voice

```text
WakeWordService (foreground, mic type) ─► AudioRecord 16 kHz + AEC
   ├─ paused while: Glimpse speaks · button mic open · PIN silence · another app holds the mic
   └─ TemplateWakeWordDetector (MFCC + DTW vs 3 enrolled templates, on device, nothing uploaded)
         └─ heard ─► controller.onWakeWordHeard() (same earcon + TalkBack ducking as the button)
                     ─► UtteranceEndpointer (0.9 s trailing silence, 4 s no-speech timeout, 12 s cap)
                     ─► controller.submitWakeUtterance(pcm) ─► processAudio() — the exact push-to-talk path

ProviderRouter: Wispr Flow ─► Gemini cleanup ─► on-device       (Wispr Flow at the core)
GeminiEndpoint: VertexEndpoint (service-account JWT → OAuth token, location global; rejects any non-gemini-* model)
                or ApiKeyEndpoint
SpeechOutput:   remote sink (glasses) ─► CloudVoice (Gemini TTS "Sulafat" | ElevenLabs, 6 s timeout, LRU cache)
                ─► device TTS fallback
```

On the glasses, `GlassesWakeLoop` runs the same detector. Connected, it sends `LinkMessage.WakeUtterance` (PCM payload) and the phone runs `submitWakeUtterance`. On their own, `StandaloneBrain.submitWakeUtterance` runs it.

### 2.2 Screen Sight & Privacy Boundary
```text
AccessibilityEvent (TYPE_VIEW_ACCESSIBILITY_FOCUSED / TYPE_WINDOW_STATE_CHANGED)
        │
        ▼  AccessibilityNodeMapper (read-only; NEVER calls ACTION_ACCESSIBILITY_FOCUS)
        │
        ▼  PrivacyGuard.evaluate(package, root, isFlagSecure)
        │    ├─ Sensitive (Banking/UPI/OTP/Password/FLAG_SECURE):
        │    │     NEVER calls takeScreenshot(); redacts digits & UPI IDs in text summaries
        │    └─ Normal screen:
        │          1) Cache hit in LabelCache (packageName + versionCode + ID/fingerprint)? ─► speak immediately
        │          2) Cache miss ─► 250ms debounce ─► verify still focused ─► crop ±24px clamped
        │             ─► ScreenLabeler (Flash-Lite crop + sibling context, ≤4 words)
        │             ─► if confidence ≥ threshold: cache + earcon (SURE/PROBABLY) + speak
        │             ─► else: CANT_TELL earcon + "unlabelled button, I'm not sure what it does"
        │             ─► ScreenSightAuditLogger (SCREEN_SIGHT; never logs screenshots or full screen text)
```

---

## 3. Key Invariants & Remaining Sprint 2 Work

### Invariants Preserved
1. **Never fight TalkBack or steal focus:** Glimpse never sets touch exploration flags, never calls `performAction(ACTION_ACCESSIBILITY_FOCUS)`, ducks TalkBack (`TRANSIENT_MAY_DUCK`) only while speaking, and requests `TRANSIENT_EXCLUSIVE` while the mic is open so screen-reader speech is never transcribed.
2. **Sensitive screen isolation:** Banking, UPI, OTP, password fields, and `FLAG_SECURE` windows never trigger `takeScreenshot` or upload frames to any LLM; UPI IDs, card/account numbers, OTPs, and PINs are redacted before prompts or spoken fallback.
3. **Audit privacy & integrity:** Every `SCREEN_SIGHT` and `VOICE_COMMAND` entry flows through the SHA-256 hash-chained `AuditLog` encrypted with `KeystoreAesGcmCipher`, without storing screenshots, raw audio, or full screen text.
4. **Deterministic policy & integer paise (Sprint 1A):** Preserved untouched in `:core:policy` (plus deterministic EN/HI T1 readback via `SpokenCopy`) and verified by `AgentFixturesConformanceTest`.

### Remaining Stubs / Future Sprints
- **General agentic TaskCompiler execution from PTT:** Non-reflex utterances routed through `CommandRouter` currently reply `"That's coming soon."`; connecting `TaskCompiler` -> `PolicyEngine` -> MCP / on-phone skill packs (Swiggy/Zepto/BBPS, M1/M2/M4/M5/M6) is scheduled for Sprint 2+.
- **Headset / BLE clicker triggers & SOS SMS:** PRD §5.1 headset button and held triple-press SOS location clip are deferred to future sprints.
- **Crowd label sharing:** `LabelCache` is strictly local on-device (`FileLabelCache`); opt-in anonymized crowd sharing is Phase 1.1.

---

## 4. Sprint 2+: Do, See, Trust, and the assistant

Seven new pure-JVM modules (no Android dependencies, JUnit 5) and an Android integration layer in `:android:a11y`.

```text
                         :app ── SafetySettings (trusted contacts, medicines, switches)
                           │
                     :android:a11y ── controller (reply routing, PIN silence, SOS) · AccessibilityUiDriver
                           │          LookActivity (Camera2) · LookPipeline · AndroidAssistantPorts · AssistantFactory
                           ▼
                    :core:assistant ── AssistantGrammar · GlimpseAssistant · AssistantPorts
         ┌──────────┬──────┴─────┬────────────┬──────────┬────────────┐
         ▼          ▼            ▼            ▼          ▼            ▼
   :core:agent  :core:money  :core:compose  :core:perception  :core:assist  :core:metering
   (Do, Trust)  (UPI, notes, (compose-      (See: router,     (SOS, help,   (entitlements,
                 change,      anywhere)      confidence,       life-log,     cost meter,
                 statements)                 readers, Live)    companions)   WITC)
         │          │            │                │                │
         └──────────┴────────────┴── :core:policy · :core:audit · :core:screensight · :core:llm · :core:common
```

| Module | Depends on | Owns |
|---|---|---|
| `:core:agent` | policy, audit, screensight, llm, common | `ActionRouter`, `ToolAllowlist`, `McpClient`, `McpOrderExecutor`, skill packs + `SkillPackRunner` + `UiDriver`, `OnPhoneExecutor`, `CartScreenParser`, `CartChecker`, `FinePrintShield`, `ConfirmationGate`/`ConfirmationToken`, `SpendLedger`, `BbpsBillPayExecutor`, `ErrandRunner`, `UndoJournal`, `PreferenceLearner`, Phase 2 agents |
| `:core:money` | policy, screensight, common | `UpiGuardian`, `UpiQrParser`, `PspConfirmationParser`, `CurrencyVerifier`/`CurrencyCountingSession`, `ChangeVerifier`, `StatementDigest` |
| `:core:compose` | policy, common | `ComposeRouter`, `ComposeSession`, `DraftSummarizer`, `ContactRegisterLearner` |
| `:core:perception` | llm, common | `PerceptionRouter` (PRD §8.2 table), `ConfidenceScorer`, `AnswerShaper` + `SafetyLanguageGuard`, `ExpiryFinder`, `MedicineMatcher`, `FramingAssistant`, `PhotoCoach`, `Watcher`, `SevenSegmentReader`, `TableNavigator`, `ImageTriage`, `ThermalGovernor`, `HazardLab`, `LiveSessionManager`, `SceneDescriber`, `RedactionPlanner`, `ColorNamer` |
| `:core:assist` | perception, policy, common | `SosController`, `HumanFallback`, `LifeLogParser`/`LifeLog`, `SpotMemory`, `DeliveryAnnouncer`, `ConsentFaceRegistry`, `ObjectMemory`, `WardrobeMemory`, `ProximityDwellDetector`, `SlideNarrator`, `AmbientCompanion` |
| `:core:metering` | common | `Entitlements` (safety features never gated), `CostMeter`, `WitcTracker`/`GuardrailReport` |
| `:core:assistant` | all of the above | `AssistantGrammar`, `GlimpseAssistant`, `AssistantPorts` |
| `:core:common` (additions) | none | `PhoneticSpeller`, `TextNormalizer`, `ClockFace`, `ConfidenceLevel` |

### 4.1 Voice flow after Sprint 2

```text
PTT release ─► ProviderRouter (unchanged) ─► transcript
   ├─ a question is pending (awaitReply)? ──► complete it with the transcript (never routed as a command)
   ├─ CommandRouter reflex (stop/repeat/what's on screen/where is) ──► Sprint 1B behaviour; "stop" also cancels the assistant
   └─ otherwise ──► assistantHandler ──► GlimpseAssistant.handle(utterance, heard, ScreenContext, AndroidAssistantPorts)
Triple-press ─► hush: cancels the assistant job, any pending question, and PIN silence
Held triple-press (≥1.5 s) ─► PttAction.TriggerSos ─► assistant "sos" (3 s spoken cancel window) ─► SosController
```

### 4.2 The errand pipeline: why the LLM can't spend money

`ErrandRunner.run` is ordered so that each gate reads only deterministic or live-screen data:

1. `PolicyEngine` PLAN phase (T4 refused; unknown intents refused).
2. At most two clarifying questions (`ClarificationPlanner`, `SpecRefiner`).
3. `ActionRouter`: official API/MCP → on-phone skill pack → (Phase 2) cloud browser → human. A user-locked provider is never silently swapped.
4. The executor builds the cart. `ErrandExecutor` cannot pay without a token.
5. `FinePrintShield` removes pre-ticked tips and add-ons, then the checkout is **re-read**.
6. `CartChecker` compares the live cart with the TaskSpec. Unreadable items block the order.
7. `PolicyEngine` PAYMENT phase with the **live** total and merchant, today's ledger and the caps.
8. `ReadbackTemplate` (fixed wording) is read from the live checkout, with mismatches spoken first.
9. `ConfirmationGate`: "confirm" (T2), or confirm + 5 s + "yes, proceed" (T3). Negations cancel; a bare "yes" never counts. It mints a `ConfirmationToken` bound to amount, merchant and age.
10. Re-read. If the total or merchant changed, abort.
11. `submitPayment(token)`: the executor re-checks the token against the live screen, presses pay, and hands off. Glimpse says who is asking for the PIN and enters PIN silence.
12. Receipt → `SpendLedger` (persisted) → audit `RECEIPT`. If there's no receipt, the outcome is `Unconfirmed` and the spend still counts toward caps.

### 4.3 Perception hard lines (enforced in code)

- **Currency:** on device only. Until the note model ships, LOOK refuses rather than ask a cloud model.
- **Absence claims, "safe to cross" and dosage advice** are stripped by `SafetyLanguageGuard` from every model answer. Dosage questions get a fixed refusal.
- **Text answers** (expiry, medicine) are computed deterministically from a transcript. A cloud transcript alone is at most "probably".
- **Faces** are pixelated on device (`android.media.FaceDetector`) before any upload, unless the question is about people.
- **Thermal steps** are always announced. Hazard cues are earcons only, lab-enrolled only, and never "clear".

### 4.4 Platform boundary (`AssistantPorts`)

Android implements `say`, `ask` (via `controller.awaitReply`), PIN silence, UPI intents, LOOK (Camera2 → `LookPipeline`), typing and pressing send (`AccessibilityUiDriver`), links, location, and the route environment (installed apps, skill packs that support the installed version, connected APIs). Live view and watchers return an honest "not in this build yet" until their transport and models exist.

---

## 5. AI glasses (Magic Leap 2 test rig)

The phone stays the brain; glasses are eyes, ears, mouth and buttons. Setup is in [docs/glasses/GLASSES-SETUP.md](docs/glasses/GLASSES-SETUP.md), and verified platform facts are in [docs/glasses/ML2-PLATFORM-NOTES.md](docs/glasses/ML2-PLATFORM-NOTES.md).

```text
:glasses:ml2 (Android 10+, minSdk 29) ── AndroidGlassesHardware, GlassesClientService, GlassesActivity
        │   depends only on
        ▼
:core:devices (pure JVM) ── TriggerKey/CameraMount/Capabilities · LinkMessage + EnvelopeCodec
        │                   LinkCrypto + SessionCipher · PhoneLinkServer / GlassesLinkClient
        │                   GlassesSession (phone side) · GlassesAgent + GlassesConnector (glasses side)
        ▲
:android:a11y/glasses ── GlassesHub (server, NSD, pairing, watchers) · GlassesAudioCapture · GlassesSpeechSink
                         PhoneTtsSynthesizer · AndroidPairingStore · MlKitTokenReader
```

### 5.1 Link security
- **Pairing:** ephemeral ECDH P-256, then a transcript hash, then a **6-digit comparison code spoken on both devices** (numeric comparison, as in Bluetooth). The pairing window opens only when the user asks (2 min). Keys are stored only after **both** sides confirm, with a MAC over the transcript.
- **Resume:** mutual HMAC proofs with the stored long-term key, plus fresh nonces.
- **Traffic:** AES-256-GCM, per-direction keys from HKDF, and 64-bit counters as nonces. Replayed, reordered or tampered frames close the link.

### 5.2 Voice flow with glasses
`GlassesSession.triggers` feeds `GlimpseServiceController.onGlassesTrigger`. SPEAK uses the **same** `PushToTalkStateMachine` as volume-down, so hold, triple-press hush and held-triple SOS behave identically. When the glasses opened the mic, capture goes through `GlassesAudioCapture`, and a short glasses press never changes the phone volume. LOOK tap invokes the assistant with "look"; a double-tap within 400 ms gives "live view".

### 5.3 Output and PIN silence
`AndroidSpeechOutput.setRemoteSink` routes every utterance and earcon to the glasses while connected. Completion comes back as `SpeakDone`, so the coordinator's priority and barge-in logic is unchanged. Barge-in happens on the glasses before the network, and interrupted utterances are still reported done. `setPinSilence` notifies `pinSilenceListener`, so the glasses stop output, streams and captures (`GlassesAgent` enforces this locally).

### 5.4 Eyes
LOOK prefers the glasses camera (`GlassesHub.captureStill`) and falls back to the phone camera. Frames reach the phone first, so `LookPipeline` blurs faces before any upload. Watchers stream 2 fps from the glasses, run ML Kit OCR on the phone, and need 3 matching frames; heat pauses them, and they never use the cloud.

### 5.5 Standalone mode (glasses without the phone)

```text
glasses buttons ─► GlassesRuntime.onKey ─┬─ phone connected ──► GlassesAgent ──► phone (sections 5.2–5.4)
                                         └─ phone away + provisioned ──► StandaloneBrain (:core:standalone)
                                                ├─ PushToTalkStateMachine (same grammar as the phone)
                                                ├─ ProviderRouter: WisprFlowProvider → GeminiCleanupProvider(GeminiAudioTranscriber)
                                                ├─ CoordinatedSpeechOutput: Gemini voice (CloudVoice) → glasses TTS → earcon + display
                                                └─ GlimpseAssistant (same code as the phone) with:
                                                     errands = null, deferToPhone = DeferredQueue,
                                                     ports = glasses camera + LookPipeline (:android:vision) + on-device OCR watchers
```

- **Provisioning is opt-in.** `StandaloneProfile` (keys, contacts, medicines, SOS relay) travels only over the paired AES-GCM link, and only when the phone's "work on their own" switch is on. It is stored with an Android Keystore key on the glasses. `StandaloneProfile.DISABLED` wipes it.
- **Money never runs on the glasses.** `AssistantDeps.errands = null`, so every errand or payment ends in `deferToPhone`. Hand-back (`DeferredRequest` → `GlassesHub.handBack`) asks the user first and then runs the normal phone pipeline, with policy, read-back, confirm and PIN.
- **The same code answers in both modes:** the assistant, perception, money checks and `LookPipeline` are shared; only the ports differ.
- **Lost and regained range are both spoken.** Reconnecting hushes the standalone brain so nothing is left half-asked.
