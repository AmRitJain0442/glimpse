<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="brand/svg/banner-dark.svg">
    <img alt="Glimpse: say it, hear it, done." src="brand/svg/banner-light.svg" width="100%">
  </picture>
</p>

<p align="center">
  <b>A voice-first assistant for people who can't see the screen.</b><br>
  Glimpse hears what you <i>mean</i>, sees what you need, and does the errand inside the apps that ignore your screen reader.<br>
  It never moves a rupee you didn't hear first.
</p>

<p align="center">
  <img alt="Status: MVP in development" src="https://img.shields.io/badge/status-MVP%20in%20development-12704A?style=flat-square">
  <img alt="Platform: Android 11+" src="https://img.shields.io/badge/android-11%2B-0B3B2D?style=flat-square&logo=android&logoColor=white">
  <img alt="Built with Kotlin and Jetpack Compose" src="https://img.shields.io/badge/kotlin-compose-0B3B2D?style=flat-square&logo=kotlin&logoColor=white">
  <img alt="Languages: English, Hindi, Hinglish" src="https://img.shields.io/badge/speaks-English%20·%20हिन्दी%20·%20Hinglish-12704A?style=flat-square">
  <img alt="Works with TalkBack" src="https://img.shields.io/badge/works%20with-TalkBack-0B3B2D?style=flat-square">
</p>

<p align="center">
  <a href="docs/PRD.md">PRD</a> ·
  <a href="ARCHITECTURE.md">Architecture</a> ·
  <a href="docs/EVAL.md">Evals</a> ·
  <a href="docs/DEVICE-TEST-PLAN.md">Device test plan</a> ·
  <a href="docs/discussion/README.md">How this was designed</a>
</p>

---

<h2><picture><source media="(prefers-color-scheme: dark)" srcset="brand/svg/h-why-dark.svg"><img alt="Why Glimpse" src="brand/svg/h-why-light.svg" height="60"></picture></h2>

**Seeing is free now. Doing isn't, and neither is trust.**

Describing a photo is a solved, free feature. A blind person's hardest moments today aren't about the camera. They're about **software that won't cooperate** and **money they can't double-check**:

| | The pain | What Glimpse does |
|---|---|---|
| 🛒 | *"Button, button, unlabelled 37."* The Zepto cart, the OTP flow, the KYC form. | Labels unlabelled controls as you swipe, explains any screen, and does the errand for you. |
| ₹ | Telling ₹10 from ₹20 notes, QR stickers pasted over the real one, a UPI payee you can't verify. | Reads the **verified** payee name before you pay, counts notes offline, and never pays a payee that came from an SMS. |
| ✍️ | Proofreading dictation **by ear**, letter by letter. | Captures what you meant, in Hinglish too, cleanly enough that you don't have to re-listen. |

<h2><picture><source media="(prefers-color-scheme: dark)" srcset="brand/svg/h-what-dark.svg"><img alt="What it does" src="brand/svg/h-what-light.svg" height="60"></picture></h2>

| Capability | | Status |
|---|---|---|
| **Screen Sight**: names unlabelled buttons as TalkBack lands on them; "What's on this screen?"; "Where is Checkout?" | Never moves your focus. Says "I'm not sure" rather than guess. | 🟢 Built, awaiting device testing |
| **Hold volume-down to talk**: short press still changes volume, triple-press hushes everything, any press interrupts | The "hold both volume keys" TalkBack shortcut is never blocked | 🟢 Built, awaiting device testing |
| **Policy engine**: every action is tiered T0–T4 by deterministic rules, never by the LLM | Unknown actions are refused. Payments need an amount read from the live screen. | 🟢 Built, 200/200 eval cases |
| **Tamper-evident audit log**: "What did I just do?" | Hash-chained, encrypted on device | 🟢 Built |
| **IntentInput**: Wispr Flow, Gemini cleanup and on-device speech as interchangeable providers | Banking/UPI/OTP context is stripped before any provider sees it | 🟢 Built |
| **Speak your way**: personal words, confirmed corrections and patient listening | The profile is encrypted on-device. Sharing context with speech providers requires opt-in. | Prototype · synthetic evaluation complete |
| Grocery reorder (Swiggy Instamart MCP, then Zepto or Blinkit on-phone) | Fixed spoken read-back. **You** always enter the UPI PIN. | ⚪ Sprint 2 |
| Bill pay (BBPS) · UPI pre-pay guardian · offline currency counter | | ⚪ Sprint 2 |
| Compose-anywhere (WhatsApp/Gmail replies by voice) | | ⚪ Sprint 2 |
| Push-to-look reading: medicine match, expiry finder | No dosage advice, ever | ⚪ Planned |

<h2><picture><source media="(prefers-color-scheme: dark)" srcset="brand/svg/h-how-dark.svg"><img alt="How it works" src="brand/svg/h-how-light.svg" height="60"></picture></h2>

```mermaid
flowchart LR
    U(["🎙️ Hold volume-down"]) --> SAY
    subgraph SAY["SAY · IntentInput"]
      R[Redact sensitive context] --> P{{Wispr Flow · Gemini cleanup · on-device}}
    end
    SAY --> TC[Task compiler<br/>strict schema]
    TC --> POL
    subgraph SEE["SEE · Screen Sight"]
      N[Accessibility tree] --> G{Screenshot gate<br/>fail-closed}
      G -->|ordinary app| L[Gemini Flash-Lite<br/>cropped control only]
      G -->|bank / UPI / OTP| X[On-device text only]
    end
    POL{"TRUST · policy engine<br/>T0–T4, closed intent list"} -->|T2+| RB["Fixed read-back from the live screen"]
    RB --> PIN(["You enter the UPI PIN"])
    POL --> AUD[(Hash-chained audit log)]
```

