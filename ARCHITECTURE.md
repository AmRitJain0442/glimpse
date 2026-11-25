# Glimpse Architecture (Sprint 1A Foundations & Sprint 1B Screen Sight)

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
