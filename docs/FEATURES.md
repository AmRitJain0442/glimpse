# Glimpse feature traceability (PRD v1.0 → code)

Every feature in the PRD, where it lives, and how finished it is. Read the status column literally.

| Status | Meaning |
|---|---|
| ✅ **Tested** | Pure-Kotlin engine with unit tests, and wired into the voice flow where a flow exists |
| 📱 **Device** | Android code written and compiling; not yet exercised on a real phone ([device test plan](DEVICE-TEST-PLAN.md)) |
| 🔑 **Blocked** | Engine done; needs credentials, a partner API or an on-device model we don't have yet |
| 🧩 **Engine only** | Logic and tests exist; nothing on Android calls it yet |
| ⏳ **Not built** | Not started |

Most rows carry two statuses: the engine, then the Android side.

## How a request flows

```
hold volume-down ─► IntentInput (Sprint 1) ─► CommandRouter reflexes (stop, repeat, what's on screen, where is)
                                         └─► GlimpseAssistant  (:core:assistant)
                                               ├─ AssistantGrammar: SOS · help · undo · look · watch · spots · life-log · change · UPI check · dosage refusal
                                               ├─ ComposeRouter → ComposeSession (compose-anywhere)
                                               └─ TaskCompiler → ErrandRunner (:core:agent)
                                                    policy PLAN → ≤2 questions → ActionRouter → executor builds cart
                                                    → Fine Print → CartChecker → policy PAYMENT (live total)
                                                    → fixed read-back → "confirm" (token) → re-read → pay → user's PIN
```

Your next push-to-talk after a question ("Say confirm order") answers that question. It is never routed as a new command. Saying "stop", or triple-pressing, takes back control at any point.

## MVP (PRD §6.1)

