# Glimpse — Product Requirements Document

| | |
|---|---|
| **Status** | Draft v1.1: v1.0 from a two-round, five-agent design discussion; v1.1 adds §3.5 "Speak your way" |
| **Date** | 2026-11-25 |
| **Owner** | Founder |
| **Discussion record** | [`docs/discussion/`](discussion/README.md) holds the brief, the 5 Round 1 proposals, the 5 Round 2 cross-critiques, and the decision log |
| **Platform (MVP)** | Android with TalkBack. India first: English, Hindi and Hinglish |

> **One line:** Glimpse is a voice-first assistant for blind and low-vision people. It hears what you *mean*, sees what you need, and gets the errand done inside apps that ignore your screen reader. It never moves a rupee you didn't hear first.

---

## 0. TL;DR

1. **"Seeing" is now free; "doing" is not.** Google shipped Gemini Live *Guided Vision* on 1 Oct 2026 (built with Aira, launched from the TalkBack menu, Hindi supported). Be My AI, Seeing AI and Lookout are free too. A better describer has no business. **Glimpse wins on DOING, and on TRUST.**
2. **The biggest pains are not about the camera.** Ranked by pain × frequency, they are **(1) operating inaccessible software** (unlabelled buttons, Zepto/Blinkit carts, OTP flows, forms) and **(2) trusting money moments** (notes, UPI payees, QR scams). The camera comes third.
3. **Wispr Flow's role, settled by debate.** The *capability* Wispr Flow represents is load-bearing: turning messy, self-correcting Hinglish speech into exactly what the user meant. Blind users cannot glance at a mistake; they have to proofread by ear. The *vendor* is not load-bearing. Glimpse ships an `IntentInput` layer in the MVP. Wispr Flow's API is one of its providers, and a week-1 bake-off decides whether it becomes the default.
4. **Architecture:** **Say** (intent layer) → **See** (on-device perception first, cloud on demand) → **Do** (official APIs/MCP first, then an on-phone AccessibilityService agent) → a **Trust layer** that a deterministic policy engine enforces, not the LLM.
5. **MVP (12 weeks):**
   - Grocery reorder, via Swiggy Instamart MCP plus one on-phone app (Zepto *or* Blinkit)
   - Bill pay via BBPS
   - Screen Sight, which labels and explains any inaccessible screen
   - UPI pre-pay guardian plus an offline currency counter
   - Compose-anywhere (WhatsApp/Gmail replies)
   - Push-to-look reading (medicine match, expiry finder)
   - One-tap human fallback
6. **Explicitly not in the MVP:**
   - always-on camera or continuous Gemini Live streaming
   - navigation or hazard claims (a closed lab beta only)
   - smart glasses
   - stranger face recognition
   - auto-solving CAPTCHAs
   - self-hosted GPUs (they break even only at ~2.5k MAU)
