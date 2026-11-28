# Magic Leap 2 platform notes (G0)

What the glasses build relies on, where each fact comes from, and what is still unverified. Re-check every **Unverified** row on the device and update this file.

| Question | Finding | Source | Decision in code |
|---|---|---|---|
| OS and API level | AOSP-based, Android 10 (API 29). Magic Leap adds its own `com.magicleap.api_level` on top. | [Environment setup](https://developer-docs.magicleap.cloud/docs/guides/openxr/getting-started/openxr-envsetup), [API level](https://developer-docs.magicleap.cloud/docs/guides/unity/permissions/api-level/) | `:glasses:ml2` uses `minSdk 29`. It does not require the ML API-level feature, so it installs on any Android 10+ device for testing. |
| Plain Kotlin/Java apps | Run as 2D Android apps. Magic Leap offers no Kotlin/Java path for "native" immersive apps. | [Forum: Kotlin integration](https://forum.magicleap.cloud/t/kotlin-integration-into-android-studio/2542) (one staff answer) | The glasses client is a 2D app plus a foreground service. No immersive UI is needed for a blind user. |
| Google Play services | Not supported on ML2. | [Forum: speech-to-text](https://forum.magicleap.cloud/t/speech-to-text-service-issues-and-recommendations/3596) | Nothing on the glasses uses Play services. Speech recognition, OCR and every model run on the **phone**. |
| Camera access | Camera2 is supported; the MLCamera API is deprecated. One physical camera appears as several camera devices. | [Android camera guide](https://developer-docs.magicleap.cloud/docs/guides/features/android-camera/), [Sensors](https://developer-docs.magicleap.cloud/docs/device/hardware/sensors) | `AndroidGlassesHardware` uses Java Camera2 and picks a back/external-facing id, else the first one. **Unverified:** which id is the RGB world camera. |
| Text-to-speech | Magic Leap ships a TTS utility built on Android TTS, but a TTS **engine** may be absent. | [TTS utility](https://developer-docs.magicleap.cloud/docs/guides/unity-openxr/resources/tts-utility/) | The glasses report `tts=true` only if an engine initializes with en/hi. Otherwise the **phone synthesizes speech** (`PhoneTtsSynthesizer`) and streams PCM. Without TTS, pairing codes are shown and beeped. |
| Controller buttons | No documented Android `KeyEvent` codes for the ML2 controller were found. | Search found only generic Android key codes. | **"Learn my buttons"**: the wearer presses each button once. Gamepad codes are only first guesses. Analog triggers are handled via `onGenericMotionEvent`. |
| Controller events in the background | Android delivers key events to the focused activity. | Android platform behaviour | Keep the Glimpse Glasses app in front (it keeps the screen on). **Unverified:** whether ML2 allows a global key filter. |
| Head heading (north) | **Unverified.** ML2 head pose is relative to its own map; a north-referenced rotation-vector sensor may not exist. | | The glasses report a heading only from `TYPE_ROTATION_VECTOR`, with a switch to disable it. Without one, "mark this spot" uses compass words, never a guessed clock face. |
| Microphone | **Unverified** on ML2: `AudioRecord` with the `VOICE_RECOGNITION` source at 16 kHz mono. | | If start fails, `microphone=false` is reported and the phone uses its own mic. |
| Thermal and battery | `PowerManager.currentThermalStatus` (API 29) and the battery broadcast are standard Android. **Unverified** on ML2. | | Reported every 10 s. The phone announces low battery (15% or less) and heat, and pauses watchers when hot. |
| Networking | Wi-Fi and Bluetooth present. **Unverified:** NSD/mDNS on ML2 and on phone hotspots. | | NSD discovery plus a **typed phone address** fallback, e.g. the hotspot gateway `192.168.43.1`. |
| Product status | ML2 is no longer sold (EU, UK, Japan). Support and warranty continue to **31 Dec 2027**. | [Magic Leap care](https://www.magicleap.care/hc/en-us/categories/360002177971-Magic-Leap-2), [Forum: EU withdrawal](https://forum.magicleap.cloud/t/magic-leap-2-withdrawal-from-eu-market/6727) | ML2 is a **test rig**. All glasses logic sits behind `GlassesHardware` in `:core:devices`, so Ray-Ban or Android XR clients reuse the protocol, pairing and phone side unchanged. |

## Standalone mode (no phone)

| Need | Choice | Why |
|---|---|---|
| Speech-to-text without Google services | Wispr Flow WebSocket, then Gemini audio understanding + Glimpse cleanup | Both are plain HTTPS/WebSocket; no Play services. Wispr first, as in PRD §3.4. |
| Voice without an on-device TTS engine | Gemini TTS (`ModelConfig.tts`; verify the model ID), PCM played by `AudioTrack` | Works without Google services. If it's unavailable: earcon plus text on the display. |
| SOS without a SIM | HTTPS POST to a user-set relay URL | ML2 has no cellular radio or GPS; Glimpse says so rather than pretend. |
| On-device OCR | ML Kit bundled models (`:android:vision`) | No Play services needed. **Unverified on ML2:** confirm it runs. |

## Recommendations carried into the build

1. **Camera:** Camera2 (Java) via the platform API. No ML SDK dependency.
2. **Speech:** use the glasses' TTS when present, otherwise phone-synthesized PCM. The capability is reported per connection.
3. **OCR:** on the **phone**, with ML Kit bundled models (Latin and Devanagari). No Play services; works for every glasses brand.
4. **Buttons:** learned on the device, not assumed.

## To verify on the device (first session)

- [ ] `adb install` works and the app launches as a 2D panel.
- [ ] Camera2 opens; note which camera id is the RGB world camera, and capture time.
- [ ] `AudioRecord` captures clean speech, and the ML2 speaker doesn't feed back into it.
- [ ] Is there a TTS engine? Does the status screen report "Connected", and is speech heard on the glasses?
- [ ] Controller: run "Learn my buttons" and record which key codes the bumper, trigger and menu send.
- [ ] Does the rotation-vector heading point north? If not, turn the compass off.
- [ ] NSD finds the phone on shared Wi-Fi and on the phone's hotspot. If not, use the typed address.
- [ ] Thermal and battery values look plausible over 30 minutes of use.