<h2><picture><source media="(prefers-color-scheme: dark)" srcset="brand/svg/h-trust-dark.svg"><img alt="Trust" src="brand/svg/h-trust-light.svg" height="60"></picture></h2>

These are non-negotiable, and every one is enforced in code and covered by tests:

- **You always enter the UPI PIN.** Glimpse goes silent on the PIN screen and never watches the field.
- **One confirmation you can trust.** Before any money moves you hear merchant, items, fees, total and address, read **from the screen at that moment**, never from the plan.
- **Nothing leaves your phone from banking, UPI, OTP or password screens.** No screenshots, no text, no third parties.
- **No confident guesses about money or medicine.** Low confidence means "I'm not sure", plus a human fallback.
- **Never fight the screen reader.** No focus stealing, no talking over TalkBack, and every animation respects *Remove animations*.

<h2><picture><source media="(prefers-color-scheme: dark)" srcset="brand/svg/h-build-dark.svg"><img alt="Build and run" src="brand/svg/h-build-light.svg" height="60"></picture></h2>

**Prerequisites:** Android Studio (for its bundled JDK 21 and the Android SDK, API 30+), and Python 3.10+ for the eval harness.

```sh
# 1. Point Gradle at the SDK (gitignored)
echo "sdk.dir=C:/Users/<you>/AppData/Local/Android/Sdk" > local.properties

# 2. Test and build (Windows: gradlew.bat)
export JAVA_HOME="/path/to/Android Studio/jbr"
./gradlew test assembleDebug

# 3. Install on a phone or emulator running Android 11+
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 4. Offline evals: policy conformance, dictation bake-off, vision ship gate, cost model
cd eval && python -m pip install -r requirements.txt
python -m glimpse_eval validate
```

Then, in the app: **Setup**, enable the Glimpse accessibility service, allow the microphone, and add your Gemini API key in **Settings**.

<h2><picture><source media="(prefers-color-scheme: dark)" srcset="brand/svg/h-repo-dark.svg"><img alt="Repo map" src="brand/svg/h-repo-light.svg" height="60"></picture></h2>

```
app/                 Compose app shell: setup, settings, status, encrypted key store
android/a11y/        GlimpseAccessibilityService: push-to-talk, focus healing, screenshot gate
core/policy/         Deterministic T0–T4 policy engine, intent registry, read-back copy
core/intent/         IntentInput providers, context redactor, task compiler, command grammar
core/screensight/    Unlabelled-control detection, privacy guard, labeler, summaries, node finder
core/voice/          Push-to-talk state machine, speech queue, synthesized earcons
core/audit/          Hash-chained, encrypted audit log
core/llm/            Gemini REST client and model config
core/common/         Shared utilities (Indian currency formatting)
eval/                Offline eval harness: 200 agent cases, dictation bake-off, vision gate, cost model
brand/               Glimpse Dot 5x7 alphabet, colour tokens, SVG generator
docs/                PRD, eval guide, device test plan, the multi-agent design discussion
```

<h2><picture><source media="(prefers-color-scheme: dark)" srcset="brand/svg/h-roadmap-dark.svg"><img alt="Roadmap" src="brand/svg/h-roadmap-light.svg" height="60"></picture></h2>

- [x] **Sprint 1A**: foundations (policy engine, audit log, IntentInput, Gemini client)
- [x] **Sprint 1B**: accessibility service, push-to-talk, TalkBack-safe audio, Screen Sight
- [x] **Brand**: Glimpse Dot 5x7, dark-green and light themes
- [ ] App redesign and landing site *(in progress)*
- [ ] **Sprint 2**: grocery reorder, bill pay, UPI guardian, compose-anywhere
- [ ] Device test pass ([plan](docs/DEVICE-TEST-PLAN.md)), then a closed beta with 100 users through an NGO partner

The full plan is in the [PRD](docs/PRD.md) (§6 MVP, §7 roadmap). Success is measured by **weekly independent tasks completed** with **zero unconfirmed spends**.

<h2><picture><source media="(prefers-color-scheme: dark)" srcset="brand/svg/h-docs-dark.svg"><img alt="Docs" src="brand/svg/h-docs-light.svg" height="60"></picture></h2>

| | |
|---|---|
| [**PRD**](docs/PRD.md) | Problem, wedge, MVP scope, safety model, economics, risks, metrics |
| [**Architecture**](ARCHITECTURE.md) | Modules, data flow, extension points |
| [**Evals**](docs/EVAL.md) | How each acceptance criterion and safety gate is measured |
| [**Device test plan**](docs/DEVICE-TEST-PLAN.md) | On-phone checks, with ⚠️ release blockers |
| [**Design discussion**](docs/discussion/README.md) | How five AI agents argued the PRD into shape |
| [**Brand**](brand/) | Our own dot-matrix alphabet, mark, tokens and SVG generator |

<br>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="brand/svg/mark-dark.svg">
    <img alt="Glimpse mark: a dot-matrix eye" src="brand/svg/mark-light.svg" width="72">
  </picture>
  <br>
  <sub>Designed with blind and low-vision users, for them. Built by a human founder with a team of AI agents.</sub>
</p>
