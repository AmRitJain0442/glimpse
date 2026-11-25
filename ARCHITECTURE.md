# Glimpse Architecture (Sprint 1A Foundations & Sprint 1B Integration Points)

Glimpse is a voice-first Android assistant for blind and low-vision users (`ai.glimpse`, `minSdk 30`, `compileSdk`/`targetSdk 36`). Sprint 1A establishes the pure-Kotlin core engines, encrypted on-device storage, LLM/voice provider abstractions, and an accessible Compose shell.

---

## 1. Module Graph and Dependency Direction

```text
                    ┌───────────┐
                    │   :app    │  Android + Jetpack Compose + Android Keystore + SpeechRecognizer
                    └─────┬─────┘
        ┌───────────┬─────┴─────┬───────────┐
        ▼           ▼           ▼           ▼
  ┌───────────┐ ┌──────────┐ ┌───────────┐ ┌───────────┐
  │:core:intent│ │:core:audit│ │:core:policy│ │ :core:llm │
  └─────┬─────┘ └──────────┘ └───────────┘ └───────────┘
        │                         ▲               ▲
        └─────────────────────────┴───────────────┘
```

### Rules
- **Pure JVM `:core:*` modules:** `:core:common`, `:core:policy`, `:core:audit`, `:core:intent`, and `:core:llm` contain **zero Android framework dependencies**. They compile against JVM bytecode (`jvmTarget = 17`) and run fast JUnit 5 tests without an emulator.
- **Dependency direction:**
  - `:core:common` — zero dependencies. Hosts small shared utilities such as `IndianCurrencyFormatter` so `:core:audit` and `:core:policy` remain independent of each other.
  - `:core:policy` — depends only on `:core:common`. Single source of truth for `Intent`, `TaskSpec`, `ActionTier`, `PolicyContext`, `PolicyDecision`, `PolicyReasonCode`, `PolicyEngine`, and `ReadbackTemplate`.
  - `:core:audit` — depends only on `:core:common` (independent of `:core:policy`). Defines `AuditEntry`, `AuditHasher`, `AuditLog`, `AuditStorage`, `FileAuditStorage`, and the `AuditCipher` interface.
  - `:core:llm` — zero internal module dependencies. Defines `ModelConfig`, `LlmClient`, `LlmRequest`/`LlmResponse`/`LlmPart`, `GeminiRestClient`, and `FakeLlmClient`.
  - `:core:intent` — depends on `:core:llm` and `:core:policy`. Defines `IntentInputProvider`, `ContextRedactor`, `WisprFlowProvider`, `GeminiCleanupProvider`, `OnDeviceSpeechProvider`, `ProviderRouter`, and `TaskCompiler`.
  - `:app` — depends on all four `:core:*` modules and provides Android platform implementations:
    - `KeystoreAesGcmCipher` (implements `AuditCipher` via `AndroidKeyStore` AES-256-GCM)
    - `ApiKeyStore` (encrypted DataStore persistence for Gemini and optional Wispr Flow keys)
    - `AndroidOnDeviceSpeechRecognizer` (implements `OnDeviceSpeechRecognizer` via Android `SpeechRecognizer`)
    - Accessible Compose UI shell (`MainActivity`, `SettingsScreen`, `AboutStatusScreen`, `GlimpseTheme`)

---

## 2. End-to-End Pipeline & Trust Boundaries

```text
Mic / AudioSource + IntentContext
        │
        ▼  ContextRedactor.redact(ctx) — strips screenshots, textboxes,
        │  conversation history, and user IDs on BANKING/UPI/OTP/PAYMENT screens
        ▼
ProviderRouter (WISPR_FLOW [blocked on sensitive screens] ─► GEMINI_CLEANUP ─► ON_DEVICE)
        │  Cleaned Hinglish/English/Hindi text + latency/attempt metrics
        ▼
TaskCompiler (GeminiRestClient + strict JSON schema + PreferenceMemory)
        │  Produces TaskSpec (forces tier = null; rejects malformed JSON / negative paise)
        ▼
PolicyEngine.evaluate(spec, context)   ◄── Deterministic (never trusts LLM tier)
        │  Requires EvaluationPhase.PLAN (cart prep) or EvaluationPhase.PAYMENT (live screen/API amountPaise & merchant).
        │  PLAN decisions must NEVER be reused to authorize payment; executor must re-evaluate with PAYMENT.
        │
        ├─► T4 / Unknown intent / Inbound payee (T2/T3) / Cap exceeded / PAYMENT amount_unknown ──► PolicyDecision.Refuse
        ├─► T0 ─────────────────────────────────────────► PolicyDecision.Allow
        ├─► T1 ─────────────────────────────────────────► PolicyDecision.RequireReadback (undo window)
        ├─► T2 ─────────────────────────────────────────► PolicyDecision.RequireConfirmation
        └─► T3 (incl. cap raises) ──────────────────────► PolicyDecision.RequireConfirmation (5s cooling + 2nd phrase)
        │
        ▼
AuditLog (SHA-256 hash chain + per-line AuditCipher via KeystoreAesGcmCipher -> FileAuditStorage)
```

