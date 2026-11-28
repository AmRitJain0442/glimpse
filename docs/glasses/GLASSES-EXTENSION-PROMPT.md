# Prompt: extend Glimpse to AI glasses (test device: Magic Leap 2)

You are extending **Glimpse**, a voice-first Android assistant for blind and low-vision people, so it works through **AI glasses**. The test device is a **Magic Leap 2 (ML2)**. The design must not be ML2-specific: Meta Ray-Ban, Android XR glasses and cheap clip cameras must be able to plug into the same abstractions later (PRD §6.2: "smart glasses … as a camera source behind an abstraction").

This is an **additional feature**. Everything that works today must keep working on a phone with no glasses connected.

---

## 1. Read these first (do not skip)

- `docs/PRD.md`: the product, principles (§4), router table (§8.2), trust model (§9). These are non-negotiable.
- `ARCHITECTURE.md` §4: module graph, voice flow, errand pipeline, perception hard lines.
- `docs/FEATURES.md`: what is built, tested, blocked or engine-only.
- Code you will touch or depend on:
  - `core/assistant/GlimpseAssistant.kt`: `AssistantPorts` is the platform boundary.
  - `android/a11y/GlimpseServiceController.kt`: push-to-talk, `awaitReply`, PIN silence, SOS.
  - `core/voice/PushToTalkStateMachine.kt`: the trigger grammar (hold, short press, triple-press, held triple-press).
  - `android/a11y/look/LookActivity.kt` and `LookPipeline.kt`: current phone-camera LOOK.
  - `core/perception/*`: `FramingAssistant`, `Watcher`, `LiveSessionManager`, `PerceptionRouter`, `SafetyLanguageGuard`, `ThermalGovernor`.
  - `core/assist/Companions.kt`: `SpotMemory` (clock-face guidance needs a heading).

Run `./gradlew test assembleDebug` before you change anything, and record the baseline. Today it is 418 tests and 0 failures. It must still pass at every milestone.

---

## 2. The architecture decision (already made: follow it)

**The phone stays the brain. The glasses are eyes, ears, a mouth and buttons.**

```
┌──────────── Magic Leap 2 (glasses client) ────────────┐        ┌──────────── Phone (existing Glimpse) ────────────┐
│ controller buttons → trigger events                    │        │ GlassesHub (new)                                 │
│ mic → PCM 16 kHz mono stream (only while held)         │  LAN   │   ├─ TriggerSource  → PushToTalkStateMachine     │
│ RGB camera → JPEG stills / low-fps frames on request   │ ◄────► │   ├─ AudioCapture   → ProviderRouter (IntentInput)│
│ head pose → heading for clock-face directions          │  TLS   │   ├─ FrameSource    → LookPipeline / watchers    │
│ speaker ← earcons + speech audio                        │        │   └─ AudioOutput    ← CoordinatedSpeechOutput     │
│ thermal / battery / connection state → phone           │        │ GlimpseAssistant, ErrandRunner, policy, audit... │
└─────────────────────────────────────────────────────────┘        └──────────────────────────────────────────────────┘
```

Why:
- Errands (Zepto, WhatsApp, BBPS, UPI) need the phone's apps, accounts and the user's **own UPI PIN on the phone's native pad**. The glasses never touch money.
- All safety gates (policy engine, confirmation token, PIN silence, audit) already live on the phone. Don't duplicate them.
- The same split works for Ray-Ban and Android XR, where the phone is also the host.

**Standalone mode** (glasses, no phone reachable) is a reduced fallback only. It covers offline reflexes, the connection status announcement, and "your phone is disconnected" guidance. Errands and payments are **never** available standalone.

---

## 3. Non-negotiables (any violation is a bug)

