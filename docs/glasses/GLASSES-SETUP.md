# Glimpse on AI glasses: setup and first test (Magic Leap 2)

The phone does all the thinking: assistant, errands, payments, safety. The glasses are its eyes, ears, mouth and buttons. They connect over the local network with an encrypted, paired link.

```
Glasses (ML2)                                   Phone (Glimpse)
 talk button ─ Trigger ───────────────────────►  push-to-talk state machine (same as volume-down)
 mic ───────── AudioChunk (only while asked) ──►  IntentInput → assistant
 camera ────── Frame (only on request) ────────►  LookPipeline (faces blurred on the phone before any upload)
 speaker ◄──── Speak / PlayPcm / earcons ───────  all speech, earcons, read-backs
 ◄──────────── PinSilence ──────────────────────  phone is at the UPI PIN: glasses play and capture nothing
 status ────── battery · heat · heading ───────►  spoken warnings; watchers pause when hot
```

## 1. Build and install

```sh
./gradlew :app:assembleDebug :glasses:ml2:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk               # phone
adb -s <ml2-serial> install -r glasses/ml2/build/outputs/apk/debug/ml2-debug.apk   # Magic Leap 2
```

No ML2 at hand? Install `ml2-debug.apk` on a spare Android 10+ phone. Its volume-down is the talk button and volume-up is look.

## 2. Same network

Put the phone and the glasses on the same Wi-Fi, or join the glasses to the **phone's hotspot**. Glimpse finds the phone automatically (NSD). If it doesn't, type the phone's address on the glasses screen. For a phone hotspot this is usually `192.168.43.1` (or check the phone's Wi-Fi details).

## 3. Pair once (accessible to a blind user)

1. On the phone, hold volume-down and say **"pair my glasses"**, or use Settings → AI glasses → **Pair glasses**. Pairing stays open for 2 minutes.
2. On the glasses, open **Glimpse Glasses** → **Pair with phone**.
3. **Both devices say the same 6-digit code.** The phone speaks it. The glasses speak it if they have a speech engine; otherwise the glasses show it and beep each digit (digit *n* = *n* short beeps, 0 = one long tone).
4. If the codes match:
   - On the phone: hold volume-down and say **"yes"**, or tap **Codes match**.
   - On the glasses: press the **talk button**, or tap **Codes match**.

   If they don't match, say "no" or press **look**.
5. "Paired" and "Glasses connected" are spoken. From now on they reconnect by themselves, with no code.

The code comes from an ephemeral key exchange, so a device in the middle would produce a different code. Pairing keys are stored encrypted with the Android Keystore on both devices.

## 4. Learn the buttons (Magic Leap 2)

ML2 controller key codes aren't documented, so on the glasses tap **Learn my buttons** and follow the voice:
1. "Press the button you'll hold to talk": the bumper is suggested.
2. "Now press the button for look": the trigger is suggested.
3. "Now press the button for stop": the menu button is suggested.

Keep **Glimpse Glasses** open in front: on ML2, button presses go to the app in focus.

## 5. Using it

| On the glasses | What happens |
|---|---|
| **Hold talk**, speak, release | Same as holding volume-down on the phone. Errands, replies, questions. Answers play on the glasses. |
| **Tap talk** briefly | Nothing (it never changes the phone's volume). |
| **Say "Hey Glimpse"**, then your request | Same as holding talk. Teach it once with **Teach wake word** on the glasses screen, then turn it on with **Wake word on or off**. It pauses while the talk button is held or Glimpse is speaking. |
| **Tap look** | Snapshot from the glasses camera, no aiming: "Is the curd expired?" works while holding the pack. The glasses play a shutter click. |
| **Double-tap look** | Live view (says honestly that it isn't in this build yet). |
| **Triple-press talk** | Stop everything. **Hold the third press** for SOS; it's sent by the phone. |
| **Any press while Glimpse speaks** | Silence at once (barge-in happens on the glasses, before the network). |
| "Tell me when bus 534 comes" | The glasses camera runs at 2 fps; the phone reads the text on device (ML Kit: Latin and Devanagari) and stays silent until 3 frames match. Nothing goes to any cloud. |

**Money never moves from the glasses.** Read-backs play in your ear, you say "confirm" into the glasses mic, and the **UPI PIN is entered on the phone**. While the phone shows the PIN pad, the glasses go fully silent and their camera refuses to capture.

If the glasses disconnect, the phone says "Glasses disconnected. Using your phone." and carries on by itself.

## 6. On their own: when the phone is out of range

Turn on **Settings → AI glasses → Let my glasses work on their own** on the phone. While paired, the phone then copies these to the glasses over the encrypted link: your Gemini key (or Vertex AI key file) and Wispr Flow key, your chosen voice, trusted contacts, medicine list, and an optional SOS relay address. The glasses store them encrypted with the Android Keystore. Turning the switch off wipes them from the glasses at the next connection.

From then on, when the phone is out of range the glasses say *"Phone out of range. I'll keep helping on my own."*, and the same buttons keep working:

| Works on the glasses alone (Wi-Fi needed) | How |
|---|---|
| Talking to Glimpse | Hold talk **or say "Hey Glimpse"**. Speech-to-text by **Wispr Flow** (first) or **Gemini** audio + cleanup (ML2 has no Google speech services) |
| Answers spoken back | **Gemini's voice** (the one chosen on the phone) first, the glasses' TTS if Gemini can't be reached; with neither, an earcon plus the text on the display |
| Look, read, documents, expiry, medicine match | Same `LookPipeline` as the phone; faces blurred on the glasses before upload |
| Bus and plate watchers | Glasses camera at 2 fps, on-device OCR on the glasses (ML Kit, bundled), never the cloud |
| Change check, life-log, undo history, dosage refusal, "what did I just do?" | Same assistant code as the phone |
| SOS (held triple-press) | Sent to your **SOS relay URL** if you set one (the glasses have no SIM card). Otherwise Glimpse says so and tells you to call 112. Location isn't available (no GPS). |

| Needs the phone: saved and handed back | What happens |
|---|---|
| Ordering, paying bills, any payment | *"Ordering needs your phone. I've saved it…"* When the phone is back: *"A moment ago, on your glasses, you asked: order my usual milk. Do it now?"* Saying yes runs it on the phone with the full read-back, "confirm" and **your PIN on the phone**. |
| Writing or sending a message | Saved and handed back the same way |
| "Help" (video call) | The glasses say they can't call alone, and suggest SOS for emergencies |
| Screen Sight, "check this payment" | Need the phone's screen; the glasses say so |

When the phone comes back, the glasses stop anything half-asked and say "Connected to <phone>"; the phone is the brain again.

## 7. Known limits

- Live view and continuous scene narration are not built (by design: no continuous cloud video).
- The heading for clock-face directions is used only if the glasses report a north-referenced compass (unverified on ML2).
- On ML2 the Glimpse Glasses app must be in focus to receive button presses.
- ML Kit's bundled OCR models add about 45 MB to each APK (the glasses APK is about 61 MB).
- Standalone mode needs Wi-Fi: speech recognition and the voice (when the glasses have no TTS) are cloud services.
- Standalone life-log, undo history and spending insights stay in memory on the glasses for now.
