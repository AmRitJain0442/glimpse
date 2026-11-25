# Device test plan: Sprint 1B (Screen Sight, push-to-talk, TalkBack safety)

JVM unit tests and `assembleDebug` can't exercise these behaviours. Run this plan on a **physical Android 11+ phone with TalkBack on** before any beta build.
- Record the phone model, Android version, TalkBack version and Glimpse commit for each run.
- Mark every step **Pass / Fail / Blocked**, with a note.
- Steps marked ⚠️ are **release blockers**: one failure stops the release.

## Setup
1. Install the debug APK (`app/build/outputs/apk/debug/app-debug.apk`) with `adb install -r`.
2. In Glimpse **Settings**, enter a Gemini API key.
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

## Known limits in this build
- Push-to-talk commands are limited to stop, repeat, "what's on this screen" and "where is X". Anything else replies "That's coming soon."
- The public accessibility APIs don't expose another app's `FLAG_SECURE`. Secure windows are protected because `takeScreenshot` fails on them, and by PrivacyGuard's content rules.