| # | Feature | Where | Status |
|---|---|---|---|
| M1 | Grocery reorder: router (API > on-phone > human, user lock honoured) | `core/agent/ActionRouter.kt` | ✅ |
| M1 | Swiggy Instamart via official MCP (JSON-RPC over Streamable HTTP, SSE) | `core/agent/mcp/McpClient.kt`, `executors/McpOrderExecutor.kt` | ✅ client · 🔑 OAuth and tool names to pin against `tools/list` |
| M1 | Zepto / Blinkit on-phone agent: versioned skill packs, slot filling, LLM recovery (labels only, never in the pay flow) | `core/agent/skillpack/*`, `android/a11y/assistant/AccessibilityUiDriver.kt` | ✅ runner · 📱 selectors are drafts (`verified = false`) until the week-2 tree audit |
| M1 | Live cart parser, separate cart checker, preference memory, ≤2 clarifying questions | `core/agent/checkout/*`, `ErrandSupport.kt` | ✅ (preferences in memory, not yet persisted) |
| M1 | 0 unconfirmed spends: pay needs a `ConfirmationToken` bound to amount and merchant; total re-read after confirm | `core/agent/trust/ConfirmationGate.kt`, `ErrandRunner.kt` | ✅ |
| M2 | Bill pay via BBPS with "BSES, ₹1,840, due 3 Dec, 12% higher than usual" | `core/agent/bbps/BillPay.kt` | ✅ engine + sandbox aggregator · 🔑 Razorpay/Setu BBPS credentials |
| M3 | Screen Sight / button healer | `core/screensight` (Sprint 1B) | ✅ · 📱 |
| M4 | UPI pre-pay guardian: PSP-verified name, never QR `pn`, inbound payees refused, amount mismatch | `core/money/UpiGuardian.kt`; voice: "check this payment" | ✅ · 📱. Not yet run automatically on the PSP screen during an errand |
| M4 | Offline currency counter, two-frame + both-faces agreement, total counts only sure notes | `core/money/CurrencyCounter.kt` | ✅ engine · 🔑 on-device note model. LOOK refuses currency rather than ask the cloud |
| M5 | Compose-anywhere: routing read-back, summary, "read exactly", "spell it", 3 s stop window, T3 for boss/HR | `core/compose/*`, `GlimpseAssistant.compose` | ✅ · 📱 send-button ids for WhatsApp and Gmail |
| M5 | Per-contact register | `core/compose/ContactRegister.kt` | 🧩 learner built; not fed from message history yet |
| M6 | Push-to-look: Camera2 capture, faces blurred on device before upload | `android/a11y/look/LookActivity.kt`, `LookPipeline.kt` | 📱 |
| M6 | Phone Live View: 30 s, narrates only when the visible objects change ("I may see a shelf near the middle; a television on the right"), never over Glimpse's own speech | `LookActivity.kt`, `AndroidAssistantPorts.startLive`, `CameraGrounding.kt` | ✅ · 📱 verified end to end on the emulator with Gemini 3.5 Flash-Lite on Vertex (~3 s per frame). Optional LocateAnything research server (`services/locate_anything`), untested against the real model |
| M6 | Walk mode ("walk mode to Saraswati Temple", "navigate with the camera to …"): walking directions and Live View on one screen. The camera preview with detection boxes, "What I see", and the route panel (destination, last direction, distance left); up to 5 min within the Live View quota; "stop walk mode" ends both | `LookActivity.kt` (`LiveMode.WALK`), `WalkingNavigator.panel`, `GlimpseAssistant.walkMode` | ✅ · 📱 run on a Galaxy A36 (route + detections) |
| M6 | Read mode ("read mode", "read everything in front of me", "sab padho"): the camera stays open, the text in view is shown on screen and read aloud ("It probably says…"), again only when the text changes; up to 2 min within the Live View quota | `LookActivity.kt` (`LiveMode.READ`), `LookPipeline.liveText`, `AndroidAssistantPorts.startReadMode` | ✅ · 📱 run on a Galaxy A36 (printed menu) |
| M6 | "Is there a wallet in front of me?": positive sightings with left/middle/right; "I couldn't verify…" otherwise, never "there's no…" | `CameraGrounding.target`, `LookPipeline.describeScene` | ✅ · 📱 emulator |
| M6 | Menus: "what's on the menu", "how much is the masala dosa": on-device OCR rows (dish + price rejoined), Latin and Devanagari readings cross-checked so a misread ₹ is not spoken as a different price (a heuristic; unconfirmable numbers become "price unclear"); Gemini only picks lines | `OcrRows.kt`, `CameraGrounding.readMenu`, `MlKitTokenReader.kt` | ✅ · 📱 emulator with a printed-menu image |
| M6 | Medicine match (strength mismatch flagged, spelled names, never dosage) and expiry finder (parsed dates only) | `core/perception/MedicineMatcher.kt`, `ExpiryFinder.kt`, `AnswerShaper.kt` | ✅ · 📱 text transcribed by Gemini until on-device OCR ships, so at most "probably" |
| M6 | Framing assistant ("move left, tilt up", auto-capture) | `core/perception/FramingAssistant.kt` | 🧩 needs a live detector feed |
| M7 | Human fallback: WhatsApp to a trusted contact with context and the AI's guess | `core/assist/Safety.kt` | ✅ · 📱 user taps video call; sensitive screens withheld |
| M8 | Policy engine, audit log, IntentInput | Sprint 1A | ✅ |
| M8 | Per-user cost meter, free/Plus/sponsored entitlements (safety never gated), WITC + guardrails | `core/metering/Metering.kt` | ✅ · in memory, no dashboard UI yet |

## Hands-free start, Gemini and the voice

