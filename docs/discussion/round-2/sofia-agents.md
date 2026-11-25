# Round 2 — Sofia (Agentic Actions & Computer-Use Lead)

**Votes:** D1=b (with one change) · D2=API-first + on-phone (cloud browser not in MVP) · D3=push-to-look + on-demand Live · D4=no for MVP · D5=phone · D6=agree, with a trust qualifier

---

### D1: Wispr Flow's role → **(b), with a correction to Arjun's DO path**
I agree with Arjun that Flow-grade cleanup matters for **WRITE** mode. Blind users proofread by ear, so every error is expensive for them. I disagree that it belongs under **DO** mode. The TaskSpec compiler is an LLM, and it already resolves "no wait, the 5 kg one". Putting Flow ahead of it adds a cloud hop with no published latency; Arjun's own table says interim results arrive "roughly every 30 seconds". It would also send screenshots of cart and payment screens to a third vendor. The intent layer should be **ours** (`speech → TaskSpec`), and Flow should be a swappable provider for composing text. Ship the MVP without it and A/B test it for compose mode in Phase 2.
**One sentence for the founder:** *"Voice commands make you talk like a machine. Glimpse lets you talk like a person, does what you meant, and reads it back before anything irreversible happens."*
**What would change my mind:** Arjun's week-1 test. If Flow plus context cuts TaskSpec slot errors by at least 25% compared with Gemini native audio plus a cleanup prompt, it goes under DO as well.

### D2: Action agent default → **official API/MCP first, then the on-phone agent. The cloud browser leaves the MVP.**
Dev and I agree on the on-phone agent, and I'm keeping that view. I'm adding a point nobody else raised: **Swiggy Instamart already has an official MCP with OAuth** (https://mcp.swiggy.com/builders/docs/start/what-is-swiggy-mcp/). That gives us a grocery lane with zero ToS risk and ~95%+ reliability from day one. Zepto and Blinkit offer only Café-only or unofficial MCPs, so they go through the on-phone AccessibilityService agent: the user's own session, OTP and GPS. **I'm changing one Round 1 view:** I'm cutting Path C (the cloud browser for government forms and Glimpse Lens) from the 12-week MVP. It is the least reliable path (~55–70% on real sites, https://arxiv.org/html/2504.01382v4) and the most expensive, and nothing in the MVP needs it.
**What would change my mind:** Google Play refuses our accessibility-tool verification, or Zepto/Blinkit offer a partner API.

### D3: Vision mode → **push-to-look plus on-demand Live**
The action agent needs screen state, not camera video. Dev's $27–90/month figure and Kenji's 1 fps limit both rule out continuous streaming. The money should go to agent steps, which are cheap when we read the accessibility tree instead of pixels.
**What would change my mind:** Live pricing falls about 10× and re-billing of accumulated context goes away.

### D4: On-device hazard warnings in the MVP → **no**
Kenji's Tier 0 is the right long-term design. But a 12-week team can't build an agent and a safety-critical detector to the "0 confident-wrong" bar Kenji sets. A navigation claim is the fastest way to lose the community's trust. Ship it as an opt-in Labs feature after the 5,000-frame eval passes.
**What would change my mind:** O&M trainers from an NGO partner co-sign the eval results.

### D5: Hardware → **phone**
The agent runs on the phone anyway, and every Indian blind user already has one. Glasses add nothing to doing tasks.

### D6: Wedge → **agree, with a sharper line**
*"Glimpse gets errands done in apps that ignore your screen reader, and never spends a rupee you didn't hear first."* Seeing is free. Trusted doing is not.

### D7: Top 3 for the MVP, and one cut
1. **Grocery reorder done right:** Instamart over MCP, plus one of Zepto or Blinkit on-phone. It includes preference memory ("my usual"), a spoken read-back taken from the live screen, a scan for pre-ticked add-ons, tips and substitutions, and the UPI PIN always entered by the user.
2. **Screen Sight / unlabelled-button healer** (Meera #2, Dev's "In" list). It runs on the **same accessibility-tree + VLM grounding stack** as the agent, so we get it almost free. It also gives a fallback when the agent fails: "I'm stuck, but here's what's on screen."
3. **Bill summary → BBPS payment, plus the UPI pre-pay guardian.** Bill payment over an API is ~97% reliable and high-frequency, which makes it a good second task.

**Cut: auto-solving image CAPTCHAs** (Meera's "CAPTCHA shepherd"). It defeats the CAPTCHA's purpose, breaks site terms and invites bans. Use the audio CAPTCHA or a human helper instead. Auto-filling OTPs is fine.

---

### Factual flags
- **Dev §3.2: "Play allows AccessibilityService for genuine accessibility tools."** This is incomplete. Play now **explicitly bans AccessibilityService use that lets an app "autonomously initiate, plan and execute actions"**. The exemption only applies to *verified* `isAccessibilityTool` apps whose autonomy serves users with disabilities (https://support.google.com/googleplay/android-developer/answer/10964491). Verification is a gated process, so it has to be a **week-0 task**, not a later risk item. Once we pass, it becomes a moat.
- **Meera #7: the UPI guardian speaks "the payee's registered name from the UPI intent."** This is wrong, and it matters. The `pn=` field in a `upi://pay` QR or intent is **free text chosen by whoever made the QR**, and scammers set it to "Sharma Vegetables". The verified name appears only in the PSP app after the VPA is validated. The guardian must read the **PSP confirmation screen** or a VPA-validation API, never the intent's `pn`.
- **Meera #3: "reads image CAPTCHAs."** This is a ToS and ethics problem (see above).
- **Arjun §5 T3: "OTP entered by the user."** Too strict. Login OTPs can be auto-read with consent; that's standard SMS Retriever use. Only **payment OTPs and the UPI PIN** need the user.
- **Arjun §3: routing screenshots and the accessibility tree to Flow.** There's no published retention guarantee unless Privacy Mode is on, and it's off by default. Banking, UPI and OTP screens must be redacted or never sent.
- **Dev: "GUI agents work well enough."** That is only true with per-app recorded flows. Independent re-runs put general web agents around 60% (https://dev.to/andreanotte/opensource-web-agent-outclasses-browser-use-ne1). Dev's 85% kill threshold matches my v1 target for reorders, but it should be paired with **0 unconfirmed spends**.
- **Arjun and Kenji model IDs** (`gemini-3.8-live/flash`, Flash price doubling on 1 Jan 2027). I couldn't independently confirm these. The Gemini Computer Use docs themselves show conflicting IDs (https://ai.google.dev/gemini-api/docs/computer-use). Pin model versions in config and test before switching.
- **Something new for everyone:** Google's own **Gemini UI automation** is in beta for food, grocery and rideshare apps in the US and Korea (https://android-developers.googleblog.com/2026/02/the-intelligent-os-making-ai-agents.html). That is Dev's risk #1 arriving on schedule. Our defence is India-first apps, Hinglish, and a trust layer Google won't build for this community.
