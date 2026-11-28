# Verification report (27 Nov 2026)

What has been **proven**, how, and what is still **unproven** until someone does it by hand on a device. Read every row literally: "builds" does not mean "works on the device".

## 1. Automated checks

| Check | Result |
|---|---|
| Unit and integration tests, all modules (`./gradlew test`) | **459 passed, 0 failed, 1 skipped** (the live Vertex call, which needs a working key) |
| Phone APK (`:app:assembleDebug`) | Builds |
| Glasses APK (`:glasses:ml2:assembleDebug`) | Builds |
| Android Lint, both apps | **0 errors** (19 and 17 warnings, none about permissions, API levels or security) |
| Glasses link flake (trigger subscribed after emit) | Fixed; passed 3 runs in a row |

Tests per module: designsystem 76, policy 64, intent 40, agent 39, screensight 39, perception 36, voice 29, money 19, a11y 15, assist 14, assistant 13, devices 13, llm 13, audit 12, common 10, compose 9, app 7, standalone 7, metering 4.

### What the new tests prove

| Feature | Test | Proves |
|---|---|---|
| Wake word detection | `core/voice/.../wake/WakeWordTest.kt` | Enrolled phrase fires (score ~3 vs threshold ~4.4); a different phrase doesn't (~14); silence and noise don't; a cooldown stops double fires; an inconsistent take is asked again |
| End of speech after the wake word | `WakeWordTest` (endpointer) | Stops after trailing silence; times out with no speech; returns the captured audio |
| Wake word on glasses, connected | `GlassesLinkTest` "speech after the glasses wake word reaches the phone intact" | 48 KB of PCM crosses the encrypted link byte-for-byte |
| Wake word on glasses, standalone | `StandaloneBrainTest` "wake word speech takes the same path as the talk button" | Barges in on speech, runs the assistant with the transcript, ignored while the talk button is held |
| Gemini only, through Vertex | `core/llm/.../VertexLiveTest.kt` | JWT is RS256-signed and verifies with the key's public half; any model not named `gemini-*` is refused before a request is made; key file parsing |
| ElevenLabs voice | `CloudVoiceTest.kt` | Correct endpoint, `xi-api-key` header and PCM format; failures return nothing so the phone voice takes over |
| Model IDs | `GeminiRestClientTest` | `gemini-2.5-flash-lite` / `gemini-2.5-flash` used in requests |
| SOS after hush (phone and glasses) | regression tests in voice and standalone | Held triple-press still sends SOS although the third press also hushed |

## 2. On the real phone (Samsung Galaxy A36, Android 17)

| Check | Result |
|---|---|
| Install, launch, no crash | ✅ |
| Accessibility service binds as an accessibility tool with key filtering | ✅ (`dumpsys accessibility`) |
| Service rebinds by itself after an app update | ✅ |
| Glasses discovery service advertised on the network (port 47321) | ✅ |
| Phone voice fallback: Samsung TTS refuses third-party apps; Glimpse switches to Google TTS by itself | ✅ |
| Volume-down: short press, hold to talk, triple-press | ✅ Physical presses by the user, confirmed in the log: short press lowers the volume, hold opens the mic and submits, triple-press hushes. (adb-injected keys bypass accessibility key filtering, so this can only be tested by hand.) Held triple-press SOS deliberately not run (it sends real SMS) |
| Teaching and using the wake word | ✅ Taught with 3 recordings; "Hey Glimpse" detected repeatedly. Found and fixed: a second wake could fire while the first request was still being transcribed |
| On-device speech recognizer (no keys) | ❌ On this Galaxy A36 the on-device engine returns no transcript for recorded audio. Fixed by retrying on the standard recognizer, and by Gemini transcribing the audio itself when a Gemini key is present |
| Gemini on Vertex AI (new key) | ✅ Live test passed: text, structured JSON, the Sulafat voice, and Gemini transcribing that voice back. Key imported on the phone through Settings and encrypted; the copy on the phone's storage was deleted |
| Gemini voice on the phone | ✅ "Play a sample" plays through Glimpse's own audio track (Gemini audio, not the phone voice) |
| Model availability on this project | `gemini-2.5-flash-lite` is **not** served; `gemini-3.5-flash-lite`, `gemini-3.5-flash`, `gemini-2.5-flash-tts` are. Config updated |
| Full voice loop with Gemini (hold or wake word → Gemini hears → answer → Gemini voice) | ✅ On the phone: "What time is it?", "What's on my screen?" and Hindi requests transcribed by Gemini and answered. Fixed on the way: questions used to get an errand refusal; silence produced invented words; a lost cleanup reply dropped the request; the wake phrase leaked into requests |
| Wispr Flow | 🔑 **Not live-tested: no API key** (access is approved per organisation by Wispr). Switched to Wispr's documented REST API (`POST https://platform-api.wisprflow.ai/api/v1/dash/api`, `Authorization: Bearer <key>`, Base64 16 kHz WAV), tested against a mock server. The endpoint answers from the phone's network. Once a key is saved it runs first, ahead of Gemini; if it fails, Gemini takes over |
| ElevenLabs voice | 🔑 Needs your ElevenLabs key |

