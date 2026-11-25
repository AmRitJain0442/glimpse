# Round 2 — Kenji (Vision & ML Systems Architect)

**I'm correcting myself first.** In Round 1 I priced Gemini Live at "~$1 per active hour". That was wrong. Vertex pricing and developer reports confirm that **each Live turn re-bills the whole accumulated context** ([Vertex pricing](https://cloud.google.com/vertex-ai/generative-ai/pricing), [forum](https://discuss.ai.google.dev/t/does-gemini-live-native-audio-bill-cumulative-prompt-tokens-on-every-turn-cost-seems-to-scale-with-turn-count-not-call-duration/173248)). One developer measured ~258 tokens/s of video at 1 fps ([forum](https://discuss.ai.google.dev/t/gemini-live-2-5-token-counting-what-is-the-expected-cost-of-long-running-video-session/99245)). The per-minute figures on the pricing page therefore understate the real cost. **Dev's $0.03–0.10/min is the right order of magnitude.** Arjun's $0.19/day Live line has the same flaw, because it uses per-minute rates.

## Votes

**D1 = (b).** For commands, our own on-device intent path is faster and free. Wispr's real value is *composition*: it removes the proofread-by-ear loop Meera describes. It belongs behind a `speech → {intent | text}` interface, not under hazard or vision commands, where an extra network hop is a latency liability. **Answer to the founder:** *"Voice commands are enough to tell Glimpse what to do; Wispr is for when a blind person needs to write, because it turns messy Hinglish into text they don't have to proofread by ear."* I'd change my mind if A/B tests show Flow materially cuts agent-intent errors on long, self-correcting requests.

