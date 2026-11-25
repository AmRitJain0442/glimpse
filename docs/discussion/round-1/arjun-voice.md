# Round 1 — Arjun (Voice & Wispr Flow Lead)

> **Thesis:** Wispr Flow should not be the star feature. It should be the **invisible keyboard**: the layer that turns a blind person's messy, multilingual speech into clean, intent-faithful text in every app they use. The star is what that makes possible, which I call **"speak once, act everywhere."** Plain voice commands can't fill this role, because a blind user's real bottleneck isn't *issuing commands*. It's *authoring text* and *checking it without sight*.

---

## 1. What Wispr Flow actually is (verified 2026-11-25)

| Fact | Status | Source |
|---|---|---|
| Native on **Mac, Windows, iOS (keyboard, since Jun 2025), Android (floating bubble over any app, since 23 Feb 2026; no keyboard swap)** | Verified | [TechCrunch Android](https://www.techcrunch.com/2026/02/23/wispr-flow-launches-an-android-app-for-ai-powered-dictation/), [Wispr changelog](https://roadmap.wisprflow.ai/changelog/wispr-flow-is-now-live-on-android-robotrocket), [TechCrunch iOS](https://techcrunch.com/2025/06/03/wispr-flow-releases-ios-app-in-a-bid-to-make-dictation-feel-effortless/) |
| **Public developer API exists**: WebSocket (recommended) + REST, API-key or client-side JWT auth, "Warm Up" endpoint for latency, OpenAPI specs | Verified | [api-docs.wisprflow.ai](https://api-docs.wisprflow.ai/llms.txt), [WebSocket API](https://api-docs.wisprflow.ai/websocket_api) |
| API takes **16 kHz mono int16 PCM, base64, ~1 s chunks**. Optional **context**: `app{name,type: email/ai/other}`, `dictionary_context`, user names, `textbox_contents{before,selected,after}`, **`screenshot`**, `content_text/html`, **`conversation{participants,messages}`**, `language[]` | Verified | [WebSocket API](https://api-docs.wisprflow.ai/websocket_api) |
| API billing is **usage-token based, payment via Developer Platform, "details in your contract"**. **No public rate card, no dashboard rate limits** | Verified (pricing opaque) | [Usage & Billing](https://api-docs.wisprflow.ai/usage_billing) |
| Docs say interim results arrive "roughly every 30 seconds," so this is **not a word-by-word streaming partials API**. The final text arrives after `commit`. No numeric latency is published | Verified, needs a benchmark | [WebSocket API](https://api-docs.wisprflow.ai/websocket_api) |
| Consumer: personal dictionary (auto-learns from your corrections), snippets, per-context **Styles** (personal/work/email/other), whispered speech recognized | Verified | [Features](https://wisprflow.ai/features), [Developers page](https://wisprflow.ai/developers) |
| **Command Mode** (rewrite/draft/search by voice) is experimental. Full support on Mac/Windows only. **On iOS, "editing text in place is not currently working."** Paid plans only | Verified | [Command Mode docs](https://docs.wisprflow.ai/articles/4816967992-how-to-use-command-mode) |
| **Hinglish** is a dedicated mode you must select by hand, not auto-detected. Cleanup keeps the code-mix. Per the docs, mixed-language speech is "less reliable." Other Indic languages are on a roughly 12-month roadmap | Verified | [Multilingual docs](https://docs.wisprflow.ai/articles/3191899797-use-flow-with-multiple-languages), [TechCrunch India](https://techcrunch.com/2026/05/09/voice-ai-in-india-is-hard-wispr-flow-is-betting-on-it-anyway/) |
| India pricing is ₹320/mo on an annual plan vs $12/mo globally. India is the #2 market, with 14% of installs | Verified | [TechCrunch India](https://techcrunch.com/2026/05/09/voice-ai-in-india-is-hard-wispr-flow-is-betting-on-it-anyway/) |
| **Cloud only, no offline/on-device mode.** "Privacy Mode" means zero retention, and it is *off by default* | Verified | [Privacy Mode docs](https://docs.wisprflow.ai/articles/6274675613-privacy-mode-data-retention), [Enterprise privacy](https://wisprflow.ai/enterprise-privacy) |
| Screen readers tested: VoiceOver (Mac/iOS), NVDA/JAWS, TalkBack, **with documented gaps** (unlabeled dictation control while processing on iOS, inaccessible Flow Bar menu rows on Mac, older Windows dialogs). An AppleVis user reports **Flow transcribing VoiceOver's own speech into the output** | Verified (anecdote flagged) | [A11y docs](https://docs.wisprflow.ai/articles/3941699399-keyboard-and-screen-reader-accessibility-in-wispr-flow), [AppleVis thread](https://applevis.com/comment/209684) |

**Bottom line:** the integration path is real. We don't have to scrape a consumer app. We can call Flow's API directly from Glimpse and feed it context that Glimpse uniquely has: what's on screen (screenshot plus accessibility tree), who the user is talking to, and their personal vocabulary. The risks are opaque pricing, no offline mode, no true streaming partials, and immature Indic coverage beyond Hinglish.

---

## 2. "Why not just voice commands?" — the rigorous answer

There are three different voice jobs that people lump together:

| Layer | Job | Input shape | Output | Best tool |
|---|---|---|---|---|
| **(a) Dictation / intent capture** | Turn rambling, self-correcting, code-switched speech into the text the user *meant* | Open-ended, 3–90 s, full of "um, no wait, Thursday, not Friday" | Clean text in the right register, script and spelling | **Wispr Flow API** (fallback: a Flow-grade layer we build) |
| **(b) Command parsing / routing** | Map an utterance to an action plus slots | Short, from a fixed set | `{intent, slots}` | Tiny on-device grammar for *reflexes*. LLM function-calling (Gemini Flash) for everything else |
| **(c) Real-time conversation** | Talk *with* a model about a live scene | Turn-taking, barge-in, video | Speech | **Gemini Live API** |

Plain voice commands (layer b alone) fail blind users for three reasons.

1. **The command-grammar products assume sight.** Apple Voice Control and Google Voice Access are excellent tools for *motor*-impaired users, and their core trick is "show numbers / tap 7." That grammar depends on seeing the screen. A blind user can't say "tap the blue button" because they don't know the button exists, so a grammar-based approach collapses back to the screen reader's linear swipe model.
2. **Most of what users want to "do" is really "write."** Think of a WhatsApp reply to Amma, a complaint to the society secretary, a Zepto search for "that Amul lactose-free one," a job-portal form, the reason for a leave request. On a touchscreen with VoiceOver or TalkBack, typing is painfully slow even for experts, and braille screen input has a steep learning curve. A command system can't express "tell her I'll be late, around 8, and ask if she needs anything from the market," but a dictation layer can.
3. **For blind users, correcting errors costs far more than for sighted users, and this is the decisive point.** A sighted user glances at a dictation error and fixes it in a second. A blind user has to *listen to the whole thing back*, find the error by ear, move the cursor character by character, and fix it. A system with 92% accuracy that a sighted person finds "fine" is exhausting for a blind person. So the value of Flow-grade accuracy plus cleanup (removing fillers, applying self-corrections, spelling names right from the dictionary, punctuating, choosing the register) is **multiplied** for our users. Every point of word-error rate (WER) we remove saves minutes of linear listening.

**Where Flow is NOT the right tool:**
- **Live scene Q&A and navigation** ("what's in front of me?", "is the signal green?"). These need full-duplex audio and video with barge-in, which is a job for Gemini Live, not Flow. Flow has no streaming partials and no vision reasoning.
- **Reflex commands** (stop, repeat, louder, undo, SOS, "where am I"). These must take under 200 ms and work offline, which rules out a cloud round trip.
- **Offline or poor-network situations** (metros, basements, rural areas). Flow is cloud only.
- **Secrets.** UPI PINs, OTPs and passwords must never pass through *any* voice layer.

---

## 3. Architecture: Flow as the universal input/intent layer

```
 [HW button / Action Button / AirPods / BLE clicker / glasses]
        │  gesture decides MODE (explicit > magic routing)
        ▼
 ┌───────────── Glimpse Voice Router (on device) ─────────────┐
 │ AEC + ducking of TalkBack/VoiceOver/TTS while mic open     │
 │ On-device VAD + reflex grammar (Vosk/whisper.cpp tiny)     │
 └──┬───────────────────┬─────────────────────┬───────────────┘
    │ WRITE (hold)       │ DO (double-tap-hold)│ LOOK/TALK (tap)
    ▼                    ▼                     ▼
 Wispr Flow WS API    Flow API → clean text  Gemini Live
 + context:           → Gemini Flash          (audio+video,
   screenshot,          function-calling       barge-in)
   a11y-tree text,     → TASK SPEC (JSON)
   textbox before/     → read-back + confirm
   after/selection,    → Computer-use agent
   conversation,         (browser/phone)
   dictionary (meds,
   contacts, places)
    ▼
 Inject into focused field (Android AccessibilityService
 ACTION_SET_TEXT / iOS custom keyboard / desktop paste)
 → read-back via the user's own screen reader voice
```

**Key design choices (strong opinions):**

1. **Explicit modes beat automatic routing.** If an utterance meant as dictation gets treated as a command and sends a message, the blind user can't see what went wrong. Three gestures and three distinct earcons make the mode unambiguous. An LLM-based router can still catch mistakes ("that sounded like a command, do you want me to do it?").
2. **Glimpse feeds Flow context nobody else can.** Flow's API accepts `screenshot`, `textbox_contents` and `conversation`. Glimpse already captures the screen and accessibility tree for its agent, so every dictation knows which app it's in, who the user is replying to, and what's already written. That makes Flow's output much better than its own consumer app can manage on Android, where it only sees the field.
3. **Speak once, act everywhere.** In DO mode, Flow's cleaned text goes to Gemini Flash, which emits a **task spec**. Example: `{goal:"grocery_order", merchant:"zepto", items:[{q:"Amul Taaza 1L", n:2},{q:"brown bread", brand_pref:"usual"}], constraints:{deliver_by:"20:00", max_total:400}, confirm_policy:"T2"}`. Glimpse reads the spec back in one sentence, the user says "yes," and the computer-use agent executes. Cleaning the speech *before* parsing it is what makes the agent reliable, because the self-corrections have already been applied.
4. **An `IntentInput` abstraction that mirrors Flow's context schema.** Behind it sit three providers: (i) **Wispr Flow API** as the primary, (ii) a **Flow-grade fallback** using Deepgram Nova-3 multilingual streaming (Hindi code-switching, under 300 ms streaming; [Deepgram](https://deepgram.com/learn/model-comparison-when-to-use-nova-2-vs-nova-3-for-devs)) or **Sarvam Saaras** for Indic languages ([Sarvam pricing](https://docs.sarvam.ai/api/pricing)), followed by a Gemini Flash-Lite cleanup prompt with the same dictionary and context, and (iii) **offline on-device** recognition (Android on-device speech or whisper.cpp small) for reflexes and network loss. We A/B test providers on WER and *edits-after-dictation*, which is the metric that actually matters.
5. **Partnership, not dependency.** Wispr is pushing hard in India (two in-house linguistics PhDs, an Indic roadmap, a goal of ₹10–20/mo pricing). We should pitch them on an accessibility partnership: volume pricing, Privacy Mode on by default for our users, early access to Tamil/Marathi/Bengali, and a fix for the screen-reader echo bug. Users who already run Flow system-wide on desktop can keep using it, and Glimpse never fights it.

---

## 4. Voice-first features (14)

1. **Compose anywhere.** Hold to speak into any focused field (WhatsApp, Gmail, IRCTC, a job portal). Flow cleans it up, Glimpse inserts it and reads back a summary, then reads it verbatim if the user asks.
2. **Conversation-aware replies.** Glimpse reads an incoming message. The user says "tell her I'll be late, around 8." Flow gets the thread as `conversation` context and writes the reply in *her* register and language (Devanagari Hindi for Nani, crisp English for the manager). Each contact gets its own style, building on Flow's Styles.
3. **Voice editing with no cursor gymnastics.** "Change Thursday to Friday," "delete the last line," "make it politer." We implement this on top of the API using `selected_text` and `before_text`/`after_text`, because Flow's own Command Mode doesn't edit in place on iOS.
4. **Spell-check by ear.** "Spell the email address" or "spell her name" reads tricky tokens letter by letter using phonetic cues ("R for Ravi"). This fixes the asymmetric cost of correction.
5. **Inaccessible form filler.** The agent reads an unlabeled or CAPTCHA-free form from the screenshot and asks *conversational* questions ("What's your PAN? Your address as on Aadhaar?"). The user answers in messy speech, and Flow normalizes the dates, PIN codes and capitalization before filling the fields.
6. **Personal lexicon auto-sync.** Contacts ("Ravi bhaiya," "Dr. Iyer"), medicines ("Telma 40," "Glycomet GP2"), pharmacies, landmarks ("near Hanuman mandir, gali number 3"), and favorite Zepto/Blinkit SKUs are pushed into `dictionary_context` on every request, so names come out right the first time.
7. **Whisper mode in public.** Speak barely above a breath on a bus or in an office. Flow handles whispered speech. Read-back goes only to earbuds or bone conduction, and Glimpse refuses to speak sensitive content through the loudspeaker.
8. **Long-form writing.** Cover letters, exam answers (with scribe-mode audit logs), and blog posts can be dictated in paragraphs, with "read me paragraph 2" and "move that above" navigation.
9. **Search query shaping.** A rambling request ("that movie, Shah Rukh, the one with the hockey team") becomes a precise query and gets searched. Results are summarized, not read out as ten blue links.
10. **Spoken life-logging to structured data.** "Sugar 142 fasting, took Glycomet" becomes a health-log row, "Gave Raju 500 for milk" becomes a ledger entry, and "remind me to call the bank after lunch" becomes a reminder.
11. **Photo captions and alt text.** The user photographs a cake for the family group, Glimpse describes it, and the user dictates "add: made it myself, first try." This is outbound accessibility: blind users sending rich content.
12. **Voice snippets.** "My address," "my UPI ID," "my disability certificate number" each expand in full. Secrets are hard-excluded from snippets.
13. **OCR correction by voice.** "The bill says 450, not 540" makes the agent fix its extracted field before it pays.
14. **Undo journal.** Every action the agent takes is logged in speakable form ("undo the last three"). Where an app allows it, undo is real, for example WhatsApp's delete-for-everyone within its time window.

---

## 5. Interaction grammar

**Triggers (one-handed, because the other hand holds a cane):**
- **Android:** an AccessibilityService key-event filter on **long-press volume-down** (with an escape hatch so normal volume control still works), plus BLE clickers and headset buttons.
- **iOS:** apps can't capture volume keys, so we use the **Action Button** (iPhone 15 Pro and later) via a Shortcut/App Intent, Back Tap, AirPods stem press-and-hold, or a ₹300 BLE shutter clicker.
- **Glasses** (Meta Ray-Ban and similar): the temple button.

| Gesture | Mode | Earcon |
|---|---|---|
| Hold | WRITE (dictate into focused field) | Soft rising "pen" tone |
| Double-tap then hold | DO (command → task spec) | Two-note "go" chime |
| Single tap | LOOK/TALK (Gemini Live) | Camera "shutter" click |
| Triple tap | STOP everything / panic hush | Low thud |

**Rules:**
- **Duck the screen reader.** While the mic is open, Glimpse pauses its own TTS and asks TalkBack/VoiceOver to be silent, with AEC enabled. This directly fixes the reported bug where Flow transcribes VoiceOver's speech.
- **Barge-in.** Any button press or user speech instantly kills TTS. Gemini Live supports native barge-in, and we mirror that behavior for read-backs.
- **Confirmation tiers:**
  - T0, no confirmation: describe or read.
  - T1, implicit: send a message, with a one-line read-back and a 3 s "say stop" window.
  - T2, explicit "yes": purchases, deletes, anything over a ₹ threshold.
  - T3, out-of-band: UPI PIN or OTP entered by the user on the native keypad. Never by voice, never by the agent.
- **Read-back defaults.** Summary first ("Reply to Priya, 2 sentences, says you'll be late by 8"), then "read exactly" for verbatim and "spell it" for letter by letter.
- **Undo.** "Undo" within 10 s reverts the last insert or action. "What did I just do?" replays the journal.
- **Privacy.** "Private" before any utterance forces earbud-only output and Flow Privacy Mode. If Glimpse hears ambient voices or detects that no headset is connected, it whispers a warning before reading anything sensitive.

---

## 6. Latency and cost budget

**Latency (targets, to be measured in week 1, since Flow publishes no numbers):**

| Step | Target | Notes |
|---|---|---|
| Button → earcon + mic hot | < 80 ms | Local, pre-warmed audio session |
| Speech streaming | concurrent | 1 s PCM chunks over a pre-warmed Flow socket (Warm Up API) |
| Release → Flow final text | 500–900 ms | **Unverified**, benchmark against Deepgram + Flash-Lite cleanup |
| DO: text → task spec (Gemini Flash-Lite) | 300–600 ms | Function calling, cached system prompt |
| Read-back first audio | 150–300 ms | Streaming TTS, or the user's own screen-reader voice |
| **WRITE total (release → hearing it)** | **≈ 1.0–1.8 s** | Acceptable for composition |
| Reflex commands (stop/repeat/undo) | < 200 ms | On-device only |
| LOOK/TALK first response | < 1 s target | Gemini Live. Third-party gateways report about 2 s on some models, and there's a [known latency creep in long sessions](https://discuss.ai.google.dev/t/gemini-live-api-native-audio-response-latency-gradually-increases-during-long-sessions/115508), so rotate sessions |

**Cost per heavy user per day** (assumptions: 15 min dictation, 20 min Live with about 5 min model speech, 20 agent tasks):

| Component | Est. $/day | Basis |
|---|---|---|
| Flow API, 15 min | ~$0.05–0.15 | **Assumption**: no public rate card ([billing](https://api-docs.wisprflow.ai/usage_billing)). Consumer Pro is $12/mo globally, ₹320/mo in India |
| Fallback: Deepgram Nova-3 multilingual, 15 min | ~$0.14 | ~$0.0092/min streaming ([Soniox comparison](https://soniox.com/pricing/stt/soniox-vs-deepgram)) |
| Fallback: Sarvam STT, 15 min | ~$0.09 | ₹30/hr ([Sarvam docs](https://docs.sarvam.ai/api/pricing)) |
| Cleanup and task specs (Gemini Flash-Lite) | ~$0.01 | Short prompts, cached |
| Gemini Live, 20 min in + 5 min out | ~$0.19 + video frames | ~$0.005/min in, ~$0.018/min out (third-party estimate, [Cekura](https://www.cekura.ai/blogs/gemini-live-api-pricing)). Verify against Google's pricing page; 2.5 native-audio previews are being deprecated Nov/Dec 2026 |
| **Total** | **≈ $0.30–0.45/day → $9–13/mo heavy; ~$2–4/mo median** | |

This implies a free tier for median users (government and NGO subsidies, plus CSR from Wispr and Google) and a ₹299–499 "Glimpse Plus" plan. It also means we must negotiate Flow's API price. If Flow costs more than about $0.008/min, our own Flow-grade fallback becomes the default for Indic users, and Flow stays primary for English, Hinglish and long-form writing.

---

## 7. Where I disagree

- **With the founder:** Don't market Flow as the hero, and don't build a product whose existence depends on a closed vendor's unpublished pricing. Market the outcome ("write and act anywhere, by voice, without ever proofreading by ear") and keep providers swappable behind `IntentInput`.
- **With pure-agent thinking:** Plain voice commands do still matter. A small offline reflex grammar is a *safety* feature. "STOP" must work in a tunnel.
- **With "voice everything":** Blind power users love their screen readers and braille displays. Glimpse must insert text through standard accessibility APIs so that VoiceOver/TalkBack/NVDA and braille keep working, and every voice feature must have a gesture or braille equivalent.

**Week-1 experiment:** 10 blind users each dictate 30 real messages in English, Hinglish and Hindi through (a) Gboard voice typing, (b) Flow, (c) Flow plus Glimpse context, and (d) Deepgram plus Flash-Lite. We measure WER, **edits-after-dictation**, **seconds of listening spent verifying**, and task completion. That data decides the star of the show, not our opinions.