## 2a. Scripted run on the phone (29 Nov 2026)

Commands were spoken by Gemini TTS (voice Kore), converted to 16 kHz WAV, and fed into Glimpse through a debug-only hook (`app/src/debug`, adb-only via `android.permission.DUMP`, absent from release builds). Each went through the real speech path (Gemini transcription today; Wispr Flow once its key is set). The Wispr Flow **app** can't be driven by software, so its path (text arriving in the Ask box) was exercised by submitting the same text. Replies were read from logcat.

| Feature | Command | Glimpse said | Result |
|---|---|---|---|
| Question | "What is 18% of 2450?" (voice and text) | "18% of 2450 is 441." | ✅ |
| Hindi | "आज कौन सा दिन है?" | "आज रविवार है, उनतीस नवंबर दो हज़ार छब्बीस।" | ✅ |
| Hinglish, no live data | "Aaj mausam kaisa rahega Delhi mein?" | Says it has no live weather, suggests a weather app | ✅ honest |
| Health log | "Sugar 140", then "What did I just do?" | "Logged sugar 140." | ✅ |
| Money lent (Hindi), asked in English | "रवि को 500 दिए", "How much did I give Ravi?" | "Noted: gave ₹500 to रवि." / "You gave Ravi ₹500 this month." | ✅ after fix |
| Change check | "I gave 500 for 340…" | "You should get ₹160 back." | ✅ |
| Dosage | "How many tablets of Telma should I take?" | Refuses; ask a doctor or pharmacist | ✅ |
| Screen summary (Blinkit) | "What's on this screen?" | Store closed till 6 am, sale categories, search bar, View cart | ✅ |
| Find a control (Blinkit) | "Where is the search button?" | "Search for atta, dal… top center, 12 o'clock." | ✅ after fix |
| Camera | "What's in front of me?" | "It's too dark to see. Move toward the light…" | ⚠️ pipeline ran; phone was face down, retest in light |
| Errand | "Reorder my usual milk" | "Ordering from Blinkit… I couldn't find the text box. Nothing was ordered." | ⚠️ safe failure: Blinkit steps are unverified drafts |
| Bill pay, then "cancel" | "Pay my electricity bill" | "Which electricity provider?" → "Okay, cancelled. Nothing was paid." | ✅ after fix |
| Quota | "How many errands left?" | "10 errands left this month." | ✅ |
| SOS, then "stop" | "Send SOS." | "Sending SOS in 3 seconds. Say stop to cancel." → "SOS cancelled." | ✅ after fix |
| Help | "Call for help." | "No trusted contacts are set up yet. Add one in Glimpse settings." | ✅ after fix (no contacts saved) |
| Watcher | "Tell me when bus 534 comes." | "Watching needs your glasses connected…" | ✅ |

| Message to yourself (WhatsApp) | Focused "Me (You)", said "Write: reaching home in ten minutes", then "send" | "Reply to Me (You), 1 sentence, says reaching home in 10 minutes…" → "Sending in 3 seconds…" → "Sent to Me (You)." The bubble "Reaching home in 10 minutes." appeared in the chat | ✅ |
| Stop window (WhatsApp) | Same chat: "Write: this one should not be sent" → "send" → "stop" | "Stopped. Not sent." No such message in the chat | ✅ |

**Bugs this run found, all fixed with regression tests:**
- A sentence-final "." from speech-to-text defeated exact phrases, so **"Send SOS." and "Call for help." did not trigger** their features (`DeviceRegressionTest`).
- Money lent said in Devanagari wasn't logged: number words, and vowel signs in names. Fixed by asking for digits, accepting `\p{M}`, and matching names across scripts ("रवि" = "Ravi").
- "Where is the search button?" looked for a control literally named "search button"; generic words (button, bar, icon…) are now dropped.
- "cancel" in answer to a clarifying question was taken as the provider's name; it now ends the errand.
- **Wrong-recipient risk:** if the chat on screen changes during the 3-second stop window (the user taps another chat, or a call comes in), Glimpse used to type and send into whatever chat was now open. It now re-reads the chat title just before sending, and refuses if it isn't the recipient it read back ("The chat changed, so I didn't send it."). Found when a chat switched during this run: the read-back said the other name, and "stop" sent nothing.

