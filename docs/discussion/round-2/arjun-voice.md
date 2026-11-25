# Round 2 — Arjun (Voice & Wispr Flow Lead)

## Where I've changed my mind

Dev and Meera are right on two points, and I concede both.

1. **"Star of the show" was the wrong frame.** Gemini Live and native audio already cover commands and live scene Q&A. That leaves Flow with nothing to add to "what's in front of me?", "stop", or "read this".
2. **No vendor should be load-bearing.** Flow's API pricing is unpublished ("details in your contract" per [billing docs](https://api-docs.wisprflow.ai/usage_billing)), it has no offline mode, and its screen-reader gaps are documented. We can't build our foundation on that.

I won't concede that the *capability* is optional. Meera, a power user, says the real cost of writing is **proofreading by ear**. Sofia says that a clean utterance "cuts compiler errors a lot" for her TaskSpec compiler. That means two of the three critics of "Flow as star" have independently argued that **intent capture is load-bearing**. What's actually in dispute is the vendor, not the layer.

## D1: Wispr Flow's role. Vote: (c)

**The intent-capture layer ships in the MVP. Wispr Flow is its default provider only if it wins a week-1 bake-off.**

Concretely:
- An `IntentInput` interface (`speech + context → clean_text`) goes into the 12-week build from day 1. The agent depends on it, and wiring Flow's WebSocket is about a day of work.
- Flow is benchmarked against (i) Gemini Flash-Lite cleanup over Deepgram Nova-3 or Sarvam transcripts, and (ii) **Gemini native-audio producing a TaskSpec directly from audio with no text step**.
- Option (ii) is the honest threat to my position. If it matches Flow on spec accuracy, Flow drops to "compose mode only".
- The metrics are Meera's and Sofia's, not WER:
  - seconds to a correct sent message, and seconds spent listening to verify it
  - TaskSpec compile success on 300 real Hinglish utterances from our panel

**Flow's strongest defensible role** is the **compose and intent-fidelity engine** for the two jobs where wording matters:
- **Text that leaves the user's hands.** WhatsApp, email and form fields, where the user can't eyeball the result.
- **Long, self-correcting agent requests.** "Same atta, 10 kg, no wait, 5, try Blinkit if Zepto's out, under ₹500."

Flow is uniquely positioned for these because its API accepts `screenshot`, `textbox_contents`, `conversation` and `dictionary_context` ([WebSocket API](https://api-docs.wisprflow.ai/websocket_api)). Glimpse already holds all four, so it can feed Flow better context than Flow's own Android bubble ever sees. Flow doesn't do commands, it doesn't do Live, and it doesn't hold the UPI PIN.

**One sentence for the founder:** *Voice commands tell a phone which button to press, and a blind user can't see the buttons. Flow-grade dictation captures what you mean, in your own Hinglish, cleanly enough that you never have to proofread it by ear. That clean intent is what lets Glimpse write and act inside any app.*

**What would change my mind:** if native-audio-to-TaskSpec plus a Flash cleanup pass comes within 3 percentage points of Flow on both metrics at lower cost, Flow becomes a Phase-2 compose upgrade, exactly as Dev proposes.

## D2: Action agent default. Vote: APIs/MCP first, then the on-phone agent

Sofia's router (`api > on-phone > cloud browser`) is right. Zepto in a cloud browser means OTP friction, bot bans and stored credentials. On the voice side, the agent always receives a **read-back-able TaskSpec**, so the user hears one sentence and confirms it, whichever path executes.

## D3: Vision mode. Vote: push-to-look, plus on-demand Live sessions

Continuous Live breaks both the budget and the battery. Kenji's own numbers are about $1 per active hour. Push-to-look also matches the push-to-talk grammar, so one hardware gesture family covers everything.

## D4: On-device hazards in the MVP. Vote: yes, but limited

Include on-device obstacle warnings only as **opt-in earcons for head-height obstacles and drop-offs**, framed as "heads-up, not guidance". We never speak "clear" or "safe". The value is offline, sub-100 ms and deterministic, and Dev's liability worry is about *claims*, not *beeps*. Mind the voice-UX constraint: earcons must never collide with read-backs, and hazard tones always preempt speech.

## D5: MVP hardware. Vote: phone + chest mount + bone-conduction headset

The voice addition is that the **headset's multifunction button becomes push-to-talk**. It works on Android and iOS, and it solves iOS's lack of volume-key capture. Bone-conduction mics are weak in traffic, so we need to test a Shokz-class headset with a boom mic before committing. Glasses become a camera source in Phase 3.

## D6: The wedge. Vote: agree, with one amendment

*"Seeing is free. Win on doing and writing. Say it once in your own words, hear it back in one line, and it's done or sent."* Writing is the half of "doing" that every competitor ignores. Be My Eyes and Guided Vision describe, but they don't compose your reply to HR.

## D7: Top 3 for the MVP, and one cut

1. **Reorder agent** (Instamart MCP first, then the Zepto/Blinkit skill pack), with a spoken cart read-back and the user entering the UPI PIN.
2. **Compose-anywhere for WhatsApp and Gmail replies**, using conversation context, a summary read-back, a "read exactly / spell it" option, and a 3-second "say stop" window. This is where the bake-off runs.
3. **Screen Sight / unlabelled-button healer** (Meera and Dev).

**Cut: the continuous "be with me" Live companion.** It is the most demo-able and least affordable feature, and it fights the screen reader for audio. I'm also cutting my own Round-1 **three-gesture grammar down to two** (hold = speak or compose; tap = look). Meera's "mode-switching is a tax" critique of Seeing AI applies to me too. An LLM router can split compose from command after transcription, as long as it reads the routing decision back.

## Factual flags

- **Dev:** "Hinglish speech is solved enough." That's overstated. Wispr's own docs say mixed-language speech is "less reliable", Hinglish has to be selected manually, and other Indic languages are on a 12-month roadmap ([docs](https://docs.wisprflow.ai/articles/3191899797-use-flow-with-multiple-languages), [TechCrunch](https://techcrunch.com/2026/05/09/voice-ai-in-india-is-hard-wispr-flow-is-betting-on-it-anyway/)).
- **Dev vs Kenji on Live cost.** Dev's figure is $0.03–0.10/min "because context is re-billed each turn". Kenji budgets about $1 per active hour, roughly $0.017/min. That's a gap of 2–6x, and neither figure is measured. We need a metered week-1 test.
- **Dev:** "floating overlays fight TalkBack focus". This is plausible but untested. A related problem *is* reported: Flow transcribing VoiceOver's own speech ([AppleVis](https://applevis.com/comment/209684)). Our ducking and echo-cancellation work is mandatory either way.
- **Meera:** "TalkBack typing at 10–20 wpm" has no source. It's plausible, but we should measure it on our panel and use it as our baseline.
- **Kenji:** the `gemini-3.8-live` and `3.8-flash` IDs. My searches found conflicting model names, and the 2.5/3.1 Live previews were deprecated in Nov–Dec 2026. We should pin the ID at build time from Google's model page, not from our docs.
- **Meera asked whether Flow has an API and runs on Android.** I've verified both: there's a public WebSocket/REST API, and Android has been supported since 23 Feb 2026 ([API docs](https://api-docs.wisprflow.ai/llms.txt), [changelog](https://roadmap.wisprflow.ai/changelog/wispr-flow-is-now-live-on-android-robotrocket)).