1. **No money moves from the glasses.** Every spend still goes: fixed read-back from the phone's live screen → spoken "confirm" → `ConfirmationToken` → the user's PIN on the phone. The confirm phrase may be spoken into the glasses mic. The PIN never is.
2. **PIN silence propagates.** When the phone enters PIN silence, the glasses play nothing and capture nothing until it ends.
3. **No continuous cloud video.** Frames go to the phone only on request (LOOK), at low fps for an armed watcher (processed on device), or sparse-frame for time-boxed Live (≤2 min). Nothing is ever retained after the request (PRD §8.2, §11).
4. **Bystander privacy.** Faces are blurred on device before any upload unless the question is about people. Never identify strangers: `ConsentFaceRegistry` only. Play a distinct "camera" earcon every time a frame is captured.
5. **Answer first, in 12 words or fewer, with graded confidence**: `AnswerShaper`, `SafetyLanguageGuard`. Never assert absence, never say "safe to cross", never give dosage.
6. **Always interruptible.** Any glasses button press during speech is barge-in. A triple-press is hush. A held triple-press is SOS, which still sends from the **phone** (SMS and location live there).
7. **Degradation is never silent.** Lost connection, low glasses battery, thermal throttling, camera unavailable: each one is spoken once, briefly.
8. **Hazard detection stays lab-only** (PRD D4). Glasses make "no beep means clear" more tempting. Do not enable `HazardLab` by default.
9. **The phone path is unchanged** when no glasses are paired. Same behaviour, and all existing tests green.
10. **Never fight TalkBack on the phone.** Audio routed to the glasses must still respect the phone's ducking and focus rules.
11. No new heavy dependencies without a written reason in the PR. No secrets committed. Work on a feature branch off `AviralUpdates`.

---

## 4. Milestones

Do them in order. Each one ends green (`./gradlew test assembleDebug`) with a short note in the PR description.

### G0: ML2 platform spike (verify before you build)

Write `docs/glasses/ML2-PLATFORM-NOTES.md`, citing the official Magic Leap 2 developer documentation for every row. **Do not rely on memory for any of these.** Treat every "believed" below as unverified:

