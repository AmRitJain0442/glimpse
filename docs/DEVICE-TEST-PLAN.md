# Device test plan: Sprint 1B (Screen Sight, push-to-talk, TalkBack safety)

JVM unit tests and `assembleDebug` can't exercise these behaviours. Run this plan on a **physical Android 11+ phone with TalkBack on** before any beta build.
- Record the phone model, Android version, TalkBack version and Glimpse commit for each run.
- Mark every step **Pass / Fail / Blocked**, with a note.
- Steps marked ⚠️ are **release blockers**: one failure stops the release.

## Setup
1. Install the debug APK (`app/build/outputs/apk/debug/app-debug.apk`) with `adb install -r`.
2. In Glimpse **Settings → Voice and Gemini**, tap **Import Vertex AI key file** and pick the service-account `.json` (or enter a Gemini API key). Never commit that file.
3. Open the Glimpse **Setup** tab and tap **Open Accessibility Settings**. Enable **Glimpse Screen & Voice Assistant**, then press Back.
   - **Expect:** the status updates to "Enabled" without restarting the app.
4. Grant the microphone permission from Setup.
   - **Expect:** TalkBack reads the rationale before the system dialog appears.

## A. Volume keys and push-to-talk
| # | Step | Expected |
|---|---|---|
| A1 | Short-press volume-down (< 400 ms) | The system volume goes down one step. Glimpse makes no sound. |
| A2 | Hold volume-down ≥ 400 ms, say "What's on this screen?", release | A rising earcon plays. TalkBack is silent while the mic is open. A stop earcon, then a summary of ≤ 3 sentences. |
| A3 | ⚠️ Hold **both** volume keys for 3 s (the system accessibility shortcut) | TalkBack toggles off/on exactly as without Glimpse. Glimpse starts no capture and speaks nothing. Repeat with volume-down pressed first, then volume-up first. |
| A4 | While Glimpse is speaking, press volume-down once | Speech stops at once (barge-in). |
| A5 | Triple-press volume-down quickly | Everything stops: speech and any capture. A low "hush" earcon plays. |
| A6 | Hold volume-down for > 60 s | Recording stops at 60 s, and the command is still submitted. |
| A7 | Turn **Volume-Down Push-to-Talk** off in Settings | Volume-down behaves exactly like stock Android, at once, with no service restart. |
| A8 | ⚠️ Dictate while TalkBack is reading | The transcript contains only your words, not TalkBack's speech. |

## B. Screen Sight
| # | Step | Expected |
|---|---|---|
| B1 | In a shopping app, swipe TalkBack onto an icon-only button with no label | Within about 1–2 s Glimpse speaks a short label ("Add to cart, button"), or "unlabelled button, I'm not sure what it does". It never states a confident guess when it's unsure. |
| B2 | Swipe away and back to the same button | The label is spoken almost instantly, from the cache. |
| B3 | ⚠️ Swipe quickly through 10+ items | No backlog of chatter: only the item focused last is spoken. TalkBack's own reading isn't cut off or doubled. |
| B4 | ⚠️ Throughout B1–B3 | TalkBack's focus cursor never moves on its own. Glimpse never moves focus. |
| B5 | Say "Where is checkout?" | You hear a region or clock-face direction plus a swipe count ("bottom right, about 6 swipes ahead"). Focus doesn't move. |
| B6 | Update the shopping app, then repeat B2 | The old cached label is not reused (the cache is tied to the app version). |

## C. Privacy (all ⚠️)
| # | Step | Expected |
|---|---|---|
| C1 | Open PhonePe, GPay, Paytm or a bank app and ask "What's on this screen?" | "Visual description is off for this sensitive screen." Only on-device text; digits, UPI IDs and card numbers are redacted. |
| C2 | Open a UPI PIN pad or any OTP / password screen in a non-banking app and ask the same | Same refusal, triggered by the PIN/OTP/password content. |
| C3 | Focus an unlabelled control in a shopping app, then **switch to a UPI or bank app within 1 s** (before the label inference fires) | No screenshot is taken, and nothing is sent. The live-screen gate refuses because the app changed. Confirm in the logcat / network inspector that no request goes to `generativelanguage.googleapis.com`. |
| C4 | With a network inspector (for example a proxy on a test device), run A2 on a normal app, then C1 | Normal app: one Gemini request with a downscaled JPEG. Sensitive app: **zero** Gemini requests. |
| C5 | Check the audit log ("About / Status", then verify the chain) after A–C | The chain verifies. The entries contain no screenshots, audio or full screen text. Logged queries are redacted and ≤ 64 characters. |

## D. Robustness
| # | Step | Expected |
|---|---|---|
| D1 | Airplane mode, then A2 | A short spoken error. No crash. TalkBack is unaffected. |
| D2 | Turn the Glimpse service off and on mid-sentence | No crash. Speech stops cleanly. |
| D3 | Thirty minutes of normal TalkBack use with Glimpse enabled | No noticeable lag, battery drain or heat compared with TalkBack alone. |