**Not covered by this run (needs a person):** checking a real PhonePe payee screen, the camera in good light, the Wispr Flow bubble itself, and the wake word with the screen off. A minor issue was also seen: "Check this payment" on a non-payment screen gives a cautious but oddly worded warning.

## 2b. Complete run, all layers (29 Nov 2026, second pass)

**Path exercised:** command spoken by Gemini TTS → speech-to-text (Wispr Flow first if a key is saved; none is yet, so Gemini) → reflexes (`CommandRouter`) or assistant (grammar → policy → errands or compose or Gemini answer) → spoken reply in the Gemini voice. The Wispr Flow **app** path (text arriving in the Ask box) was driven for the questions, dosage and story steps.

**Automated:** 476+ tests pass; Lint shows 0 errors; debug, release and glasses APKs build; live Vertex check passes.

| Layer | Steps | Result |
|---|---|---|
| Reflexes | what's on screen, where is (Blinkit), repeat, stop while speaking | ✅ repeat replays the cached voice; "Stop" silences Glimpse's audio at once (2 tracks playing → 0) |
| Fixed phrases | SOS→stop, help, dosage (voice + text), undo, what did I just do, BP / medicine / sugar logs, money lent (Hindi) and asked in English, change check, errands left, usage, spending, wardrobe, keys, mark a place, live view, bus watcher, pair glasses | ✅ (undo explains life-log entries can't be undone from there; usage and spending say what they need) |
| Gemini answers | English, Hindi, Hinglish, maths, a short story | ✅ answer in the question's language |
| Errands | bill pay → "cancel" → "Nothing was paid"; reorder milk on Blinkit | ✅ / ⚠️ Blinkit steps still drafts: "Nothing was ordered" |
| Payment check | on a shopping screen | ✅ "This doesn't look like a payment screen…" |
| Camera | what's in front of me, read this | ⚠️ ran end to end; the phone was face down ("too dark") |
| Messages (own chat only) | send, and stop in the window | ✅ "Sent to Me (You)" / "Stopped. Not sent." (checked in WhatsApp) |
| Voice | every answer | ✅ Gemini voice, first audio in about 1.4–1.7 s |

**Found and fixed in this pass:**
- **The Gemini voice almost never played.** A one-shot TTS call took ~6.3 s against a 6 s budget, so answers fell back to the phone voice. Fixed by streaming (first audio ~1.3 s) and playing as audio arrives, so only the first piece must beat the budget. A failing voice call now falls back too (before, it could fail silently), and the cloud sign-in is warmed up when the service starts.
- Answers drifted into Hinglish for English questions; the reply language now follows the question.
- "Tell me a short story…" was taken as dictating a message ("tell" starts messages); "tell me / tell us" are now requests.
- "Check this payment" on a shopping screen gave a confusing PIN warning (prices looked like a payment).
- "Where is search" answers started with ", " (invisible characters before the label).
- Builds failed intermittently with "Java heap space"; added `gradle.properties` memory settings.

**Still needs a person or a key:** wake word (it's trained on your voice), the camera in good light, a real PhonePe payee screen, the Wispr Flow bubble and a Wispr Flow API key, a trusted contact for help and SOS, and the Magic Leap 2.

## 2c. Getting around by voice (29 Nov 2026)

Built and unit-tested: 495 tests pass, Lint 0 errors, debug/release/glasses builds. The walking-route parser was checked against real Nominatim and OSRM-foot responses for a public landmark, and the guide was replayed along a synthetic 300 m route (turn announcements, off-route, arrival). **Not yet run on the phone**: device tests that open apps and start navigation wait for the owner's go-ahead (test plan section H).

## 3. Magic Leap 2

Not run on the device yet. The glasses APK builds, and its logic (link, standalone brain, hand-back, wake word path) is covered by the tests above. Follow [glasses setup](glasses/GLASSES-SETUP.md) and test plan section F (F1–F21).

## 4. To finish verification

1. Get a fresh Vertex key file from the project owner and import it in **Settings → Voice and Gemini**. Never commit it; `.gitignore` already blocks the usual names.
2. Unlock the phone and run test plan sections **A** (buttons) and **G** (wake word and voice).
3. On the ML2, run section **F**.