| Question | Why it matters | Believed (verify) |
|---|---|---|
| Android/AOSP version and API level of ML2 OS | Glimpse core is `minSdk 30` (phone); the glasses client may need a lower `minSdk` | AOSP-based, around Android 10 (API 29) |
| Google Play Services present? | `SpeechRecognizer`, unbundled ML Kit and Play policies may be unavailable | Believed absent |
| Can a plain Kotlin Android app use the RGB camera via **Camera2**, or only via ML's native camera API (MLCamera / NDK)? | Decides the capture implementation | Unknown |
| Microphone capture from a normal app (`AudioRecord`), sample rates, AEC availability | Push-to-talk audio | Unknown |
| Audio output: speaker routing, and whether a TTS engine with **Hindi** exists on device | Who synthesizes speech | Unknown |
| Controller input as Android `KeyEvent`s / `MotionEvent`s (bumper, trigger, menu, touchpad, home) | The trigger grammar | Unknown |
| Head pose / heading API usable from an Android app (OpenXR or ML perception) | Real clock-face directions | Exists via ML SDK/OpenXR; access path unknown |
| Running a headless foreground service, start-on-boot, survives the display sleeping | The client must work without looking at UI | Unknown |
| Wi-Fi/Bluetooth: LAN reachability to a phone (including the phone's hotspot), mDNS/NSD | Pairing and transport | Wi-Fi + Bluetooth present |
| Thermal and battery status APIs | Feeds `ThermalGovernor` and battery announcements | Unknown |
| Sideloading and debugging workflow (adb, ML Hub) | Dev loop | Unknown |
| Platform support status and end-of-life dates | Risk for the test device | Unknown |

End G0 with a recommendation for each capability: **Camera2 vs native**, **glasses TTS vs phone-synthesized audio streamed to the glasses**, **bundled ML Kit vs none** for on-device OCR. Raise anything that blocks the plan before continuing.

### G1: Device abstractions (pure Kotlin, no behaviour change)

Create a new pure-JVM module `:core:devices` (same Gradle template as the other `core/*` modules, JUnit 5):

```kotlin
// Where input, eyes and voice come from. The phone is just one implementation.
interface TriggerSource { val id: String; val events: Flow<TriggerEvent> }        // Down/Up with timestamps
sealed interface TriggerEvent { data class Down(val atMs: Long, val key: TriggerKey); data class Up(...) }
enum class TriggerKey { SPEAK, LOOK, HUSH }                                         // logical, not physical

interface FrameSource {                                                             // camera
    val id: String; val mount: CameraMount                                         // PHONE_HANDHELD, HEAD_MOUNTED, CHEST
    suspend fun captureStill(): CapturedFrame?                                      // JPEG + quality + optional head pose
    fun frames(fps: Int): Flow<CapturedFrame>                                       // watchers / Live; must stop on cancel
}
interface AudioEndpoint { val id: String; fun capture(): AudioCapture; fun output(): AudioOutputRoute }
interface HeadingSource { fun headingDegrees(): Double? }                           // null = unknown (never guess)

class DeviceRegistry { /* active trigger sources, preferred FrameSource, audio route; emits DeviceEvent (connected, lost, battery, thermal) */ }
```

- Refactor the phone to implement these: volume key, `LookActivity`, `AndroidAudioCapture`, `AndroidSpeechOutput`. The **phone remains the default** for everything.
- `PushToTalkStateMachine` consumes `TriggerEvent`s from any source. Keep its tests and add multi-source tests. A glasses press must never double-fire with a phone press.
- `FramingAssistant` / `PhotoCoach` gain a `CameraMount`: the same geometry gives "Move the phone left" for `PHONE_HANDHELD` and "Turn your head left" / "Look down a little" for `HEAD_MOUNTED`. Add tests for both phrasings.
- `SpotMemory.guidance` already accepts a nullable heading. Feed it from `HeadingSource`.

### G2: Glasses link protocol and phone-side `GlassesHub`

New Android library module `:android:glasses-link` (phone side), with the protocol types and codec in `:core:devices`:

- **Transport:** LAN, phone ↔ glasses. Recommended: TLS 1.3 over TCP, or a WebSocket, with length-prefixed frames. JSON control messages plus binary payloads (PCM chunks, JPEG). Justify your choice in the PR.
- **Pairing, usable by a blind user:**
  1. The user says "pair my glasses" on the phone.
  2. The phone speaks a 6-digit code.
  3. The user presses the glasses bumper to confirm.
  4. The code is entered on the glasses side by voice, or by a sighted helper on first setup.
  5. The pairing secret is stored with the existing Keystore cipher on the phone and in app-private storage on the glasses.

  Unpaired peers are rejected. No QR-only flows.
- **Discovery:** NSD/mDNS on the LAN, plus a remembered last address. Must work when the glasses join the phone's own hotspot.
- **Messages (version every one):**
  - `Hello{deviceModel, capabilities}`
  - `Trigger{key, down|up, atMs}`
  - `AudioChunk{seq, pcm}`
  - `AudioEnd`
  - `CaptureRequest{reason, fps?}` / `Frame{jpeg, quality, headPose?}`
  - `Speak{text, lang, priority}` or `PlayPcm{…}` (per the G0 decision) / `Earcon{id}` / `StopOutput`
  - `PinSilence{on}`
  - `Status{battery, thermal, cameraAvailable}`
  - `Heartbeat`
- **Latency budgets** (instrument and log them):
  - trigger→mic open on glasses: < 80 ms
  - frame request→JPEG on phone: < 400 ms on LAN
  - LOOK first words: < 1.5 s
  - barge-in stop: < 150 ms
- **`GlassesHub`** registers the glasses as a `TriggerSource`, `FrameSource` (`HEAD_MOUNTED`), `AudioEndpoint` and `HeadingSource` in `DeviceRegistry` while connected. Reconnect with backoff. On loss, say once: "Glasses disconnected. Using your phone." On return: "Glasses connected."
- **Tests:** codec round-trips, version mismatch, a fake transport driving full PTT → transcript → assistant reply → `Speak` back to the glasses, a PIN-silence broadcast, a disconnect mid-LOOK, and replay or unpaired-peer rejection.

### G3: The ML2 glasses client app

New application module `:glasses:ml2`, depending only on `:core:devices` (and `:core:voice` for earcons if useful). **Do not** pull the assistant, agent or money modules onto the glasses.

- A **foreground service**, started on boot or app launch, works with the display off or ignored. A blind user must never need to see or tap UI.
- The visual UI is a single high-contrast status screen for sighted helpers and developers: connection, battery, last error. Its text is also spoken on request.
- **Controller mapping** (confirm button names in G0; never intercept the system/home button):

  | Gesture | Action |
  |---|---|
  | Hold bumper | SPEAK (push-to-talk; mic streams only while held) |
  | Tap trigger | LOOK (one still) |
  | Double-tap trigger | Live view (time-boxed, sparse) |
  | Any press while speaking | Barge-in |
  | Triple-press bumper | Hush |
  | Hold the third press | SOS (sent by the phone) |
- Captures audio/frames per the G0 decision (Camera2 or native) and plays earcons and speech locally.
- Reports thermal, battery and camera status. Steps the frame rate down when hot, and the phone's `ThermalGovernor` announces it.
- **Standalone fallback:** if the phone is unreachable, a SPEAK or LOOK press gets an earcon plus "Your phone isn't connected. Check Wi-Fi." It never fakes an answer.
- **Build:** set `minSdk` / `targetSdk` from G0 (likely below the phone's 30). Verify that the pure-JVM core modules it uses run on that API level (java.time, Base64, coroutines).

### G4: Feature wiring through the glasses

On the phone, choose the source by `DeviceRegistry` preference: glasses when connected, else the phone.

| Feature | Change | Acceptance |
|---|---|---|
| SPEAK / compose / errands | Glasses trigger + mic feed the existing PTT path. Replies ("confirm order") work from the glasses mic. | E1 to E8 from `DEVICE-TEST-PLAN.md` pass with the phone in a pocket |
| LOOK (expiry, medicine, read this, scene) | `AndroidAssistantPorts.look` asks the active `FrameSource`. `LookPipeline` unchanged, including face blur on the phone **before** upload. | "Is the curd expired?" while holding the pack, no aiming: first words < 1.5 s |
| Framing guidance | Head-mounted phrasing ("Look down a little") | Unit tests + device check |
| Watchers ("tell me when bus 534 comes") | `frames(fps≈2)` from the glasses, on-device OCR only (bundled ML Kit if G0 allows; otherwise keep the honest "not in this build" reply). Silent until 3 matching frames. | Never fires on 534A. Zero cloud calls (verify with a network inspector). |
| Mark this spot / go to spot | `HeadingSource` from head pose, so real clock-face directions | "Building gate: 40 metres, at 2 o'clock" |
| Live view | `LiveSessionManager` with frames from the glasses. Implement the transport only if G0 confirms a Gemini Live path; else keep the honest reply. | Session cap and quota enforced |
| Screen-share narrator / photo coach | Head-mounted frame source | Speaks only on change |
| UPI guardian, Screen Sight | Unchanged (phone screen), but speech is routed to the glasses | Banking screens still never leave the phone |
| SOS | Glasses held triple-press → phone `SosController` | E11 passes with the phone pocketed |

### G5: Low-vision visual aids on the ML2 display (optional, behind a flag)

Only after G1 to G4 are green. ML2 has a see-through display, which can help **low-vision** users (part of the beachhead):
- a magnifier panel
- high-contrast and edge-enhanced view of what the camera sees
- large-text overlay of the last answer

Default off. Respect a "reduce motion" setting. Never cover the centre of vision while the user is walking (head-motion check). Treat it as a separate PR.

### G6: Tests, docs, eval

- Unit tests for every new class. Keep the pure-Kotlin parts in `:core:devices` so they run without an emulator.
- Add **section F (Glasses)** to `docs/DEVICE-TEST-PLAN.md`, marking release blockers with ⚠️. Cover at least:
  - pairing by a blind tester
  - PTT from the glasses
  - LOOK with no aiming
  - barge-in
  - PIN silence on the glasses during a phone PIN entry
  - disconnect mid-errand: "Nothing was ordered", never a double submit
  - SOS from the glasses
  - 30 minutes of wear: heat and battery
  - camera earcon on every capture
- Add glasses rows to `docs/FEATURES.md` with honest statuses, and add a §5 to `ARCHITECTURE.md` (device abstractions, protocol, sequence diagrams for SPEAK and LOOK).
- Record measured latencies against the budgets in G2.

---

## 5. Definition of done

- `./gradlew test assembleDebug` is green for all modules, including `:glasses:ml2`. Existing behaviour is unchanged with no glasses paired.
- On a real ML2 + Android phone, a tester with the phone in a pocket can, via the glasses only:
  1. reorder groceries up to the PIN handoff and confirm by voice;
  2. reply to a WhatsApp message with the stop window;
  3. ask "is this expired?" while holding a pack;
  4. get help, and trigger SOS.
- Every non-negotiable in §3 has at least one test or device-plan check pointing at it.
- `ML2-PLATFORM-NOTES.md` lists every assumption with a citation, and every item that is still unverified.

## 6. How to work

- Small PRs, one milestone each, on branches off `AviralUpdates`.
- Prefer pure Kotlin plus fakes for logic. Keep Android and ML2 code thin.
- When a platform fact is uncertain, stop and verify it in the official docs or on the device. Don't guess.
- If a non-negotiable conflicts with a requested behaviour, keep the non-negotiable and explain the conflict in the PR.
- End each milestone with a short report: what was built, what was tested, what is still unverified on device.