| Feature | Where | Status |
|---|---|---|
| Two ways to start, like Siri: **hold volume-down** or **say the wake word** ("Hey Glimpse" by default, any phrase) | `core/voice/wake/*`, `android/a11y/wake/WakeWordAndroid.kt` | ✅ detector and endpointer (tested) · 📱 needs your voice to teach it |
| Wake word is learned on the phone from 3 recordings of your voice (MFCC + DTW templates). No audio leaves the phone until after the wake word | `WakeWordEnrollment`, `TemplateWakeWordDetector` | ✅ |
| After the wake word, Glimpse records until you stop talking (0.9 s silence; 4 s with no speech cancels) and runs the same flow as push-to-talk | `UtteranceEndpointer`, `GlimpseServiceController.submitWakeUtterance` | ✅ · 📱 |
| Wake listening pauses while Glimpse speaks, while the button mic is open, during PIN silence, and when another app takes the mic | `WakeWordService.listenLoop` | 📱 |
| Speech loop: **Wispr Flow first**, Gemini cleanup next, on-device speech last | `GlimpseApplication` (`ProviderRouterConfig`) | ✅ · 🔑 Wispr key |
| **Gemini only** through Vertex AI with a service-account key file (or an API key). Only `gemini-*` models can be called; anything else is refused in code | `core/llm/GeminiEndpoint.kt` (`VertexEndpoint`) | ✅ JWT signing tested offline · 🔑 needs a key that isn't revoked |
| Models (verified live on Vertex AI, 27 Nov 2026): `gemini-3.5-flash-lite` (fast, minimal thinking), `gemini-3.5-flash`, `gemini-2.5-flash-tts` (voice). Speech-to-text without Wispr Flow is Gemini listening to the audio itself | `core/llm/ModelConfig.kt`, `GlimpseApplication` | ✅ |
| Natural voice: Gemini TTS (default **Sulafat**, warm; 6 voices to choose from), optional **ElevenLabs** voice with your own key, phone voice as the fallback. Adjustable speed (default 1.25×) | `GeminiSpeechSynthesizer.kt`, `CloudVoice.kt`, `CloudVoicePlayer.kt`, `AndroidSpeechOutput.kt` | ✅ · 📱 · 🔑 |
| If the cloud voice takes more than 6 s or fails, the phone's own voice speaks instead; never silent | `AndroidSpeechOutput.TtsHolder` | ✅ · 📱 |
| Wake word on the glasses, connected (speech goes to the phone) and on their own (standalone brain) | `glasses/ml2/GlassesWakeWord.kt`, `LinkMessage.WakeUtterance`, `StandaloneBrain.submitWakeUtterance` | ✅ link and brain (tested) · 📱 on ML2 |

## Getting around by voice

| Feature | Where | Status |
|---|---|---|
| Phone navigation: "open WhatsApp" / "WhatsApp kholo", "tap Checkout", "scroll down", "go back", "go home", "recent apps" (English, Hinglish, Hindi) | `core/intent/CommandRouter.kt`, `android/a11y/phone/PhoneNavigator.kt` | ✅ parsing and matching (tested) · 📱 device run pending |
| Voice taps never press Pay, Send, Place order, Delete, PIN… and nothing is pressed on banking/UPI/password screens | `core/screensight/TapGuard.kt` | ✅ |
| "Read my notifications": recent notifications by app, no AI involved; one-time codes and banking/UPI content never read aloud | `core/screensight/PhoneNavigationSupport.kt` (`NotificationReader`) | ✅ · 📱 |
| Walking navigation from a spoken place: "navigate to India Gate", "nearest chemist ka rasta batao", "इंडिया गेट ले चलो" | `core/assist/navigation/*`, `android/a11y/nav/WalkingNavigator.kt` | ✅ engine (tested) · 📱 device run pending |
| Turn-by-turn in clock-face or compass terms, each turn announced ~80 m, ~25 m and "now"; off-route re-routing; arrival; "how far", "where am I", "stop navigation", "open it in Google Maps" | `RouteGuide`, `WalkingNavigator` | ✅ · 📱 |
| Map data from OpenStreetMap (Nominatim places, OSRM foot routes): only the destination and coordinates are sent, with a generic app User-Agent. The Gemini credential is never used for maps | `OsmNavigationClient.kt` | ✅ |
| Always says it's a guide, not a replacement for the cane, and never says when it's safe to cross | `RouteGuide.start` | ✅ |

## Interaction, trust and safety (PRD §4, §5, §9)

| Feature | Where | Status |
|---|---|---|
| Held triple-press SOS: location by SMS, never silent on failure, 3 s spoken cancel | `core/voice/PushToTalkStateMachine.kt`, `core/assist/Safety.kt`, `AndroidSosChannels.kt` | ✅ · 📱 · the 10 s audio/photo clip is not recorded yet |
| PIN silence: "PhonePe is asking for your PIN", then nothing spoken or watched | `GlimpseServiceController.setPinSilence` | ✅ · 📱 |
| Undo journal: "what did I just do?", "undo" within its window | `core/agent/UndoJournal.kt` | ✅ (in memory) |
| Caps per task, day and merchant on the live total; ledger survives restarts | `trust/SpendLedger.kt`, `FileSpendStore` | ✅ |
| Prompt-injection defence: tool allowlist per intent; page text treated as data | `ActionRouter.kt` (`ToolAllowlist`), `LlmRecoveryAdvisor` | ✅ |
| Graded confidence; no absence claims, crossing verdicts or dosage advice | `core/perception/ConfidenceScorer.kt`, `AnswerShaper.kt` | ✅ |
| Resumable errands ("I lost network at checkout. Nothing was ordered.") | `ErrandRunner.resume` | ✅ |
| Distinct "agent is driving" earcon and camera shutter click | `core/voice/EarconCatalogue.kt` | ✅ |