### Key Invariants
1. **Integer paise everywhere:** All currency values (`Paise`) use `Long` integer paise; formatting (`ReadbackTemplate` and `AuditLog.speakable`) uses Indian `XX,XX,XXX` digit grouping.
2. **Tier spoofing & two-phase money protection:** `TaskCompiler` clears any `tier` field emitted by the LLM (`null`), and `PolicyEngine.computeTier` derives `ActionTier` solely from the closed `Intent` registry, payment fields, and `PolicyContext`. Every evaluation requires `EvaluationPhase.PLAN` or `EvaluationPhase.PAYMENT`; `PLAN` decisions cannot authorize payment, and `PAYMENT` fails closed (`amount_unknown`) whenever `amountPaise` is absent. Spending caps are always evaluated against live `context.amountPaise` and `context.merchant`, never against the LLM's `capPaise` ceiling (which is enforced additionally as `over_user_ceiling`).
3. **Key material never touches disk unencrypted or logs:** `ApiKeyStore` encrypts keys using `KeystoreAesGcmCipher` (custom `AES/GCM/NoPadding` with randomized 12-byte IVs backed by `AndroidKeyStore`, avoiding deprecated `security-crypto`) before writing to Jetpack DataStore.
4. **Tamper-evident auditability:** `AuditLog.verify()` validates sequence numbers (`0..N-1`), genesis linkage, `prevHash` continuity, and SHA-256 digests over canonical JSON fields, detecting edits, insertions, deletions, and reorderings.

---

## 3. Sprint 1B Integration Plug-In Points

Sprint 1B adds live accessibility control, hardware push-to-talk, TalkBack audio coordination, and Screen Sight on top of the Sprint 1A contracts without changing core module boundaries:

1. **AccessibilityService (`isAccessibilityTool="true"`):**
   - Declare a service in `:app`'s `AndroidManifest.xml` with `android:isAccessibilityTool="true"` and `canRetrieveWindowContent="true"` + `flagRequestFilterKeyEvents`.
   - Read live `AccessibilityNodeInfo` hierarchies first to build `IntentContext` (`appName`, `appType`, focused `TextboxContents`, and `ScreenSensitivity` classification when banking/UPI/OTP packages or `PASSWORD`/`PIN` fields appear).
   - Extract verified UPI payee names directly from the payment app's confirmation window into `PolicyContext.payeeSource` (never trusting QR `pn` parameters or inbound SMS/WhatsApp text).

2. **Volume-Key Push-to-Talk (PTT) & Panic Gesture:**
   - Intercept `KeyEvent.KEYCODE_VOLUME_DOWN` in `AccessibilityService.onKeyEvent` (hold = SPEAK, tap = LOOK, triple-press = SOS/hush), passing raw captured PCM audio into `ProviderRouter.transcribeWithMetrics(audio, ctx)`.
   - Keep an explicit UI escape hatch in `SettingsScreen` so hardware volume buttons still work normally when PTT is toggled off.

3. **TalkBack Ducking & Acoustic Echo Cancellation:**
   - Before starting `AudioRecord` or `AndroidOnDeviceSpeechRecognizer`, duck active TalkBack / TTS audio (`AudioManager.requestAudioFocus` with `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` and `AcousticEchoCanceler`) and route all Glimpse status updates through polite TalkBack announcements (`LiveRegionMode.Polite` / `AccessibilityEvent`) so Glimpse never speaks over TalkBack or captures screen-reader speech as user dictation.

4. **Screen Sight & Read-Back Checker (`GeminiRestClient` + `LlmPart.Image`):**
   - When `AccessibilityNodeInfo` contains unlabelled controls (`contentDescription == null && text == null`), capture via `AccessibilityService.takeScreenshot()` (reason why `minSdk` is `30`), crop only the unlabelled control bounds (never capturing `BANKING`/`UPI`/`OTP` screens), encode via `LlmPart.Image.fromBytes("image/jpeg", bytes)`, and query `GeminiRestClient` with `ModelConfig.flashLite` (escalating to `ModelConfig.flash` when needed).
   - Before final checkout confirmation, feed live screen-scraped totals/items/fees into `ReadbackTemplate.render(...)` and log each `TASK_SPEC`, `POLICY_DECISION`, `CONFIRMATION`, `ACTION`, and `RECEIPT` through `AuditLog.append(...)`.