7. **Speak your way (§3.5):** personal speech profiles widen Glimpse to blind users whose speech recognisers fail them (dysarthria, stuttering, stroke, Parkinson's). The MVP ships a personal lexicon with token biasing, an in-context memory of the user's own corrections, and patient listening settings. A per-user LoRA acoustic adapter comes later, only if needed.
8. **North Star:** **Weekly Independent Tasks Completed (WITC)**, the number of real tasks finished end to end without sighted help. Guardrail: **0 unconfirmed spends**, and a critical error rate under 0.5%.

---

## 1. Problem

Tens of millions of people in India, and hundreds of millions worldwide, live with blindness or low vision. Exact figures should be taken from the latest NPCB national survey and WHO data before this document is used externally. Most urban blind Indians under 40 already use an Android phone with TalkBack. Their day is full of moments where the screen reader hits a wall, and the phone becomes the obstacle rather than the aid.

### 1.1 Jobs-to-be-done, ranked by pain × frequency

Scores come from Meera's lived-experience map (Round 1). P×F = pain × frequency.

| # | Job | P×F | Why it hurts today |
|---|---|---|---|
| 1 | **Inaccessible apps and web** (unlabelled buttons, CAPTCHAs, OTP flows, KYC, quick-commerce carts) | **25** | TalkBack reads "button, button, unlabelled 37". Mission Accessibility took Swiggy and Zepto to the Delhi High Court over exactly this ([Inc42](https://inc42.com/buzz/hc-notice-to-swiggy-zepto-over-unfriendly-apps-for-visually-impaired)) |
| 2 | **Money** (note denominations, UPI payee and amount, swapped QR stickers) | 20 | One mistake costs real money |
| 3 | **The last 50 metres** (which gate, which metro exit) | 20 | GPS gets you "nearby", not to the door |
| 4 | **Bus and vehicle ID** (route numbers on Devanagari LED boards, cab and auto plates) | 16 | Buses don't wait for you to aim a phone |
| 5 | **Work documents** (scanned PDFs, charts, screen-shared slides) | 16 | OCR turns tables and charts into noise |
| 6 | **Food and medicine** (expiry dates, which strip is which) | 15 | Getting it wrong is dangerous |
| 7 | **WhatsApp images** (memes, payment screenshots, wedding cards) | 15 | 20+ a day, which leaves you socially half-present |
| 8 | **Appliance displays** (microwave, AC remote, washing machine) | 12 | Flat touch panels |
| 9 | **Clothing** (colour matching, stains, front/back) | 12 | "Dark greyish brown" is not advice |
| 10 | **Writing** (replies, emails, forms) | — | TalkBack typing is slow, and dictation output has to be **proofread by ear** |

### 1.2 What existing products get wrong (from the user's chair)

- **They are verbose.** You ask "is the milk expired?" and get a paragraph about the kitchen.
- **They are slow.** 3–6 s per answer is useless when a bus is pulling away.
- **They assume you can aim.** Very few offer continuous "tilt up, move left" guidance before capture.
- **They are confidently wrong**, which is worse than silence for money and medicine.
- **They fight the screen reader.** They self-voice over TalkBack and steal gestures.
- **They have no memory.** They don't know your medicines, your building or your "usual".
- **They describe but don't act.** Every competitor ends at "here's what I see" or "here's a human".
- **Price and hardware.** Envision's Ally Solos glasses list at ~$699, and Aira's metered minutes force users to ration help.

---

## 2. Vision, wedge and positioning

**Vision (long term):** an ambient companion that makes the sighted world, and the software built for it, fully operable by voice, for anyone who can't see it.

**Wedge (now):**
> **"Glimpse does the errand. It works India's inaccessible apps for you, and tells you the truth before a single rupee moves."**

Internally: *Seeing is free. Doing isn't, and neither is trust.*

**Beachhead:** urban, smartphone-native blind and low-vision Indians aged 18–40 on Android with TalkBack, in the top 8 quick-commerce metros. They are already digital, already frustrated, and well networked through WhatsApp groups, NAB, Saksham, Xavier's and Enable India. Later-onset elderly low-vision users are a larger market but need a different, simpler product, and come later.

**Beachhead jobs:** reorder groceries, pay a bill, make sense of any screen, check a payment, and write a reply, all without sighted help.

**Why now:**
- **Vision expectations are set and free.** We don't have to build or subsidise "describe".
- **GUI agents now work** on real apps when grounded in the accessibility tree and per-app recorded flows.
- **Official agent rails exist in India:** Swiggy's MCP servers, BBPS and UPI Reserve Pay pilots.
- **Google Play now bans autonomous AccessibilityService agents** *except* verified accessibility tools. A legitimate accessibility product is one of the few that may drive other apps, and **that is a moat**.
- **Flow-grade dictation exists** (Wispr Flow API, Deepgram, Sarvam) and handles Hinglish.

**Competitive clock:** Google's Gemini UI automation is in beta for food, grocery and rideshare apps in the US and Korea. Our India window is roughly **12–18 months**. Our defences are Indian apps, Hinglish, the trust layer, and NGO and government distribution.

---

## 3. The Wispr Flow question: "Why not just use voice commands?"

The founder named Wispr Flow the star of the show and asked us to justify it. Here is the resolved answer.

### 3.1 Three different voice jobs

| Layer | Job | Best tool |
|---|---|---|
| **(a) Intent capture / dictation** | Turn rambling, self-correcting, code-switched speech into what the user *meant*, as clean text or a structured task | **Flow-grade layer.** Wispr Flow API, or STT plus LLM cleanup |
| **(b) Reflex commands** | stop, repeat, louder, undo, SOS. These need under 200 ms and must work offline | On-device grammar |
| **(c) Live conversation** | Talk *with* a model about a live scene, with barge-in | Gemini Live API |

### 3.2 Why plain voice commands fail blind users

1. **Command grammars assume sight.** Voice Access and Voice Control work by saying "tap 7" and "tap the blue button". You can't name a button you don't know exists.
2. **Most "doing" is really "writing".** "Tell her I'll be late, around 8, and ask if she needs anything from the market." "Same atta as last time but the 10 kg, no wait, 5 kg, try Blinkit if Zepto's out, under ₹500." No command grammar can express either of these.
3. **For blind users, correcting a mistake is far more expensive.** A sighted user glances and fixes an error in a second. A blind user has to listen to the whole thing back, find the error by ear and move the cursor letter by letter. Every point of accuracy and cleanup saves minutes. This is the decisive argument.

### 3.3 The answer, in one sentence

> **Voice commands tell a phone which button to press, and a blind user can't see the buttons. Glimpse captures what you *mean*, in your own Hinglish, cleanly enough that you never proofread by ear, and that clean intent is what lets it write and act inside any app.**

### 3.4 What this means for the product

- **`IntentInput` is a core MVP component:** `speech + context → {clean_text | TaskSpec}`. Every agent action and every composed message passes through it.
- **Wispr Flow is a first-class provider from week 1.** Its API exists: WebSocket and REST, client JWT auth, and optional context fields `screenshot`, `textbox_contents`, `conversation` and `dictionary_context` ([API docs](https://api-docs.wisprflow.ai/websocket_api)). Glimpse already holds all four kinds of context, so it can feed Flow *better* context than Flow's own Android bubble ever sees. Wiring it up is about a day's work.
- **Week-1 bake-off.** Ten blind panelists dictate 30 real messages and 30 agent requests each in English, Hinglish and Hindi. We compare:
  - (a) Gboard voice typing as the baseline
  - (b) Wispr Flow
  - (c) Wispr Flow with Glimpse context
  - (d) Deepgram Nova-3 or Sarvam, plus Gemini Flash-Lite cleanup
  - (e) Gemini native audio producing a TaskSpec directly

  **Metrics:** edits after dictation; seconds to a correct sent message; seconds spent listening to verify; TaskSpec slot accuracy. Raw WER is *not* the metric.
- **Promotion rule.** Flow becomes the default **compose** provider if it cuts edits after dictation by ≥30% against (d) at ≤ ~$0.008/min. It also becomes the default **DO** provider if it cuts TaskSpec slot errors by ≥25% against (e).
- **Where Flow is never used:**
  - live scene Q&A (Gemini Live)
  - reflex commands (on-device)
  - offline mode (Flow is cloud only)
  - any banking, UPI or OTP screen (no screenshots of these go to any third party)
  - secrets of any kind
- **Partnership track.** Wispr is investing in India (₹320/mo India pricing, an Indic roadmap). Pitch an accessibility partnership: volume API pricing, Privacy Mode on by default for Glimpse users (it is *off* by default today), early Tamil, Marathi and Bengali, and a fix for the reported bug where Flow transcribes the screen reader's own speech.

**Known Flow risks:** API pricing is unpublished; there is no offline mode; interim results arrive roughly every 30 s rather than as streaming partials; Hinglish has to be selected by hand and is documented as "less reliable"; and there are documented screen-reader gaps. These risks are exactly why it sits behind an interface.

### 3.5 Speak your way: personal speech profiles for speech differences

**Why this widens Glimpse's reach.** Blindness often co-occurs with conditions that change speech. Examples are cerebral palsy, stroke, Parkinson's, ALS, diabetes-related neuropathy in older users, and stuttering. General speech recognisers fail these speakers badly. A blind user with dysarthria is locked out twice: once by the screen, and once by voice input. Voice-first products don't serve them today. Serving them makes Glimpse the assistant for the users everyone else drops.

**The insight: personalise in three layers, cheapest first.** Each layer earns its cost before the next is built.

| Layer | What it is | How it works | Where it runs | When |
|---|---|---|---|---|
| **L0: Personal lexicon** | A small, user-owned list of the words this person says that recognisers get wrong: names ("Ravi bhaiya"), medicines ("Telma 40"), places, SKUs, plus *heard-as → meant* pairs learned from their corrections ("tela forty" → "Telma 40") | **Token or phrase biasing** at the recogniser: Wispr Flow `dictionary_context`, keyterm prompting on cloud STT, Android `SpeechRecognizer` biasing strings (Android 13+), and NVIDIA NeMo **GPU phrase boosting / TurboBias** (a per-token bonus in shallow fusion) on our own GCP models later | Device plus each provider | **MVP** |
| **L1: In-context memory** | A rolling, on-device memory of the user's own past utterances: what the recogniser heard → what the user meant (after correction) | **In-context learning.** The cleanup LLM gets the *k* most similar past examples as few-shot context, chosen by text similarity to the current draft. Research shows about 12 examples measurably cut error rates for atypical speech, with no training | Gemini cleanup (cloud); prompt assembled on device | **MVP** |
| **L2: Speech accommodations** | Settings that make listening patient | Longer end-of-speech timeout and pause tolerance, so a stutter or slow speech isn't cut off. Disfluency-aware cleanup ("I-I-I want" → "I want") that never changes meaning. Always a read-back when confidence is low. A tap-pattern fallback for core commands | Device | **MVP** |
| **L3: Personal acoustic adapter** | An opt-in **LoRA adapter** on an open ASR model (Whisper or NVIDIA Parakeet/Canary), trained on the user's consented recordings | Parameter-efficient fine-tuning. Literature on dysarthric speech shows large error-rate reductions from per-speaker adaptation. Served on our GCP with the user's lexicon still applied through TurboBias | GCP (self-hosted) | **Phase 3**, only if L0–L2 leave a measured gap |

**How it fits the architecture.**
- A new on-device **`SpeechProfile`** (lexicon, correction memory, accommodation settings), stored encrypted like the audit log.
- Every `IntentInput` provider receives it through one adapter interface. Each provider maps it to its own biasing mechanism, so the same profile works whether Wispr Flow, cloud STT, on-device recognition or (later) our own NeMo model wins the bake-off.
- The profile is plain JSON the user owns. They can export it, delete it, or ask "what words have you learned?", and hear the list.

**Learning from corrections, safely.**
- When the user fixes a transcript ("no, I said *Telma*"), Glimpse proposes a lexicon entry and **asks before saving it**.
- It never learns silently from text on sensitive screens.
- Entries carry a confidence score, a use count, and a last-used date. Stale entries expire.

**Safety rules (non-negotiable).**
1. **Biasing never bypasses the trust layer.** Boosting can cause *false insertions*: the boosted word appears when it wasn't said. So any money, medicine, payee or contact slot touched by a lexicon substitution is **always read back** before a T2+ action. This is already required by §9, and now it is tested specifically.
2. **Speech data is sensitive health-adjacent data.** Layers L0–L2 stay on device apart from the text sent to the chosen provider. **No raw audio is stored** unless the user opts into L3. L3 audio is held in our India GCP region, used only to train *that user's* adapter, and deleted on request (DPDP).
3. **Per-provider caps.** Lexicons are capped and ranked (for example the top 100 by recency × frequency), because over-biasing degrades accuracy on everything else.

**Measuring it (extends the §3.4 bake-off).**
- Add an atypical-speech cohort to the dictation eval: panel volunteers with speech differences, recruited through NGO partners, consented and paid.
- Metrics:
  - word error rate (WER)
  - **lexicon-term recall** (did "Telma 40" come out right?)
  - **false-insertion rate** (boosted terms appearing when not said)
  - edits after dictation
- **Ship gate:** each layer must lower WER and edits after dictation for the atypical cohort, without raising false insertions above 1% or WER for typical speakers by more than 0.5 points.

---

## 4. Product principles (non-negotiable)

1. **Never fight the screen reader.** Speak through accessibility announcements, or duck TalkBack cleanly. Never steal gestures. Return focus to where the user left it.
2. **Always interruptible.** Any touch, press or speech stops output instantly.
3. **Answer first, in 12 words or fewer.** "Curd, expired 2 days ago." Say "more" for detail. Verbosity is a user setting, not a model mood.
4. **Graded confidence, always disclosed.** Three levels, each with its own earcon: *sure*, *probably*, *can't tell*. For money, medicine and payments, low confidence means **refuse and offer a human**.
5. **Earcons and haptics before speech.** Speech is the most expensive channel, so use it least.
6. **One-handed and cane-compatible.** Phone in hand or in a pocket, with a hardware-key trigger. A chest mount is optional.
7. **Aim for the user.** The framing assistant guides the camera and captures automatically. Nobody has to "take a good photo".
8. **Open-ear audio.** Bone conduction is recommended. The user must still hear traffic.
9. **Offline floor.** These work without a network: currency, short OCR, medicine match, reflex commands, SOS and on-device watchers.
10. **One confirmation the user completely trusts beats zero confirmations.** Spoken read-back before money moves, taken from the live screen.
11. **No paternalism.** User choices win. If the user says "Zepto pe hi", the agent uses Zepto. Trusted-contact oversight is off by default and opt-in.
12. **Bystander privacy.** No stranger face ID, no continuous cloud video, no frame retention by default.
13. **Indian price point and hardware.** A useful free tier, a paid tier at ₹149–199/mo or less, and it must run on a ₹12k Android phone with 4 GB RAM.
14. **Languages people actually speak.** Hinglish and code-switching from day 1. Tamil, Marathi and Bengali next.

---

## 5. Experience design

### 5.1 Interaction grammar (two gestures plus a panic)

Trigger: long-press volume-down (via an AccessibilityService key filter, with an escape hatch), the headset button, or a ₹300 BLE clicker.

| Gesture | Mode | Earcon |
|---|---|---|
| **Hold** | **SPEAK.** Compose into the focused field, or give an instruction. The LLM router splits compose from command after transcription and *reads the routing decision back* ("Replying to Priya…" vs "Ordering…") | Soft rising tone |
| **Tap** | **LOOK.** Push-to-look snapshot with framing guidance. A second tap opens a time-boxed Live conversation | Shutter click |
| **Any press while speaking** | Barge-in stops output | — |
| **Triple-press** | **SOS / hush.** Stops everything. A held triple-press sends an SOS (location plus a 10 s audio and photo clip, by SMS if there is no data) | Low thud |

**Read-back defaults:** summary first ("Reply to Priya, 2 sentences, says you'll be late by 8"), then "read exactly" for verbatim and "spell it" for letter by letter with phonetic cues ("R for Ravi").

**Undo journal:** every action is logged in speakable form. "What did I just do?" replays the log, and "undo" works within its window wherever the target app supports it.

### 5.2 Engines

```
             ┌──────────── PHONE (Android, TalkBack) ─────────────────────────┐
 Hardware ──►│ Voice Router: AEC + TalkBack ducking + on-device VAD + reflexes │
 key/headset │      │ hold = SPEAK                         │ tap = LOOK       │
             │      ▼                                      ▼                  │
             │  IntentInput (swappable)              Perception Router        │
             │  ├ Wispr Flow API (+context)          ├ Tier 0 on-device:      │
             │  ├ Deepgram/Sarvam + Flash-Lite       │  YOLO-class detector,  │
             │  └ on-device STT (offline)            │  OCR (Devanagari),     │
             │      │                                │  currency, framing,    │
             │      ▼                                │  small offline VLM     │
             │  Task Compiler (LLM, JSON schema)     ├ Tier 2 cloud: Gemini   │
             │      │  TaskSpec                      │  Flash-Lite / Flash    │
             │      ▼                                │  snapshots; Live on    │
             │  POLICY ENGINE (deterministic) ◄──────┤  demand (time-boxed)   │
             │  tiers · caps · allowlists · PII      └────────────────────────┤
             │      │                                                         │
             │      ▼  Action Router: api > on-phone > (later) cloud browser  │
             │  [A] Official API/MCP   [B] On-phone agent (Accessibility-     │
             │      Instamart, BBPS,       Service + per-app skill packs +    │
             │      Gmail/Calendar         CU planner) for Zepto/Blinkit/etc. │
             │      │                                                         │
             │      ▼                                                         │
             │  CONFIRMATION GATE: fixed read-back from the live screen ───►  │
             │  user says "confirm" → user enters UPI PIN on the native pad   │
             │      ▼                                                         │
             │  Hash-chained audit log (encrypted, on device)                 │
             └────────────────────────────────────────────────────────────────┘
```

---

## 6. MVP scope (12 weeks)

**Platform:** Android 11+ (minSdk 30, required for `AccessibilityService.takeScreenshot` in Screen Sight) with TalkBack. **Languages:** English, Hindi, Hinglish. **Distribution:** a closed beta of 100 users through one NGO partner, plus a paid co-design panel of 8 blind testers who stay with us from week 0 through launch.

### 6.1 In scope

| # | Feature | Description | Acceptance criteria |
|---|---|---|---|
| **M1** | **Grocery reorder: "Do it"** | "Reorder my usual milk and bread." Uses Swiggy Instamart's **official MCP** (OAuth) when the user has no preference, and **one** on-phone skill pack (Zepto *or* Blinkit, chosen in week 2 by which accessibility tree is more workable). Preference memory ("usual milk = Amul Taaza 1L ×2"). At most two clarifying questions. A separate checker compares the cart against the TaskSpec | ≥95% success on MCP and ≥85% on the on-phone app, across 5 phone models, on 200 scripted tasks run nightly. **0 unconfirmed spends.** Wrong-item rate under 0.1% |
| **M2** | **Bill pay** | "Pay my electricity bill." Uses a BBPS aggregator. The bill summary ("BSES, ₹1,840, due 3 Dec, 12% higher than usual") flows into the payment | ≥97% success. Read-back plus the user's own PIN |
| **M3** | **Screen Sight / button healer** | "What's on this screen?", "Where's add-to-cart?" Unlabelled controls go as **cropped** images to a VLM. Labels are cached per app version (later shared, anonymised and opt-in, as a crowd overlay). This is also the agent's "I'm stuck, here's what's on screen" fallback | Labels unlabelled controls correctly ≥90% of the time on the top 20 Indian apps. Never steals TalkBack focus |
| **M4** | **UPI pre-pay guardian + currency counter** | Before the user approves a UPI payment, Glimpse reads the **verified payee name from the payment app's confirmation screen**. It never uses the QR's `pn` field, which scammers can spoof. It warns on a mismatch with the merchant the user named, and never pays a payee that came from an inbound message. An offline on-device note and coin counter ("₹500 × 3, ₹100 × 2, total ₹1,700") requires two-frame agreement | 0 confident-wrong denominations on the held-out set. Mismatch is flagged in 100% of seeded scam tests |
| **M5** | **Compose-anywhere** | Hold to speak into any focused field (WhatsApp, Gmail). Uses conversation context and a per-contact register. Summary read-back, "read exactly / spell it", and a 3 s "say stop" window before sending. **The Flow bake-off runs here** | Edits after dictation and time to a correct sent message beat Gboard by ≥40% for the panel |
| **M6** | **Push-to-look reading** | Framing assistant, then OCR (offline for short text) and a cloud snapshot for scenes and documents. **Medicine mode** matches a strip or bottle against the user's registered prescription list, reads it verbatim and spells drug names, and **never gives dosage advice**. The **expiry finder** locates the date region and computes "expired 2 days ago" only from a parsed date | First words in under 1.5 s on a good network. Spoken confidence on every answer. Medicine mismatches 100% flagged on the eval set |
| **M7** | **Human fallback** | One tap to a trusted contact over WhatsApp video, with the last 10 s of camera or screen context and the AI's guess attached, so the user doesn't have to explain from scratch | Under 15 s to connect |
| **M8** | **Platform foundations** | Play verified-accessibility-tool application (**week 0**); `IntentInput` with 3 providers; policy engine; audit log; per-user cost meter; eval harness (200 agent tasks plus the vision eval set) | Play approval before beta |
| **M9** | **Speak your way: speech profile (L0–L2)** | On-device `SpeechProfile`: personal lexicon (with *heard-as → meant* pairs from confirmed corrections), in-context memory of the user's past corrections, and accommodations (longer end-of-speech timeout, disfluency-aware cleanup, read-back on low confidence). One adapter feeds every `IntentInput` provider's biasing mechanism (§3.5) | Atypical-speech cohort: WER and edits after dictation improve per layer; lexicon-term recall ≥ 90%; false insertions ≤ 1%; typical-speaker WER no worse than +0.5 points |

### 6.2 Out of scope for the MVP, and why

| Excluded | Reason | When |
|---|---|---|
| Always-on camera or continuous Gemini Live narration | Costs $15–90/user/month against a ₹40 target. Noisy, fights the screen reader, invites reliance for mobility. Guided Vision already offers it free | Never as a default. Live stays on demand |
| Hazard and obstacle warnings, navigation claims | The **silence trap**: users quickly learn that "no beep" means "clear", and one missed open drain is fatal. Even Google disclaims navigation for Guided Vision | **Closed lab beta with O&M instructors.** Public in v2 only after a zero confident-wrong safety eval |
| Smart glasses | Meta's toolkit for third-party camera access is a developer preview with known issues. Android XR display glasses have no launch date | v1.5–Phase 3, as a camera source behind an abstraction |
| Cloud browser agent (government portals, any website) | The least reliable path (~55–70% on real sites) and the most expensive. Nothing in the MVP needs it | Phase 2 |
| Self-hosted VLMs on GCP | A warm L4 costs ~$340–530/month and only beats Flash-Lite at ~2.5k MAU | Phase 2, or earlier as a paid privacy tier |
| Visual memory ("find my keys"), face recognition | Needs always-on capture. Battery and DPDP risk. Low pain × frequency | Phase 3 |
| Auto-solving image CAPTCHAs | Defeats the CAPTCHA's purpose, breaks site terms, invites bans | Never. Use audio CAPTCHA (the user solves it) or a human helper |
| iOS, desktop | iOS has no cross-app control API | Phase 2–3 |

---

## 7. Feature catalogue and roadmap (including the "hidden" features)

★ marks features we believe no product ships today.

### Phase 1.1 (months 3–5)
- ★ **Pre-armed watchers.** "Tell me when bus 534 comes" or "Buzz when my Rapido's plate is in frame." On-device detector plus Devanagari/Latin LED OCR, with a match required across 3 frames. Silent until it matches, with zero cloud cost. Needs a chest mount or a raised phone.
- ★ **WhatsApp image triage.** A five-word gist of every incoming image: "Meme: cat in a lunchbox", "Payment screenshot ₹2,000 from Anil", "Wedding card, 12 Dec, Jaipur".
- ★ **"Mark this spot".** An audio pin with photo context ("my building gate"), with return guidance from GPS plus a visual match.
- ★ **Fine Print shield v2.** Detects pre-ticked tips, add-ons, "Pass trial" upsells, substitution defaults, and price surges against the user's own history.
- **Second quick-commerce app; phone recharge; ride booking** (Uber, Ola, Rapido) with ★ a **ride guardian** that confirms the plate when the car arrives.

### Phase 2 (months 4–9)
- ★ **Glimpse Lens.** Any inaccessible website is re-rendered as a clean, labelled, speakable version ("This page has three things you can do…"). Uses the cloud browser.
- **Government and form agent.** Aadhaar, PAN, DigiLocker, EPFO and UDID forms filled from documents and voice answers, with each field read back. *We fill; the user submits.*
- ★ **Delivery-arrival announcer.** "Raju is at your gate, purple Zepto jacket, OTP 4821."
- ★ **Customer-support negotiator.** Works chatbots and IVRs ("my eggs arrived broken"), and only accepts a resolution the user approved.
- ★ **Bank statement digest.** Via Account Aggregator, with consent. "Food spend this month?" Flags unknown recurring debits.
- ★ **Bill autopilot and agentic macros.** "Every Sunday at 8, prepare my usual order and tell me the total." Each run is still confirmed by voice.
- ★ **Price watcher.** "Tell me when Amul ghee is under ₹550 on any app."
- ★ **Chart-to-table navigator.** Turns chart images and scanned tables into real tables the user can arrow through with the screen reader.
- ★ **LCD and 7-segment reader.** Glucometers, BP monitors, microwaves, AC remotes and weighing scales, where generic OCR fails. Then ★ **appliance panel memory**: snap the panel once, then get live finger guidance ("left, that's Start").
- ★ **Receipt and change verifier.** "I gave ₹500 for ₹320. Did I get ₹180 back?"
- **Medicine guardian v2.** Refill reorders from the pharmacy app; reminders read from the prescription photo.
- ★ **Spoken life-logging.** "Sugar 142 fasting, took Glycomet" becomes a health-log row. "Gave Raju 500 for milk" becomes a ledger entry.
- ★ **Photo-taking coach and outbound alt text.** "Mom's head is cut off. Move up… captured." Plus dictated captions for family groups.
- **Hazard heads-up (public)**, once it passes the safety eval. Head-height obstacles and drop-offs, as earcons only, never "clear" or "safe".
- **Self-hosted ASR with NVIDIA token biasing.** NeMo Parakeet or Canary on our GCP, with GPU phrase boosting (TurboBias) driven by each user's lexicon per utterance. Adds Indic-tuned models and an offline-capable small model. It becomes a bake-off provider, promoted only on data.
- **Glimpse Concierge.** Trained, verified human helpers at roughly ₹15–30 per session. They see a masked screen and never the PIN field. Every takeover becomes a skill-pack test case, a **data flywheel**.
- **Languages:** Tamil, Marathi, Bengali. **Self-hosted privacy tier** on GCP (Mumbai/Delhi region).

### Phase 3 (months 9–18)
- **Personal acoustic adapters (L3, opt-in).** Per-user LoRA on Whisper or Parakeet, trained on consented recordings in our India GCP region and deletable on request. Built only if L0–L2 leave a measured gap for the atypical-speech cohort.
- **Wearable camera sources.** Meta Ray-Ban via its developer toolkit, Android XR glasses, a cheap clip camera.
- ★ **Screen-share narrator for meetings.** A desktop companion that speaks only on slide change ("Slide 7: Q3 revenue up 18%, Pune highest").
- **Workplace desktop agent** for employers (IT/BPO disability hiring).
- ★ **Consent-first face recognition.** Contacts enrol themselves through a share link (dual consent). Embeddings stay on the device. Strangers are never identified.
- ★ **Clothes stylist and wardrobe memory.** "What goes with my blue kurta?", plus stain and inside-out detection.
- ★ **Object memory** ("where did I leave my keys?"), opt-in and on-device only.
- ★ **Door and queue finder.** "Entrance at 2 o'clock, 8 steps." "Four people ahead of you."
- ★ **Cooking companion.** "Is the onion golden?" "The milk is about to boil over."

### Phase 4 (moonshot, 18+ months)
- **Ambient proactive companion.** "Your OTP arrived." "The parcel at the door is from Amazon."
- A personal memory graph, under user control.
- ★ **Live audio description for any screen.** Cricket scoreboards, Hindi on-screen text, silent scenes in OTT shows.
- ★ **Quiet safety mode.** A discreet haptic if someone stays close for several minutes. To be co-designed with women's-safety groups.
- **Platform partnerships** replace UI automation with official APIs.
- Global expansion to markets with similar app-accessibility gaps (Indonesia, Brazil, the Gulf).
- **Glimpse SDK** for Indian platforms facing RPwD Act compliance.

---

## 8. Technical design

### 8.1 Say: the intent layer
- **Voice Router (on device):** acoustic echo cancellation; ducking of TalkBack and TTS while the mic is open (this fixes the screen-reader echo problem); VAD; and a reflex grammar (stop, repeat, undo, SOS) that responds in under 200 ms and works offline.
- **`IntentInput` providers:**
  1. Wispr Flow WebSocket API, pre-warmed, with context
  2. Deepgram Nova-3 multilingual or Sarvam (Indic), plus a Gemini Flash-Lite cleanup prompt with the same dictionary and context
  3. On-device STT as the offline fallback
- **Speech profile (§3.5):** an encrypted on-device `SpeechProfile` holds the personal lexicon (contacts such as "Ravi bhaiya", medicines such as "Telma 40", landmarks, SKUs, plus confirmed *heard-as → meant* pairs), the in-context correction memory, and the accommodation settings. A `BiasingAdapter` per provider maps it onto that provider's mechanism: Wispr `dictionary_context`, cloud-STT keyterms, Android biasing strings, the few-shot block in the Gemini cleanup prompt, and later NeMo TurboBias phrase lists. Entries are ranked and capped per provider so biasing never over-fits.
- **Task Compiler:** an LLM with strict JSON-schema output, given preference memory as context, emits a **TaskSpec**:
  ```json
  {"intent":"grocery.order","provider":{"preferred":"zepto","user_locked":true},
   "items":[{"query":"milk","resolved":"Amul Taaza 1L","qty":2,"source":"memory"}],
   "delivery":{"address_ref":"home","deadline":"2026-11-26T07:00+05:30"},
   "payment":{"method":"upi_user_pin","cap_inr":600},"tier":"T2","ambiguities":["bread brand"]}
  ```
- **Latency targets:** button to mic open in under 80 ms; release to final text in 0.5–0.9 s (to be benchmarked); WRITE end to end in 1.0–1.8 s.

### 8.2 See: the perception stack
**Rule: continuous perception runs on the device, never continuous in the cloud.** The LLM is called on demand.

| Tier | What | Candidate models (pin versions at build time) |
|---|---|---|
| **0: on device** | Detection, open-vocabulary "find X", OCR (with Devanagari), currency, framing, offline describe | Ultralytics YOLO26-n/s; YOLOE-26; PP-OCRv5/v6 mobile, ML Kit fallback; a custom note and coin model; Gemma 4 E2B via LiteRT-LM; Depth Anything 3 Small plus ARCore depth for the hazard lab beta |
| **2: cloud** | Scene, document and reasoning snapshots; verifier second opinions; on-demand Live | Gemini Flash-Lite for snapshots and verification; Gemini Flash for documents and hard cases; Gemini Live in **sparse-frame mode** (frames sent only on request or scene change, sessions capped at ~2 min) |
| **1: self-hosted (Phase 2)** | Privacy tier, cost at scale, document specialist | Qwen-VL-class ~9B FP8 on vLLM; PaddleOCR-VL; Cloud Run L4 → GKE |

**Router table (summary):**

| Query | Latency | Route | Verifier / hard line |
|---|---|---|---|
| Currency | <500 ms | Tier 0 only | Two frames and both faces. Never decided by the VLM alone |
| Short text | <700 ms | T0 OCR → cloud | OCR and VLM must agree |
| "What's in front of me?" | <1.5 s | Flash-Lite snapshot → T0 offline VLM | T0 detector labels injected as grounding |
| Document | <3 s to first sentence | Flash | Verbatim spans come from OCR, not paraphrase |
| Medicine | <3 s | OCR plus VLM plus drug lexicon | Never infers a dosage. Disagreement → human |
| Traffic signal | — | (lab only) | **Never says "safe to cross"** |
| Absence claims ("no stairs") | — | — | The VLM is never allowed to assert absence |
| Private or offline | best effort | Tier 0 only | No frames leave the device |

**Privacy defaults:** faces and screens are blurred on the device before any upload, unless the question is about them. No image is retained beyond the request.

**Battery:** detectors duty-cycle with motion (IMU). A thermal state machine steps down model size and frame rate and *announces* it ("hazard detection reduced, phone is hot"). Degradation is never silent.

### 8.3 Do: the action agent
**Router:** `official API/MCP available` > `app installed on Android → on-phone agent` > `web flow → cloud browser (Phase 2)` > human.

- **Path A, official APIs/MCP:** Swiggy Instamart, Food and Dineout MCP (OAuth); Zomato MCP; Google APIs; BBPS via an aggregator (Razorpay or Setu); ONDC for the long tail. About 95%+ reliable with no terms-of-service risk.
- **Path B, on-phone agent:** an Android `AccessibilityService` declared with `isAccessibilityTool="true"`. It reads the **accessibility tree** first (a few hundred tokens), falling back to a cropped screenshot (1k+ tokens).
  - **How it navigates:** per-app versioned **skill packs** (search → add → cart → checkout). The LLM fills slots and handles recovery; it does not navigate free-form. Rule-based flows also carry lower Play-policy risk.
  - **Planner:** a cloud computer-use-capable model, not a Live model (Live does not support computer use).
  - **Session:** the user's own login, OTP, GPS and memberships. **No credentials leave the phone.**
  - **While it runs:** a distinct "agent is driving" earcon, one-gesture take-back, and focus restored afterwards.
- **Path C, cloud browser (Phase 2):** Playwright in disposable per-user gVisor containers on GCP, with a computer-use model (Gemini Flash computer use by default, Claude computer use for long, messy forms). **No stealth fingerprinting and no CAPTCHA farms.**
- **Resumable state:** "I lost network at checkout. Nothing was ordered. Resume?"

---

## 9. Trust and safety model

### 9.1 Action tiers (enforced by a deterministic policy engine, never by the LLM)

| Tier | Examples | Gate |
|---|---|---|
| **T0 Read-only** | Search, read, check order status | None |
| **T1 Reversible** | Add to cart, draft a reply, message a friend | One-line read-back plus a 3–30 s undo window |
| **T2 Spends money** | Place an order, pay a bill | **Fixed-template read-back from the live screen + an explicit "confirm" + the UPI PIN entered by the user** |
| **T3 Irreversible / identity** | Email the boss or HR, new payee, form submission, cancelling a policy | Read-back + confirm + a 5 s cooling pause + a second confirm phrase. Optional trusted contact |
| **T4 Never automated** | The UPI PIN, net-banking passwords, loans, changing the registered mobile number | The agent refuses and guides the user to do it themselves |

### 9.2 The read-back template (fixed wording, never improvised)
> "Ready to order from **Zepto**: **Amul Taaza 1 litre, two packs**; **Harvest Gold brown bread, one**. Items ₹212, handling ₹9. **A ₹15 tip was pre-selected and I removed it.** **Total ₹221**, to **Home, Flat 4B**, arriving in **11 minutes**. Say *confirm order*."

The total, item count, merchant and address are always read from **the screen at that moment**, using the checker model plus OCR, never from the plan. Any mismatch is spoken aloud before confirmation.

### 9.3 Money rails
- **The user always enters the UPI PIN** on the native NPCI pad. Glimpse says "PhonePe is asking for your PIN" and goes silent. The field is never logged or watched.
- **Login OTPs** may be auto-read with consent (SMS Retriever). **Payment OTPs** are entered by the user.
- **Caps:** per task (₹1,000 default), per day (₹3,000) and per merchant. Changing a cap is itself a T3 action.
- **UPI Reserve Pay / UPI Circle**, once generally available: a small pre-authorised mandate for "usual" orders, where NPCI enforces the cap.
- **The payee must come from saved billers or official sources, never from an inbound SMS, email or WhatsApp.**
- **Prompt-injection defence:** page content is untrusted, and the planner may only call tools listed in the TaskSpec.

### 9.4 Perception confidence
- Confidence comes from signals the model does not generate itself: detector score, detector–VLM grounding agreement (IoU), self-consistency across crops, OCR character confidence, and image quality.
- Spoken confidence ladder: *"That's a ₹500 note"* → *"It looks like ₹500. Turn it over to confirm"* → *"I can't tell. Move closer to the window."* An "unsure" earcon plays before low-confidence answers.
- **Ship gate:** 0 confident-wrong answers in the money and medicine classes on a held-out Indian eval set (5k frames, built in weeks 1–6).

### 9.5 Audit and accountability
- An append-only, hash-chained log of each TaskSpec, its actions, encrypted screenshots (kept on the device for 30 days), the confirmation audio and the receipt.
- The user can ask "What did you buy last week?"
- A **public error log and changelog**, because trust in this community travels through WhatsApp groups.

---

## 10. Privacy and compliance

- **Google Play accessibility policy (Jan 2026):** using the AccessibilityService for autonomous "initiate, plan and execute" behaviour is banned, *except* for verified accessibility tools whose autonomy serves users with disabilities. **The application goes in during week 0**, supported by NGO letters. Before relying on the exemption, confirm the English policy text or get written guidance from Play.
- **India DPDP Act 2023 and Rules 2025:** consent-manager rules apply from 13 Nov 2026, and most obligations from **13 May 2027**. Disability data plus camera frames make us likely to face heightened scrutiny. Built in from day 0:
  - no frame retention by default
  - on-device redaction
  - granular consent
  - GCP India regions
  - a DPO and a DPIA before May 2027
- **GDPR (global phase):** health and biometric data are Article 9 special categories. That requires explicit consent and a DPIA.
- **Third-party processors:** banking, UPI and OTP screens are never sent to any third party. Wispr Flow is used only with Privacy Mode (zero retention) requested.
- **RPwD Act 2016:** this is our legal framing. The user operates their own account through an assistive tool on their own device, the same legal shape as a screen reader. Pursue accessibility partnerships with Zepto, Blinkit, Swiggy and IRCTC early.

---

## 11. Unit economics

Target COGS: **under ₹40/MAU/month on the free tier** and **under ₹100 on Plus**. All figures are estimates to be replaced by week-1 metering.

| Component | Median user / month | Notes |
|---|---|---|
| Tier 0 on device | ₹0 | Detectors, OCR, currency, offline VLM gists |
| Vision snapshots and documents (Flash-Lite, escalations to Flash) | ~₹40 | ~450 snapshots, 45 escalations, 10 documents (Kenji, at 2027 Flash prices) |
| Gemini Live, sparse-frame | ~₹26–70 for 10 min | **The dominant cost.** Each turn re-bills the accumulated context. **Free tier: 3 min/month** |
| Agent tasks | ~₹10–30 | Accessibility tree before pixels. ~₹0.5–2 per API/MCP task |
| Voice (`IntentInput`) | ~₹15–70 | On-device STT for commands; cloud STT plus cleanup for compose. Wispr API pricing unknown, so negotiate |
| **Median total** | **≈ ₹90–200 uncapped** | **The free tier needs caps** (Live minutes, cloud compose minutes, 10 agent tasks a month) to reach ≈ ₹40 |

- Continuous Live at 30 min/day would cost **$15–90/user/month**. That is rejected.
- Self-hosting an L4 breaks even at roughly 2.5k median MAU.
- Gemini Flash list prices are reported to double on 1 Jan 2027. Verify this, because it strengthens the case for self-hosting at scale.

---

## 12. Business model and go-to-market

1. **Free forever:**
   - look and read (on-device plus capped cloud)
   - Screen Sight
   - UPI guardian and currency counter
   - 10 agent tasks a month
   - capped compose

   We can't charge for what Google gives away.
2. **Glimpse Plus, ₹149/mo or ₹1,299/yr:** unlimited agent tasks, more Live and compose, priority human fallback, more languages.
3. **B2B2C sponsorship, the main revenue engine:**
   - **CSR** (Companies Act §135): "Sponsor 1,000 blind users' independence for a year", pitched to banks, telcos and quick-commerce companies.
   - **NGO distribution:** NAB, Blind Relief Association (the Torchit "Jyoti AI" precedent shows this channel works), Saksham, Xavier's Resource Centre, Enable India.
   - **Government:** ADIP lists the "accessible smartphone" as an aid, and states run free-smartphone schemes. Get Glimpse pre-installed on scheme phones (ceiling norms to be verified with DEPwD).
4. **Platform partnerships:** accessibility deals with quick-commerce companies, banks and IRCTC under RPwD pressure. We get official APIs; they get compliance. **No partner can ever pay to influence the agent's choices.**
5. **Employers (Phase 3):** the workplace desktop agent.

---

## 13. Success metrics

**North Star: Weekly Independent Tasks Completed (WITC)**, the number of tasks per active user per week completed end to end without sighted help. A task counts when the user confirms "Did that work?" or when an order or payment succeeds.

| Guardrail | Target |
|---|---|
| Unconfirmed spends | **0** |
| Critical error rate (wrong item paid for, wrong medicine read, wrong amount) | < 0.5% of tasks |
| Wrong-item orders | < 0.1% |
| Confident-wrong rate, money and medicine classes | 0 on the eval set |
| Human-fallback rate | Tracked; should fall over time |
| D30 retention | ≥ 40% |
| COGS per MAU | < ₹40 (free tier) |
| Phase 1 exit | WITC > 2 per week, critical error rate < 0.5% |
| Speech-profile false insertions | ≤ 1% of utterances (boosted term appears when not said) |

Voice-specific: edits after dictation, seconds to a correct sent message, and seconds spent listening to verify.

---

## 14. Delivery plan (12 weeks)

| Weeks | Work |
|---|---|
| **0** | Play accessibility-tool application. NGO partner LOI. Recruit the paid co-design panel (8 people). Instamart MCP and BBPS sandbox access |
| **1–2** | **Experiments:** the Wispr Flow bake-off (§3.4); a metered Gemini Live session (resolves the cost dispute); a model ID and pricing table pinned from official pages; an accessibility-tree audit of Zepto vs Blinkit (pick one); 20 user interviews; a TalkBack typing-speed baseline |
| **3–8** | Build M1–M8. Nightly eval harness (200 agent tasks × 5 phones). Vision eval set (5k frames) |
| **9–12** | Closed beta with 100 users through the NGO. Weekly panel sessions. Error log public from day 1 of the beta |
| **Parallel** | Hazard-detection lab beta with O&M instructors (data collection only, unmarketed) |

---

## 15. Risks and kill criteria

### Top risks

| # | Risk | Mitigation |
|---|---|---|
| 1 | Google ships free agentic accessibility in Gemini or TalkBack | Move fast in India-specific flows. Own the trust layer and fallback, and NGO and government distribution. Stay model-agnostic. Fallback: become the India skill and trust layer on top of Google |
| 2 | Play rejects the accessibility-tool verification | Week-0 application; document the disability use case; NGO letters; rule-based skill packs. Fallback: API/MCP-only verticals |
| 3 | Quick-commerce apps change their UI or block automation | Versioned skill packs, VLM self-healing, nightly regression runs, partnership track |
| 4 | A hallucination harms someone (money, medicine, roads) | No navigation claims; fixed read-back from the screen; user-entered PIN; spoken confidence; human verification; incident-response process |
| 5 | COGS exceeds ability to pay | On-device first; tree before pixels; capped Live; a per-user cost dashboard from day 1 |
| 6 | Wispr Flow or Gemini changes price, deprecates a model or changes policy | `IntentInput` and model abstractions; a second vendor ready for each; evals that let us swap within 24 h; never hard-code preview models |
| 7 | DPDP non-compliance | No retention, India region, consent flows, DPO and DPIA before May 2027 |
| 8 | Conflicts with TalkBack (focus stealing, double speech, Flow transcribing TalkBack) | Blind engineers and testers in the core team; test on Samsung, Xiaomi and Realme skins; mandatory ducking and AEC |
| 9 | Scope creep ("the best project humankind has ever seen") | WITC is the only roadmap filter. One job at 95% beats twenty at 70% |
| 10 | Distribution and trust for a startup | Co-design panel, NGO partners, community ambassadors, free core features, public error log |
| 11 | Biasing inserts a boosted word that wasn't said (e.g. a medicine or payee name) | Ranked, capped lexicons; confirmed-only learning; a false-insertion metric with a 1% ship gate; any money, medicine, payee or contact slot touched by a substitution is always read back (§9) |
| 12 | Speech data from users with disabilities is highly sensitive | L0–L2 keep no raw audio; L3 is opt-in, India-region, per-user, deletable; covered by the DPIA (§10) |

### Kill criteria (pivot signals)
1. By week 12, fewer than **85%** of scripted reorders succeed on the chosen app across 5 phones. **Pivot** to Screen Sight only, as an accessibility-repair layer.
2. Fewer than **30%** of beta users reach WITC ≥ 2 by week 4 of the beta. We picked the wrong job.
3. COGS stays above **₹100/MAU** after optimisation, with no sponsor to cover it.
4. Play or the target apps block us with no partner path within 3 months. **Pivot** to API-only verticals (bills, government).
5. Google or Be My Eyes ships equivalent free agentic ordering in Indian apps with Hinglish, *and* our panel prefers it head to head. **Pivot** to a B2B accessibility-agent SDK or an RPwD audit service.

---

## 16. Open questions

1. **Wispr Flow:** API price, real latency, Hinglish accuracy, and willingness to partner. Resolved by the week-1 bake-off and a commercial conversation.
2. **Gemini Live real cost per minute** with sparse frames. Dev and Kenji's estimates differ, so run a metered test.
3. **Exact model IDs and prices.** The agents' sources conflict on Gemini 3.x Live/Flash IDs, deprecations and the 2027 price change. Pin everything from the official model and pricing pages at build time.
4. **Play exemption wording.** Get the English policy text or written guidance.
5. **Zepto vs Blinkit:** which has the more workable accessibility tree?
6. **ADIP and state-scheme ceilings and procurement path** (DEPwD).
7. **Aira pricing and the MANI app's capabilities** (both cited from memory or low-authority sources).
8. **Speech-profile research to verify before build:** the TurboBias / TurboBias 2.0 results on our Indic and Hinglish data; whether the Wispr Flow `dictionary_context` size limit fits a ranked 100-entry lexicon; Android biasing-string limits per OEM; and an NGO partner for the consented atypical-speech cohort.

---

## 17. Decision log (from the agent discussion)

Agents: **Meera** (lived experience and accessibility), **Arjun** (voice and Wispr Flow), **Kenji** (vision and ML), **Sofia** (agentic actions), **Dev** (strategy and red team).

| # | Decision | Meera | Arjun | Kenji | Sofia | Dev | **Resolution** |
|---|---|---|---|---|---|---|---|
| D1 | Wispr Flow's role | Swappable provider; MVP without | **Intent layer ships in the MVP; Flow is default if it wins the bake-off** | Swappable provider | Swappable provider (compose) | Swappable provider + `IntentInput` + bake-off | **The intent layer is core. Flow is integrated from week 1 as a bake-off provider and promoted on data** (§3) |
| D2 | Action agent | API → on-phone | API → on-phone | On-phone + API | **API → on-phone; cloud browser out of the MVP** | API → on-phone | **Unanimous: API/MCP first, on-phone second, cloud browser in Phase 2** |
| D3 | Vision mode | Push + on-device watch + Live on demand | Push + Live on demand | Push + sparse Live | Push + Live on demand | Push + Live on demand | **Unanimous: push-to-look; continuous only on the device; Live time-boxed** |
| D4 | Hazards in the MVP | No (silence trap) | Yes, limited earcons | No (lab beta) | No | No | **4–1: lab beta with O&M only; public in v2** |
| D5 | Hardware | Phone in hand; mount optional | Phone + mount + bone conduction | Phone + mount | Phone | Phone; mount optional | **Phone. Chest mount and bone conduction recommended, not required** |
| D6 | Wedge | "Doing and trust" | "Doing and writing" | "Trusted doing" | "Never spends a rupee you didn't hear" | "Does the errand, tells the truth" | **"Glimpse does the errand… tells you the truth before a single rupee moves."** |
| D7 | Cuts | Live companion, CAPTCHA reading | Live companion, 3rd gesture | Visual memory | CAPTCHA auto-solve | Visual memory and faces, CAPTCHA | **All adopted** |
| D8 | Speech differences *(founder decision, after the discussion)* | | | | | | **Add §3.5 "Speak your way": personal lexicon with token biasing, in-context correction memory and accommodations in the MVP; NeMo TurboBias self-hosting in Phase 2; per-user LoRA only in Phase 3, and only if measured gaps remain** |

**Factual corrections the discussion made:**
- **UPI guardian:** a QR's `pn` payee name can be spoofed, so the guardian reads the PSP's verified name instead.
- **Live cost:** Live re-bills the accumulated context every turn, so per-minute list rates understate the real cost.
- **Guided Vision:** a Gemini Live mode that can be opened from TalkBack, not a TalkBack feature; built with Aira.
- **Live and computer use:** Gemini Live does not support computer use, so the agent planner is a separate model.
- **OTPs:** login OTPs may be auto-read with consent; payment OTPs and the PIN may not.

---

## Appendix A: Key sources

- Wispr Flow API: https://api-docs.wisprflow.ai/websocket_api · billing: https://api-docs.wisprflow.ai/usage_billing · multilingual: https://docs.wisprflow.ai/articles/3191899797-use-flow-with-multiple-languages · privacy mode: https://docs.wisprflow.ai/articles/6274675613-privacy-mode-data-retention · Android launch: https://www.techcrunch.com/2026/02/23/wispr-flow-launches-an-android-app-for-ai-powered-dictation/ · India: https://techcrunch.com/2026/05/09/voice-ai-in-india-is-hard-wispr-flow-is-betting-on-it-anyway/
- Guided Vision: https://blog.google/innovation-and-ai/products/gemini-app/guided-vision-gemini-live/ · https://mixed-news.com/en/gemini-live-guided-vision-android-launch-aira/
- Gemini Live sessions: https://ai.google.dev/gemini-api/docs/live-api/session-management · pricing: https://aistudio.google.com/docs/pricing · computer use: https://ai.google.dev/gemini-api/docs/computer-use
- Google Play accessibility policy: https://support.google.com/googleplay/android-developer/answer/10964491 · https://developer.android.com/newsletter/play-monthly/2026/content/january
- Android intelligent OS / Gemini UI automation: https://android-developers.googleblog.com/2026/02/the-intelligent-os-making-ai-agents.html
- Swiggy MCP: https://mcp.swiggy.com/builders/docs/start/what-is-swiggy-mcp/ · Zepto Café MCP: https://analyticsindiamag.com/ai-news-updates/zepto-cafe-now-lets-you-order-via-ai-models
- UPI agentic payments pilot: https://razorpay.com/newsroom/razorpay-npci-and-openai-come-together-to-launch-agentic-payments-ushering-in-ai-driven-commerce-at-national-scale/
- Web-agent reality check: https://arxiv.org/html/2504.01382v4
- NVIDIA context biasing. CTC word spotter: https://arxiv.org/pdf/2406.07096 · TurboBias (GPU phrase boosting): https://arxiv.org/pdf/2508.07014 · TurboBias 2.0 (streaming): https://arxiv.org/pdf/2608.21343 · NeMo word boosting: https://docs.nvidia.com/nemo/speech/latest/asr/asr_customization/word_boosting.html
- In-context personalisation for dysarthric speech (MetaICL / "Universal Personalizer"): https://arxiv.org/html/2509.15516v2 · ICL adapts ASR to speakers and varieties: https://arxiv.org/html/2505.14887v1
- LoRA and personalised fine-tuning for dysarthric ASR: https://arxiv.org/pdf/2505.12991 · idiosyncratic vs normative models: https://arxiv.org/html/2509.16718v1
- Delhi HC notice to Swiggy and Zepto: https://inc42.com/buzz/hc-notice-to-swiggy-zepto-over-unfriendly-apps-for-visually-impaired
- DPDP Rules timeline: https://www.legal500.com/firms/237811-saga-legal/c-india/news-and-developments/the-privacy-timer-starts-now-analysing-the-dpdp-rules-and-its-18-month-countdown
- Cloud Run GPU pricing: https://cloud.google.com/run/pricing
- Meta Wearables Device Access Toolkit known issues: https://wearables.developer.meta.com/docs/knownissues

The full source lists are in each agent's document under [`docs/discussion/`](discussion/README.md). Several model and version facts (YOLO26, Qwen3.5, Gemini 3.x IDs, 2027 pricing) came from the agents' web research and **must be re-verified at build time**.