## Phase 1.1

| Feature | Where | Status |
|---|---|---|
| ★ Pre-armed watchers (bus 534 never matches 534A; plates tolerate O/0) | `core/perception/Watchers.kt` | ✅ engine · 🔑 needs on-device OCR; the voice command says so |
| ★ WhatsApp image triage (5-word gist; payment screenshots marked "not proof") | `core/perception/ImageTriage.kt` | 🧩 |
| ★ Mark this spot (clock face with a heading, compass direction without one) | `core/assist/Companions.kt` | ✅ · 📱 no fused heading yet |
| ★ Fine Print shield v2 (tips, add-ons, trials, substitutions, surge, price vs history) | `core/agent/checkout/FinePrintShield.kt` | ✅ |
| Second quick-commerce app | Blinkit skill pack | 📱 draft |
| Phone recharge | `PHONE_RECHARGE` → BBPS executor | 🔑 |
| Ride booking + ★ ride guardian | plate watcher only | ⏳ |

## Phase 2

| Feature | Where | Status |
|---|---|---|
| ★ Glimpse Lens (page → "this page has N things you can do") | `core/agent/phase2/Assistants.kt` | 🧩 needs the cloud browser (Path C) |
| Government/form agent: per-field read-back, masked IDs, never submits | same | 🧩 |
| ★ Delivery-arrival announcer | `core/assist/Companions.kt`; notification events | ✅ · 📱 |
| ★ Customer-support negotiator (approved outcomes only) | `phase2/Assistants.kt` | 🧩 |
| ★ Bank statement digest + unknown recurring debits | `core/money/StatementDigest.kt` | ✅ engine · 🔑 Account Aggregator consent flow |
| ★ Bill autopilot and macros (prepare only; every run confirmed) | `phase2/Automations.kt` | 🧩 no scheduler on device yet |
| ★ Price watcher | `phase2/Automations.kt` | 🧩 no price feed |
| ★ Chart-to-table navigator | `core/perception/ChartTable.kt` | 🧩 |
| ★ LCD / 7-segment reader | `core/perception/SevenSegmentReader.kt` | ✅ decoder · 🔑 segment detector model |
| ★ Receipt and change verifier | `core/money/ChangeVerifier.kt` | ✅ |
| ★ Spoken life-logging (health rows, ledger) | `core/assist/LifeLog.kt` | ✅ (in memory) |
| ★ Photo-taking coach | `core/perception/FramingAssistant.kt` | 🧩 needs live face boxes |
| Hazard heads-up (lab beta, earcons only, never "clear") | `core/perception/ThermalGovernor.kt` (`HazardLab`) | 🧩 off by default |
| Thermal governor (every degradation announced) | same | 🧩 |
| Glimpse Concierge masking (sensitive screens withheld) | `phase2/Assistants.kt` | 🧩 no helper network |
| Tamil, Marathi, Bengali; self-hosted privacy tier | | ⏳ |

## AI glasses (Magic Leap 2 test rig; device-agnostic)

