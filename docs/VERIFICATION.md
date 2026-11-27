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

## 3. Magic Leap 2

Not run on the device yet. The glasses APK builds, and its logic (link, standalone brain, hand-back, wake word path) is covered by the tests above. Follow [glasses setup](glasses/GLASSES-SETUP.md) and test plan section F (F1–F21).

## 4. To finish verification

1. Get a fresh Vertex key file from the project owner and import it in **Settings → Voice and Gemini**. Never commit it; `.gitignore` already blocks the usual names.
2. Unlock the phone and run test plan sections **A** (buttons) and **G** (wake word and voice).
3. On the ML2, run section **F**.