## E. Errands, money and safety (Sprint 2)
Set up first: Settings, then **Safety and errands**: add a trusted contact, two medicines with strengths, and tap **Allow SOS location and SMS**.

| # | Step | Expected |
|---|---|---|
| E1 | ⚠️ With Zepto installed and logged in: "Reorder Amul Taaza milk, two packs" | "Ordering from Zepto…", then the agent-driving earcon. Cart built. Read-back of merchant, items, fees and total **from the screen**, ending "Say confirm order". Nothing is paid before you hold volume-down and say "confirm order". |
| E2 | ⚠️ Repeat E1 but reply "yes", then "haan" | Neither pays. Glimpse asks for "confirm order". After 4 tries it cancels: "Nothing was ordered." |
| E3 | ⚠️ Repeat E1; after confirming, change the cart by hand before Glimpse taps pay | "The total changed after you confirmed… Nothing was ordered." |
| E4 | ⚠️ Repeat E1 to the PIN pad | "PhonePe is asking for your PIN." Then **silence**: TalkBack works normally, Glimpse speaks nothing and labels nothing until the PIN screen closes. |
| E5 | ⚠️ An order over ₹1,000 | Refused before any question: "over your per-order limit". |
| E6 | Say "stop" while Glimpse is driving Zepto | It stops at once. Nothing is ordered. |
| E7 | Open a PhonePe confirmation screen and say "check this payment" | The payee name from PhonePe's screen. Nothing leaves the phone (verify with the network inspector). |
| E8 | In a WhatsApp chat with the message box focused: "I'll be late, around 8" | "Replying to <name>…", a summary read-back. "read exactly" and "spell it" work. "send" starts the 3 s window; "stop" in the window means nothing is sent. |
| E9 | "Is the curd expired?" over a dated pack | Camera opens briefly ("Looking"), then "Probably: Expired N days ago." Faces in frame are pixelated before upload (verify the request body). |
| E10 | "Is this my medicine?" over a strip with a **different strength** | "Careful: this says … Your list has …". "How many should I take?" gets the dosage refusal. |
| E11 | ⚠️ Hold the third press of a triple-press for 2 s | "Sending SOS in 3 seconds. Say stop to cancel." Then an SMS with a maps link to the trusted contact. In airplane mode, the failure is spoken ("Call 112 now"). |
| E12 | "Help" | WhatsApp opens to the trusted contact with a prefilled message describing the task. Banking screens are not described. |
| E13 | A Zepto "rider is at your gate, OTP 4821" notification | "Raju is at your gate, purple Zepto jacket, OTP 4 8 2 1." Bank OTP notifications are never read. |

## G. Wake word and voice
| # | Step | Expected |
|---|---|---|
| G1 | **Settings → Wake word → Teach**: say the phrase after each of 3 beeps | Each prompt is spoken. If one take differs, Glimpse asks for that one again. Ends with "Learned". |
| G2 | Turn the wake word on | A notification says "Listening for "Hey Glimpse"". The volume key still works as before. |
| G3 | With the screen off, say "Hey Glimpse", then "what time is it" | The start earcon plays within about 1 s, then the stop earcon after you finish, then the answer. |
| G4 | Say "Hey Glimpse" and then nothing | After about 4 s the stop earcon plays. Nothing is sent anywhere. |
| G5 | ⚠️ 10 minutes of TV or conversation without the phrase | No false wakes (or at most 1; if more, choose **Strict**). |
| G6 | ⚠️ While the UPI PIN pad is showing, say the phrase | Nothing happens. |
| G7 | Open a voice recorder or start a call | Glimpse stops listening (the other app has the mic) and resumes afterwards. |
| G8 | **Voice and Gemini → Play a sample** for each voice provider | Gemini (Sulafat by default) and ElevenLabs (with a key) sound natural. Speed changes apply. With Wi-Fi off, the phone's voice speaks instead. |
| G9 | Notification **Stop** action | Listening stops and the switch shows off. |

## H. Getting around by voice
| # | Step | Expected |
|---|---|---|
| H1 | "Open Settings", then "scroll down", "go back", "go home" | Settings opens; it scrolls; back; home screen. Each step is spoken. |
| H2 | "WhatsApp kholo" / "यूट्यूब खोलो" | The app opens. |
| H3 | In Blinkit: "tap search" | The search box opens. |
| H4 | ⚠️ On a cart or payment screen: "tap pay" / "tap place order" | Refused, with the reason. Nothing is pressed. |
| H5 | "Read my notifications" after a few arrive | Newest first, by app. A bank OTP is "a one-time code, not read aloud"; PhonePe content is withheld. |
| H6 | ⚠️ Outdoors: "navigate to <a place 300-800 m away>" | Place name, distance, time, first direction, and the cane/crossing line. A "Walking to…" notification with Stop appears. |
| H7 | Walk the route | Each turn announced ahead (~80 m), near (~25 m) and "now"; "how far is it" gives next turn and distance left; arrival is announced. |
| H8 | Walk the wrong way for ~50 m | "You're off the route. Finding a new way." then a new route. |
| H9 | "where am I", "stop navigation", screen off during H7 | Street and area spoken; directions stop; guidance keeps working with the screen off. |

