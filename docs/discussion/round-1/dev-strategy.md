# Round 1 — Dev (Product Strategist & Red-Team Skeptic)

> One-line thesis: **"Seeing" is now free and commoditised. "Doing" is still unsolved, and nobody does it in Hinglish on a ₹12k Android phone.** If Glimpse is a better describer, it dies. If it gets real errands done end to end inside apps that are hostile to screen readers, it wins.

---

## 1. Competitive teardown (verified Nov 2026)

| Player | What it does today | Price | Weakness we can exploit |
|---|---|---|---|
| **Be My Eyes / Be My AI** | GPT-class scene description, volunteer video calls, brand service directory. On Ray-Ban/Oakley Meta hands-free via "Hey Meta, Be My Eyes", plus Groups/trusted contacts (CSUN, Mar 2026). Launched **Be My Eyes Workplace** (Feb 2026), a desktop AI agent that describes on-screen content, with one-click human escalation. | Free to users; B2B funded | Describes and connects, but doesn't **act**. Workplace AI is the closest threat: it shows they're moving from the camera to the screen. Weak in Indian languages and Indian commerce. [bemyeyes.com/?p=21194035](https://www.bemyeyes.com/?p=21194035), [Workplace](https://www.bemyeyes.com/business/?p=4072) |
| **Google Gemini Live "Guided Vision"** | Launched **1 Oct 2026**. Real-time voice-driven visual help, reachable from TalkBack and the accessibility shortcut, **free** on supported Android phones. | Free | This is the existential one: the platform owner gave away our "eyes" layer. It describes and guides, but doesn't yet run multi-step tasks inside third-party apps for blind users. [blog.google](https://blog.google/innovation-and-ai/products/gemini-app/guided-vision-gemini-live/) |
| **Google Lookout** | Text, currency, food labels, documents, Gemini Q&A on images | Free | Snapshot tool, no agency. Being absorbed into Gemini. [support.google.com](https://support.google.com/accessibility/android/answer/9031274) |
| **Microsoft Seeing AI** | Channels for text, document, product, person and scene, plus GPT descriptions | Free | No 2026 news found. iOS-first legacy, no action layer. |
| **Envision (app, Ally, Ally Solos glasses)** | Ally conversational assistant; Solos glasses at a $399 launch price, $699 list | Hardware plus Ally Pro (~$200/yr) | Expensive for India. Glasses dependency. [letsenvision.com](https://www.letsenvision.com/blog/ally-solos-glasses) |
| **Aira** | Professional human visual interpreters. Free Access AI image chat, free "Aira Verify" human check of the AI's answer, 5 free minutes every 48h | ~$29+/mo plans (user-reported) | US-centric and costly. But **Aira Verify (human confirms the AI's answer) is the right trust pattern, and we should copy it.** [aira.io](https://aira.io/explorer-tips-how-to-get-free-aira-minutes) |
| **Meta Ray-Ban / Oakley Meta** | Meta AI "detailed responses", Be My Eyes calls, live captions on Display | ~₹30k+ hardware | Great form factor. Closed ecosystem, no agentic commerce, privacy optics. [meta.com](https://www.meta.com/ai-glasses/blind-visually-impaired/) |
| **OrCam MyEye** | Offline clip-on OCR and face recognition | ~$2–4k | Premium niche. Consumer momentum has faded (not re-verified for 2026). |
| **WeWALK Smart Cane 2, Sunu Band** | Obstacle detection, navigation, voice assistant | WeWALK £849 ex VAT (RNIB) | Mobility hardware. Not our fight. We integrate with it, we don't compete. [RNIB](https://shop.rnib.org.uk/products/wewalk-smart-cane-2-ai) |
| **Torchit "Jyoti AI" glasses (India)** | OCR and object recognition. Wireless model launched Jul 2026 with Blind Relief Association. Claims 40k+ users | ~₹20–30k | **Proves Indian NGO distribution works.** Reading and recognition only, no agency. [telecomtalk](https://telecomtalk.info/torchit-builds-ai-glasses-for-blind-users/1012697/), [newkerala](https://www.newkerala.com/news/a/blind-relief-association-launches-jyoti-ai-vision-glasses-611.htm) |
| **SHG Technologies (Bengaluru)** | Smart Vision Glasses with OCR, obstacles, faces | Hardware | Same category as Torchit. [YourStory](https://yourstory.com/2025/05/shg-technologies-smart-vision-glasses) |

### The open gap
1. **Nobody acts.** Every product above ends at "here's what I see" or "here's a human". The blind user still has to drive an inaccessible Zepto, IRCTC, electricity-board or UPI-merchant app by hand.
2. **The Indian apps are inaccessible, and a court has said so.** Mission Accessibility took Swiggy and Zepto to the Delhi High Court over screen-reader incompatibility, unlabeled buttons and missing product details ([Inc42](https://inc42.com/buzz/hc-notice-to-swiggy-zepto-over-unfriendly-apps-for-visually-impaired)). The pain is documented and has legal weight under the RPwD Act, 2016.
3. **Hinglish plus regional languages on a budget Android phone.** Western players treat India as an afterthought.

---

## 2. The wedge

**Positioning:** *"Glimpse gets it done. Tell it what you need in your own words, and it works the apps that ignore your screen reader."* Internally: **the first assistant that both SEES and DOES, built for TalkBack users in India.**

**Beachhead segment:** urban, smartphone-native blind and low-vision Indians aged 18–40 (students and early-career professionals) on Android with TalkBack, in the top 8 metros where quick-commerce exists. They're already digital and already frustrated, they talk to each other (WhatsApp groups, NAB/Saksham/Xavier's networks), and they'll forgive a beta. **Not** elderly late-onset low-vision users. They're a bigger market but need a different, simpler product later.

**Beachhead job:** *"Reorder my usual groceries / medicines / recharge my phone / pay my electricity bill, without sighted help."* These are high-frequency, measurable, and painful today.

**Why now:**
- **Vision is free** (Guided Vision, Be My AI), so the user's expectation of AI eyes is already set and we don't have to build it.
- **GUI agents work** well enough on mobile screens with VLMs plus accessibility-tree grounding.
- **Cheap multimodal tokens.** Live API rates are roughly $1/M for image and video input and $3/M for audio input ([tokenkarma](https://tokenkarma.app/blog/gemini-live-api-pricing-voice-agents-2026/), check against [ai.google.dev/pricing](https://ai.google.dev/gemini-api/docs/pricing)).
- **Hinglish speech is solved enough.** Wispr Flow launched a Hinglish model and ₹320/mo India pricing ([TechCrunch](https://techcrunch.com/2026/05/09/voice-ai-in-india-is-hard-wispr-flow-is-betting-on-it-anyway/)).
- **Regulatory tailwind.** The RPwD Act litigation pressure on platforms works in our favour.

---

## 3. Red-team of the founder's idea

### 3.1 Is Wispr Flow load-bearing? **No. As specified, it's a vanity dependency.**
- Wispr Flow is a **dictation keyboard**. It turns speech into polished *text in a text field*. A blind user's core loop is **conversation and command**: barge-in, follow-up questions, "wait, no, the other one". Gemini Live's native audio already does speech-in, reasoning and speech-out in one low-latency stream. Putting Wispr in front adds a hop, a second vendor and a second bill. It also doesn't do the conversation-turn management the user actually needs.
- It does have an official API (WebSocket and REST, client JWT tokens, [api-docs.wisprflow.ai](https://api-docs.wisprflow.ai/)) and an Android app with a floating bubble ([9to5Google](https://9to5google.com/2026/02/23/flow-dramatically-improves-android-voice-typing-without-replacing-gboard/)). **Floating overlays and TalkBack often fight over focus**, so that needs testing with real users before anyone treats it as an asset.
- **Where Wispr genuinely earns a slot:** *composition*. That means writing a WhatsApp reply, an email to HR or a complaint, in Hinglish, with personal-dictionary names. Screen-reader typing is painfully slow, and clean dictation there is a real accessibility win.
- **My answer to the founder's question ("why not plain voice commands?"):** for *commands*, plain voice is right. Use Gemini Live / native-audio STT. The role Wispr should play is the **"intent and compose layer"**: messy, code-switched speech goes in, and either a clean structured intent or polished text comes out. We define that as **our own interface** (`speech → {intent | composed_text}`) and use Wispr as one swappable provider behind it. If Wispr disappears tomorrow, Glimpse must still work. **Ship the MVP without Wispr**, and add it in Phase 2 behind the abstraction if A/B tests show it improves composition.

### 3.2 Platform risk
- **Google is both our supplier and our competitor.** Guided Vision is free. If Gemini ships agentic Android control for accessibility users, our wedge narrows. Mitigation: move faster in India-specific flows, own the trust layer (verification, human fallback, error guarantees), and own NGO and government distribution. Stay model-agnostic (Gemini, GPT, Claude, Qwen-VL on our GCP).
- **Model churn.** Gemini 3.1 Flash Live Preview and 2.5 Native Audio previews were reportedly shut down on 17 Nov 2026. Never hard-code a preview model, and keep an eval harness so we can swap models in a day.
- **Zepto/Blinkit ToS and bot-blocking.** A **cloud headless browser ordering on Zepto is a ToS violation waiting to be blocked**: device fingerprinting, OTP login, CAPTCHAs, account bans. **Strong recommendation: run the agent on the user's own phone through an Android `AccessibilityService`**, the same mechanism TalkBack uses. That means the user's own logged-in app session, IP and device. It's legally framed as assistive technology acting for a disabled user, which is defensible under the RPwD Act. Google Play allows AccessibilityService use for genuine accessibility tools (`isAccessibilityTool`). It also explains why we're **Android-first**: iOS has no cross-app control API, and Android has more than 90% share in India.
- **UPI.** Never automate the PIN. The agent drives up to the payment sheet, reads back the amount and merchant, and the user enters the PIN. That one rule removes most of our financial liability.

### 3.3 Liability
- **Navigation:** we will **not** claim obstacle avoidance or safe street crossing in the MVP. The cane or guide dog stays primary. A single "the road is clear" hallucination is a death. Scene description stays labelled informational.
- **Medication:** read the label with OCR *and* a VLM, cross-check both, give the confidence out loud, and **refuse dosage advice**. When confidence is below threshold, the default is "I'm not sure, want me to call [trusted contact]?" Borrow Aira's human-verify pattern.
- **Wrong orders:** confirm the cart aloud before payment, item by item, with quantities and total. Log it so users can dispute.

### 3.4 Privacy (always-on camera)
- **Kill the "always-on camera" idea for v1.** It's a battery, cost, bystander-privacy and DPDP problem all at once. Use push-to-look and push-to-talk.
- **DPDP Act 2023 / Rules 2025:** notified 13 Nov 2025. Consent-manager rules apply from 13 Nov 2026, and the bulk of obligations (notice, consent, security, breach reporting, SDF duties) from **13 May 2027**, roughly when we'd scale ([Legal500](https://www.legal500.com/firms/237811-saga-legal/c-india/news-and-developments/the-privacy-timer-starts-now-analysing-the-dpdp-rules-and-its-18-month-countdown)). Disability data plus camera frames make us a likely candidate for heightened scrutiny. **Design in from day 0:** no frame retention by default, on-device redaction, no stranger face recognition, granular consent, and an India data region (GCP Mumbai/Delhi).
- **GDPR (global phase):** health and disability data and biometrics are Art. 9 special categories, so we'd need explicit consent and a DPIA.
- **Bystanders:** an audible or visual capture indicator if we ever do wearables, and face blurring before anything goes to the cloud where feasible.

### 3.5 Unit economics vs ability to pay
- A naive design that streams Gemini Live video for 30 min/day comes to ~900 min/month. Token rates suggest a few cents per minute, but the Live API **re-bills the accumulated context every turn**, so real-world cost is **$0.03–0.10/min, or $27–90/user/month**. Indian willingness to pay for this segment is **₹0–199/month**. **Always-on Live streaming kills the business.**
- **Target COGS: under ₹40 (~$0.50) per active user per month on the free tier, and under ₹100 on paid.** How we get there:
  - Run on-device first: ML Kit OCR, a small YOLO-class detector, and on-device ASR for wake and intent.
  - Use snapshot calls to a Flash-class VLM (one frame at a time).
  - Agent steps should use the **accessibility tree** (text, cheap) and fall back to screenshots only when nodes are unlabeled.
  - Live sessions are on-demand and time-boxed.
- **Self-hosting VLMs on the founder's GCP VMs is not cheaper at MVP scale.** An idle L4 or A100 costs ₹40k–2L a month whether there's one user or a thousand. Self-host later, for privacy-tier and offline needs.

### 3.6 Battery and connectivity
Camera, inference and 4G drain a ₹12k phone fast. Design for the ~2–3 hours a day the user is actively using it, not all day. Indian urban networks are good on average and terrible in lifts, metros and basements. Agent tasks therefore need **resumable state**: "I lost network at checkout, nothing was ordered, resume?". Reading must work **offline** (on-device OCR).

### 3.7 Trust after one hallucination
In this community, one confident wrong answer about money, medicine or a road gets shared across WhatsApp groups within a day. Trust is the product. That means calibrated uncertainty, out-loud confidence, readback before any irreversible action, human fallback, and a public error log or changelog.

### 3.8 Scope creep
"The best project humankind has ever seen" usually ends with nothing shipped. Glasses, navigation, laptop agents, a local VLM fleet, face recognition and 12 languages in v1 means zero users in month 6. **Ship one job that works 95% of the time, not twenty jobs that work 70%.**

---

## 4. Business model, metrics, MVP, roadmap

### Business model
1. **Free forever:** look and read (on-device plus capped cloud snapshots), Screen Sight (explains any inaccessible screen), and 10 agent tasks a month. We can't charge for what Google gives away.
2. **Glimpse Plus ₹149/month or ₹1,299/year:** unlimited agent tasks, priority human fallback, more languages, compose mode.
3. **B2B2C sponsorship (the real revenue):**
   - **CSR:** Companies Act §135 requires 2% CSR spend. Pitch "sponsor 1,000 blind users' independence for a year" to banks, telcos and quick-commerce firms.
   - **NGOs:** distribute through NAB, Blind Relief Association (the Torchit precedent), Saksham, Xavier's Resource Centre and the Enable India network.
   - **Government:** ADIP already lists **"Accessible Smart Phone"** as an aid for visually impaired persons ([Lok Sabha answer](https://eparlib.sansad.in/bitstream/123456789/3015726/1/AU74_r4QUzk.pdf)), and Tamil Nadu runs a separate free-smartphone scheme. Get Glimpse **pre-installed on scheme-distributed phones**. Ceiling norms are unconfirmed, so we need to verify with DEPwD.
4. **Platforms (later, carefully):** "accessibility partner" deals with Zepto, Swiggy, banks and IRCTC under RPwD pressure. They get compliance and we get official APIs (which removes ToS risk). Never let a partner pay for product placement in the agent's choices.
5. **Employers (Phase 3):** a workplace desktop agent, the Be My Eyes Workplace model, for India's IT and BPO employers with disability-hiring goals.
6. **Insurers:** low priority. Hard to sell and slow.

### North-Star metric
**Weekly Independent Tasks Completed (WITC):** real-world tasks per active user per week completed end to end *without sighted human help*, as confirmed by the user's post-task "Did that work?" or by a successful order or payment.

Guardrails:
- **Critical Error Rate** under 0.5% of tasks (wrong item paid for, wrong medication read, wrong amount)
- **Fallback rate** (handoff to a human)
- **D30 retention** of 40% or more
- **COGS per MAU** under ₹40

### Ruthless MVP (10–12 weeks, Android only, English + Hindi + Hinglish)

| In | Out (explicitly) |
|---|---|
| **Screen Sight:** a TalkBack-compatible overlay. "What's on this screen?" and "Where's the add-to-cart button?" The VLM labels unlabeled elements and speaks them | iOS, laptop and desktop agents |
| **One agentic vertical, end to end: grocery reorder on ONE quick-commerce app** (pick Blinkit or Zepto after testing which accessibility tree is more workable), via on-device AccessibilityService. Spoken cart readback, then the user enters the UPI PIN | Glasses and wearables |
| **Phone recharge or a single bill-pay flow** as the second task (high-frequency, low-risk) | Navigation and obstacle detection |
| **Look:** push-to-look describe and read (on-device OCR, plus a Flash snapshot) with spoken confidence, and a medication-label mode with no dosage advice | Always-on camera, stranger face recognition |
| **Human fallback:** one tap to a trusted contact via WhatsApp video with screen and camera context | Wispr Flow integration (Phase 2, behind the abstraction) |
| Voice in via Gemini native-audio or Live, time-boxed. Push-to-talk on a hardware key | Self-hosted VLMs on GCP |
| Eval harness: 200 scripted tasks across 10 phones, run nightly | More than 3 languages, multi-app agent |

**Build plan:**
- **Weeks 0–2:** 20 user interviews plus a co-design panel of 8 paid blind testers, who stay with us through launch.
- **Weeks 3–8:** build.
- **Weeks 9–12:** closed beta with 100 users through one NGO partner.

### Phased roadmap to the moonshot
- **Phase 1 (M0–3):** MVP as above. Prove WITC rises above 2 per week and the critical error rate stays under 0.5%.
- **Phase 2 (M4–9):** five or more apps (Swiggy, IRCTC, DigiLocker, bank apps, electricity boards). Compose mode (Wispr Flow behind the interface, A/B against our own STT plus LLM). Add Tamil, Marathi and Bengali. Cross-app memory of "my usual". Launch Plus. First CSR and ADIP pilots.
- **Phase 3 (M9–18):** wearable camera input (Meta glasses via their developer toolkit if access allows, or a cheap clip camera), an indoor "find my thing" mode, a desktop agent for employers, and a privacy-tier on-device or self-hosted model on GCP.
- **Phase 4 (M18+, the moonshot):** an ambient companion. Proactive help ("your OTP arrived", "the parcel at the door is from Amazon"), a personal memory graph, global expansion via markets with similar app-accessibility gaps (Indonesia, Brazil, the Gulf), and official platform APIs replacing UI automation.

---

## 5. Top 10 risks and mitigations

| # | Risk | Mitigation |
|---|---|---|
| 1 | Google ships free agentic accessibility in Gemini/TalkBack | Move fast in Indian flows, own trust and fallback, own NGO and government distribution, stay model-agnostic. If Google wins the generic agent, we become the India-specific skill and trust layer on top |
| 2 | Quick-commerce apps change UI or block automation | On-device AccessibilityService (user's own session), self-healing VLM grounding, nightly regression on real apps, pursue partner APIs |
| 3 | A hallucination causes harm (medicine, money, roads) | No navigation claims, readback before irreversible actions, user-entered UPI PIN, spoken confidence, human verify, incident-response process |
| 4 | COGS blows past ability to pay | On-device first, accessibility tree before pixels, capped Live sessions, a per-user cost dashboard from day 1 |
| 5 | Google Play rejects the AccessibilityService use | Build to the Play accessibility-tool policy from day 0, document the disability use case, get NGO letters of support |
| 6 | DPDP non-compliance with sensitive disability and camera data | No retention by default, India region, consent flows, DPO and DPIA before May 2027 |
| 7 | Wispr Flow or Gemini pricing, deprecation or policy change | Provider abstraction for speech, VLM and LLM, a ready second vendor for each, evals to swap within 24h |
| 8 | TalkBack conflicts (focus stealing, double speech) | Blind engineers or testers in the core team, test on Samsung, Xiaomi and Realme skins, follow TalkBack conventions |
| 9 | Scope creep and founder moonshot drift | WITC is the only roadmap filter: anything that doesn't move it waits |
| 10 | Distribution: blind users don't find us or don't trust a startup | Co-design panel, NGO partners, community ambassadors, a transparent error log, free core features |

## 6. Kill criteria (pivot signals)

1. **Agent reliability:** by week 12, fewer than **85%** of scripted grocery reorders complete end to end on the chosen app across 5 phone models. If so, the "DOES" wedge isn't technically ready. Pivot to Screen Sight only (an accessibility-repair layer).
2. **Repeat use:** fewer than **30%** of beta users complete 2 or more independent tasks a week by week 4 of the beta. If so, the job isn't painful enough or we picked the wrong job.
3. **Unit economics:** COGS per active user stays above **₹100/month** after optimisation, with no sponsor willing to cover it. If so, it's not a business in India.
4. **Platform block:** the target app actively blocks AccessibilityService automation, or Play policy rejects us, with no partner path within 3 months. Then pivot to official-API-only verticals (UPI bills, government services).
5. **Commoditisation:** Google or Be My Eyes ships equivalent free agentic ordering in Indian apps with Hinglish *and* our users prefer it in head-to-head tests. Then become a B2B accessibility-agent SDK or audit service for Indian platforms facing RPwD compliance.

---
*Bottom line for the room: build the hands, not the eyes. Google just gave everyone the eyes for free.*