| Feature | Where | Status |
|---|---|---|
| Device abstraction: logical keys, camera mount, capabilities, status | `core/devices/DeviceModels.kt` | ✅ |
| Encrypted link: ECDH P-256 pairing with a spoken 6-digit comparison, HMAC resume, AES-GCM with replay protection | `core/devices/protocol/*`, `link/Link.kt` | ✅ (tested over real sockets) |
| Phone side: glasses become mic, camera, speaker and buttons; PIN silence propagated; disconnects and low battery spoken | `core/devices/GlassesSession.kt`, `android/a11y/glasses/*` | ✅ session · 📱 |
| Glasses side: local barge-in, PIN-silence enforcement, shutter cue, reconnect with backoff | `core/devices/GlassesAgent.kt` | ✅ |
| ML2 client app: Camera2, mic, TTS or phone-synthesized speech, learned buttons, NSD or typed address, starts on boot | `glasses/ml2/*` | 📱 builds; untested on ML2 |
| Look without aiming (glasses camera, faces blurred on the phone) | `AndroidAssistantPorts.look` | 📱 |
| Watchers with on-device OCR (ML Kit, Latin + Devanagari, phone side) | `GlassesHub.armWatcher` | 📱 |
| Head-mounted framing phrasing ("Turn your head left") | `core/perception/FramingAssistant.kt` | ✅ |
| Real clock-face directions from a north-referenced heading | `GlassesHub.headingDegrees` | 🔑 needs a confirmed compass on the device |
| **Standalone mode** (phone out of range): full voice assistant on the glasses | `core/standalone/StandaloneBrain.kt`, `glasses/ml2/GlassesStandalone.kt` | ✅ voice loop (tested) · 📱 on ML2 |
| Consent-gated provisioning of keys, contacts and medicines; wiped when turned off | `core/devices/protocol/StandaloneProfile.kt`, `GlassesHub.refreshProvision` | ✅ (tested over sockets) |
| Errands, payments and messages saved on the glasses and handed back to the phone (asked first; all money gates apply) | `DeferredQueue`, `AssistantDeps.deferToPhone`, `GlassesHub.handBack` | ✅ |
| Speech without Google services: Wispr Flow or Gemini audio transcription; Gemini voice first, the glasses' TTS as the fallback | `core/intent/GeminiAudioTranscriber.kt`, `core/llm/GeminiSpeechSynthesizer.kt` | ✅ · 🔑 |
| "Hey Glimpse" on the glasses (taught on the glasses; pauses while the talk button or speech is active) | `glasses/ml2/GlassesWakeWord.kt` | ✅ link and brain · 📱 on ML2 |
| Shared camera pipeline and on-device OCR for phone and glasses | `android/vision/*` | ✅ builds |
| SOS from glasses without a SIM via an HTTPS relay | `GlassesStandalone` SOS channels | 📱 needs a relay URL |
| Live view through the glasses | | ⏳ Phone Live View uses the handset camera. Glasses still support one-shot Look. |
| Low-vision visual aids on the ML2 display (G5) | | ⏳ optional, not started |

## Phase 3 and 4

| Feature | Where | Status |
|---|---|---|
| ★ Consent-first face recognition (dual consent, strangers stay "a person") | `core/assist/Companions.kt` | 🧩 needs an on-device embedding model |
| ★ Wardrobe memory and colour advice in plain names | `Companions.kt`, `core/perception/ColorNamer.kt` | ✅ queries · ⏳ no voice flow to add garments |
| ★ Object memory (opt-in, on device) | `Companions.kt` | ✅ engine · ⏳ no sightings feed |
| ★ Screen-share narrator (speaks only on slide change) | `Companions.kt` (`SlideNarrator`) | 🧩 desktop companion not built |
| ★ Door/queue finder, cooking companion | `PerceptionPresets` prompts | ⏳ |
| Gemini Live, time-boxed and sparse-frame, with honest re-billed cost | `core/perception/LiveSession.kt` | 🧩 no WebSocket transport; the voice command says so |
| Ambient companion (OTP codes never spoken) | `Companions.kt` | 🧩 |
| ★ Quiet safety mode (dwell detector) | `Companions.kt` | 🧩 BLE scanning and co-design pending |
| Wearables | see **AI glasses** above | 📱 ML2 client built |
| Workplace agent, memory graph, live audio description, SDK, global | | ⏳ |

## What still blocks a closed beta

1. **Credentials:** Swiggy MCP OAuth client and pinned tool names; BBPS sandbox, then production keys.
2. **Models:** on-device OCR with Devanagari and the note/coin classifier. These unlock currency, watchers, offline reading, and "sure" medicine answers.
3. **Device pass:** skill-pack selectors on 5 phones, Camera2 capture, PIN silence, SOS SMS, send buttons.
4. **Persistence:** preferences, journal and life-log are in memory. The spend ledger already persists.