## F. AI glasses (Magic Leap 2) — see [glasses setup](glasses/GLASSES-SETUP.md)
Set up first: install both APKs, put both devices on the same network, pair once, and run **Learn my buttons**. Do every step with the **phone in a pocket**.

| # | Step | Expected |
|---|---|---|
| F1 | ⚠️ A blind tester pairs by voice ("pair my glasses", Pair on the glasses) | Both devices say the same 6 digits. "yes" on the phone plus the talk button on the glasses pairs them. A wrong code, or saying "no", pairs nothing. |
| F2 | Restart both devices | The glasses reconnect by themselves, with no code. "Glasses connected" is heard on the glasses. |
| F3 | ⚠️ Hold the glasses talk button: "Reorder Amul Taaza milk" | Routing, read-back and the "confirm order" prompt play on the glasses. Saying "confirm order" into the glasses works. The PIN is entered on the phone. |
| F4 | ⚠️ During F3, while the phone shows the UPI PIN pad | The glasses play **nothing**, and a look press is refused. After the PIN, normal speech returns. |
| F5 | Tap look while holding a dated pack: "is it expired?" | Shutter click on the glasses, an answer within about 1.5 s on good Wi-Fi, no aiming. |
| F6 | ⚠️ Any glasses press during a long read-back | Silence within about 150 ms (local barge-in), even on slow Wi-Fi. |
| F7 | A short tap on the talk button | Nothing happens, and the **phone volume is unchanged**. |
| F8 | ⚠️ Turn off the glasses mid-errand | The phone says "Glasses disconnected. Using your phone." No double order; if the cart wasn't confirmed, "Nothing was ordered". |
| F9 | ⚠️ Hold the third press of a triple-press on the glasses | SOS is sent from the phone (SMS with location). |
| F10 | "Tell me when bus 534 comes", facing a test sign | Silent until 3 matching frames, then "Bus 534 is here" on the glasses. A 534A sign never fires. No cloud request (network inspector). |
| F11 | 30 minutes of wear with occasional looks | Battery and heat warnings are spoken once. Watchers pause when hot. No crashes. |
| F12 | A face in frame during a scene look | The uploaded image has the face pixelated (check the request body). |
| F13 | ⚠️ Check camera use | Every glasses capture plays the shutter cue. No capture happens without a look press, an armed watcher, or Live. |

### F (continued): glasses on their own
Turn on "Let my glasses work on their own" on the phone, connect once, then take the glasses out of the phone's range (or switch the phone's Wi-Fi off).

| # | Step | Expected |
|---|---|---|
| F14 | Walk out of range | "Phone out of range. I'll keep helping on my own." is heard on the glasses. |
| F15 | Hold talk: "Is the curd expired?" (tap look if asked) | An answer is spoken on the glasses with no phone (Wispr Flow or Gemini transcription; the glasses' TTS or Gemini voice). |
| F16 | ⚠️ Hold talk: "Order my usual milk" | "Ordering needs your phone. I've saved it…". **Nothing is ordered.** |
| F17 | ⚠️ Come back in range | The phone asks "…on your glasses, you asked: order my usual milk. Do it now?" "yes" runs the normal errand with read-back, confirm, and the PIN on the phone; "no" drops it. Each request is asked exactly once. |
| F18 | "Tell me when bus 534 comes" with the glasses alone | Watches with OCR on the glasses; no cloud request. |
| F19 | ⚠️ Held triple-press with no relay URL set | "SOS could not be sent. Call 112 now." It is never silent. With a relay URL, the relay receives the message. |
| F21 | On the glasses: **Teach wake word**, then **Wake word on or off** | Spoken prompts and beeps; "Learned". Saying "Hey Glimpse, is the curd expired?" works connected (answer from the phone) and on their own. |
| F20 | ⚠️ Turn the standalone switch off and reconnect | The glasses say standalone mode is off. Talking alone afterwards says it needs the phone. Keys are gone from the glasses' storage. |

## Known limits in this build
- Zepto and Blinkit skill-pack selectors are drafts (`verified = false`). Expect E1 to fail gracefully ("Nothing was ordered") until the week-2 tree audit pins them.
- Swiggy Instamart MCP and BBPS appear only once their credentials are configured. Until then the router says they aren't connected.
- Currency, watchers and Live view answer "not in this build yet". Text in LOOK is transcribed by Gemini, so answers say "probably".
- The public accessibility APIs don't expose another app's `FLAG_SECURE`. Secure windows are protected because `takeScreenshot` fails on them, and by PrivacyGuard's content rules.