**D2 = on-phone AccessibilityService + official APIs first.** This is a vision point too. The accessibility tree costs a few hundred tokens; a screenshot costs ~1k+. Pixels should be the fallback only, as a **cropped** unlabelled control sent to a VLM, with labels cached per app version (Meera's "button healer"). A cloud browser stays reserved for desktop-only government portals. I'd change my mind if Blinkit or Zepto ship FLAG_SECURE or tree obfuscation that blinds the agent.

**D3 = push-to-look + on-demand, time-boxed Live.** The rule is: **continuous perception on the device, never continuous in the cloud.** Live sessions run in **sparse-frame mode**: audio is always on during the session, but a frame is sent only when the user asks or the scene changes, and sessions are capped at ~2 minutes. That cap is also the documented audio+video session limit without compression ([docs](https://ai.google.dev/gemini-api/docs/live-api/session-management)). Keeping context small and short is the only way Live cost stays bounded. Pre-armed watchers such as "tell me when bus 534 comes" run on Tier 0 YOLO26 + OCR at zero marginal cost. I'd change my mind if Google ships cached-context pricing for Live.

**D4 = no public hazard claims in the MVP. I'm changing my view.** My own Round 1 ship gate (0 confident-wrong answers on a 5k-frame safety set) can't be met honestly in 12 weeks. Google's own Guided Vision post explicitly says it is **not** for navigation or obstacle detection ([blog.google](https://blog.google/innovation-and-ai/products/gemini-app/guided-vision-gemini-live/)), which shows where the liability line sits. We still **build the Tier 0 detector stack** in the MVP, because currency, framing assistance and bus watching need it. Head-height and drop-off warnings run as a **closed lab beta with O&M instructors** to collect Indian street data, and launch in v2. I'd change my mind if the beta hits the eval gate early.

**D5 = phone.** That means a mid-range Android phone, a chest mount (needed for watchers and hands-free use) and bone-conduction headphones. Meta's camera toolkit is still a developer preview with documented camera-session reliability issues ([known issues](https://wearables.developer.meta.com/docs/knownissues)), and Android XR display glasses have no launch date. Glasses come in Phase 2 as a camera source behind an abstraction.

**D6 = agree, with a sharper edge.** Seeing is free, but *trusted* seeing isn't. Guided Vision disclaims safety, and Meta AI calls a ₹200 note ₹500. **Wedge:** *"Glimpse does your errands in apps that ignore TalkBack, and double-checks every rupee and pill along the way."* Vision earns its place as the agent's verifier, not as a describer.

**D7: top 3 MVP features.**
1. **The Zepto/Blinkit agent plus the unlabelled-button healer.** Vision serves the agent here.
2. **A money guard.** An offline Tier 0 note and coin counter with two-frame agreement, plus Meera's UPI payee-name check.
3. **Push-to-look reading.** The framing assistant guides the camera into position, then medicine-strip matching against the user's prescription list and an expiry finder.

**Cut:** "find my keys" / personal visual memory, which is my own Round 1 idea. It needs an always-recording camera, it is a battery and DPDP liability, and it's a demo feature rather than a daily one. It goes to v2 at the earliest. The bus watcher is a fast-follow in v1.1, once we have Devanagari LED data.

## Revised per-user vision cost under push-to-look

**Assumptions:** a **median user** does 10 camera looks/day and 10 WhatsApp image gists/day. Half of the gists run on-device on Gemma 4 E2B, so there are about **450 cloud snapshot calls/month**. They read 10 multi-page documents and use **10 min/month of sparse-frame Live**.

Snapshots are priced on `gemini-3.1-flash-lite` ($0.25/$1.50 per 1M tokens). Hard cases go to `gemini-3.8-flash` at **2027 prices** ($1.50/$7.50) ([pricing](https://aistudio.google.com/docs/pricing)). I assume ~1,400 input tokens per image call, and ₹88 = $1.

| Item | Volume / month | Cost |
|---|---|---|
| Tier 0 (detectors, OCR, currency, Gemma 4 E2B gists) | unlimited | $0 |
| Snapshot describe/read (Flash-Lite, ~$0.0004/call) | 450 | $0.19 |
| Escalations to 3.8-flash (~$0.0025/call) | 45 | $0.11 |
| Documents (3.8-flash, ~5k in / 800 out) | 10 | $0.14 |
| Verifier second opinions (Flash-Lite) | 60 | $0.03 |
| Live, sparse-frame, ≤2-min sessions (~$0.03–0.08/min) | 10 min | $0.30–0.80 |
| **Median total** | | **≈ $0.77–1.27 ≈ ₹68–112** |
| Light user (100 snapshots, no Live) | | ≈ $0.08 ≈ ₹7 |
| Heavy user (1,500 snapshots, 60 min Live) | | ≈ $3–6 ≈ ₹260–530 |
| *Continuous Live, 30 min/day (rejected)* | 900 min | *$27–90 (Dev)* |

**Bringing the free tier under ₹40.** Live is the dominant line, so the free tier gets **3 min of Live/month**, which brings the median to about $0.45, roughly ₹40. Unlimited Live sits behind Plus or a CSR sponsor.

**Self-hosting (I'm partly changing my view).** A warm L4 on Cloud Run costs ~$340–530/month for 17 h/day ([pricing](https://cloud.google.com/run/pricing)). Against Flash-Lite, it breaks even at around **1.2M calls/month (~2,500 median users)**. So Dev is right: **no Tier 1 at MVP.** It comes in once we pass ~2.5k MAU, or earlier as a paid **privacy tier**.

## Factual flags

- **Dev, "3.1 Flash Live Preview shut down 17 Nov 2026":** unverified. A third-party tracker calls that the *earliest possible* date ([aiengineerguide](https://aiengineerguide.com/tools/model-retirements/gemini-3-1-flash-live-preview/)). Google's pricing page still lists the model, and cached versions of the official deprecations page show no shutdown date. Either way, build on `gemini-3.8-live`.
- **Dev, Guided Vision "free":** the Google post confirms TalkBack integration and Android 9+ support, but **doesn't state a price**.
- **Arjun, Live at $0.005/min in and $0.018/min out:** these match Google's per-minute equivalents, but they **ignore per-turn context re-billing**, so his costs are understated.
- **Sofia, "Gemini Computer Use (mobile action space)":** not verified by me. Note that `gemini-3.8-live` lists computer use as **not supported** ([Cloud docs](https://docs.cloud.google.com/gemini-enterprise-agent-platform/models/gemini/3-8-live)), so the agent planner must be a separate non-Live model call.
- **Meera, "Live AI drains Meta glasses in under an hour":** anecdotal but plausible. It's another argument against glasses-first.
