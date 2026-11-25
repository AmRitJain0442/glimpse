# Round 2 — Dev (Product Strategist & Red-Team Skeptic)

**Votes:** D1=b (plus Arjun's `IntentInput` and his week-1 test) · D2=API/MCP-first, then on-phone · D3=push-to-look plus on-demand Live · D4=no (defer) · D5=phone · D6=agree, sharpened

## Correcting my Round 1 wedge claim (re-verified)

My wedge depended on Guided Vision, so I checked it again.

- **What it is:** a camera mode inside Gemini Live, launched **1 Oct 2026** and built **with Aira** (more than 1,000 of its trusted testers). It is *not* part of TalkBack, though TalkBack users can open it from the TalkBack menu with a three-finger tap.
- **What it does:** describes scenes, reads text, finds objects, coaches you to frame the shot, and answers follow-ups.
- **Terms and limits:** free, Android 9 and up. No API. Google says it is not for navigation or obstacle detection.
- **Sources:** [Android Authority](https://www.androidauthority.com/gemini-live-guided-vision-launch-3718122/), [Mixed](https://mixed-news.com/en/gemini-live-guided-vision-android-launch-aira/), [Google](https://blog.google/innovation-and-ai/products/gemini-app/guided-vision-gemini-live/).

This makes the wedge *stronger*:

- **Language is no edge for seeing.** Google tested Guided Vision with blind users in India, and Gemini Live speaks Hindi plus up to 8 more Indian languages ([Digit](https://www.digit.in/news/general/gemini-live-is-now-available-in-9-indian-languages-including-hindi-everything-announced-at-google-for-india.html)). Describing a scene in Hindi won't set us apart.
- **Seeing is crowded.** Aira is now Google's partner as well as a competitor.
- **Doing has a clock on it.** Sofia found Gemini UI automation in beta in the US and Korea for selected apps ([Android Dev Blog](https://android-developers.googleblog.com/2026/02/the-intelligent-os-making-ai-agents.html)). Our India window is about 12–18 months.

## D1 — Wispr Flow: (b), moving partway toward Arjun

Arjun's argument about the cost of correction is the best case for Wispr. A blind user has to proofread by ear, while a sighted user just glances at the screen. I'm adopting two of his ideas:

- **`IntentInput`:** one interface, with speech providers we can swap in and out behind it.
- **His week-1 test:** Flow vs Flow-with-context vs Deepgram or Sarvam + Flash-Lite cleanup, judged by how many edits each needs after dictation.

The objections to making Flow the core still hold. Its API price isn't published, it sends interim results only about every 30 s, it has no offline mode, and Hinglish has to be selected by hand. **The MVP doesn't depend on it.**

**One-sentence answer for the founder:** *"Voice commands tell the phone what to tap, but a blind user can't see what's there or glance at a mistake. They need a layer that captures what they meant and gets it right the first time. That layer is the product, and Wispr is one supplier for it."*

*What would change my mind:* Flow cuts edits after dictation by 30% or more, and its API costs ≤ $0.008/min. Then it becomes our default for writing.

## D2 — Action agent: official APIs/MCP first, on-phone second, cloud browser after the MVP

I'm changing my Round 1 MVP because of Sofia's findings:

- **Swiggy Instamart has an official MCP** (a sanctioned way for AI agents to use the service), and **BBPS** is India's official bill-payment network. Both are about 95% reliable and carry no terms-of-service risk.
- **Zepto and Blinkit** still need an on-phone skill pack driven through AccessibilityService, because users are loyal to the apps they already use.
- **Play policy, verified:** as of 28 Jan 2026, any use of the accessibility API to act autonomously is banned ([Play newsletter](https://developer.android.com/newsletter/play-monthly/2026/content/january)). So getting verified accessibility-tool status is our week-1 gating item, and it's also our moat.

*What would change my mind:* Play refuses the exemption. Then we go APIs-only.

## D3 — Push-to-look, plus Live sessions on demand

I'm revising my cost figure down. Kenji's estimate of about $1 per active hour is more careful than mine. Even so, 30 minutes a day of continuous Live is about $15 per user per month, roughly 30 times our ₹40 target. Guided Vision already gives continuous "be with me" mode for free, so we should send users there for it rather than pay to compete.

*What would change my mind:* Live prices fall 10×, or self-hosting on GCP (Kenji's Tier 1) gets under ₹40 per user.

## D4 — No hazard warnings in the MVP

Kenji's architecture is right: safety checks run on the device and are deterministic. But hazard warnings are a safety claim. They need his 5,000-frame eval, a ship gate of zero confident-wrong answers, and mobility (O&M) trainers involved. That's Phase 2 work. Even Google disclaims navigation for Guided Vision.

*What would change my mind:* the user panel ranks head-height hazards in its top 3, *and* the on-device detectors pass Kenji's ship gate.

## D5 — Phone only

The MVP's core is on the **screen**, so the camera is secondary. A chest mount and bone-conduction headphones should be recommended, not required. Meta's toolkit for third-party access to its glasses is still a developer preview with known issues ([Meta](https://wearables.developer.meta.com/docs/knownissues)). Glasses can come in Phase 3, behind Kenji's camera-source abstraction.

## D6 — Wedge: agree, sharpened

> **"Glimpse does the errand. It works India's inaccessible apps for you, and tells you the truth before a single rupee moves."**

Seeing is free, doing is the gap, and trust is the retention engine. Sofia's fixed read-back template and her "Fine Print" checkout shield (which flags extra charges before payment) are core to that.

## D7 — MVP top 3, and a cut

1. **"Do it": groceries and bills.**
   - Instamart through its MCP, and bills through BBPS.
   - One on-phone skill pack, for Blinkit *or* Zepto.
   - Sofia's money rules: spending tiers, the user always enters their own UPI PIN, and the read-back comes from the screen.
2. **Unlabelled-button healer ("Screen Sight").** This is Meera's top pain (pain × frequency score 25). It works in every app, it's cheap, and it's the fallback whenever the agent gets stuck.
3. **UPI pre-pay guardian**, with the fix flagged below. *Stretch:* WhatsApp image triage.

**Cut:**
- **Persistent visual memory and face recognition** ("where are my keys?"). It needs an always-on camera, drains the battery, carries the worst DPDP risk, and scores low on pain × frequency.
- **Image-CAPTCHA reading.** It conflicts with Sofia's rule against silently solving CAPTCHAs and breaks site terms.

## Factual flags

- **Meera, UPI guardian.** The payee name inside a UPI QR or intent (`pn`) is set by whoever generated the QR, so it can be **spoofed**. The verified registered name only appears after the payment app (PhonePe, GPay, etc.) validates the UPI ID. So the guardian must read the payment app's confirmation screen, not the QR.
- **Kenji, self-hosting cost.** One warm L4 GPU running 17 hours a day costs about $350–550 a month. Over a few hundred daily users that's $1.5–2 per user, 3–4 times our target. It only pays off at roughly 2,000+ daily users. His model IDs (e.g. `gemini-3.8-live`, Qwen3.5-9B, YOLO26) and the 2-minute session cap are unverified by me.
- **Arjun.** His Flow latency of 1.0–1.8 s and his Flow cost are unverified, which he flags himself. Interim results every 30 s also make Flow unsuitable for latency-sensitive commands.
- **Sofia.** The Play ban is confirmed. But I found the exemption that lets accessibility tools act autonomously (`isAccessibilityTool`) only on a localized help page ([sr](https://support.google.com/googleplay/android-developer/answer/10964491?hl=sr)). We need the English text or written guidance from Play. Her ₹15–30 per Concierge session is an estimate.
- **My Round 1.** "Guided Vision in TalkBack" should be "a Gemini Live mode you can open from TalkBack". Aira is a Google partner, not only a competitor.
