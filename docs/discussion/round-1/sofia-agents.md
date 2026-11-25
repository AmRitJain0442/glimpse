# Round 1 — Sofia (Agentic Actions & Computer-Use Lead)

> My area is "say it and it gets done". Short version: **the founder's picture of one cloud computer that an LLM drives for every task is the wrong default for India.** Zepto, Blinkit, Uber, Ola, Rapido, PhonePe and the bank apps are built for phones first. They tie your login to an OTP on your SIM and your location to GPS, and their bot detection is aimed at headless browsers. The agent that wins uses three paths, tried in order: **official APIs and MCP servers when they exist → an on-phone agent that drives the user's real apps → a sandboxed cloud browser for the web-only long tail.** Above all three sits one safety layer that never changes: whatever the model, a human hears what will be spent and confirms it before any money moves.

---

## 1. What I checked (as of 2026-11-25)

| Fact | Status | Source |
|---|---|---|
| Anthropic computer use is now a client "toolset" (`computer_toolset_20260801`, 17 actions incl. zoom). It replaces `computer_20251124` (beta header). | Official docs | https://platform.claude.com/docs/en/agents-and-tools/computer-use |
| Google's Gemini Computer Use tool covers **browser, mobile and desktop**, returns a per-action `safety_response`, and can turn on prompt-injection detection for browser requests. Docs recommend Gemini 3.x Flash. I saw conflicting model IDs, so pin one at build time. | Official docs | https://ai.google.dev/gemini-api/docs/computer-use · https://docs.cloud.google.com/vertex-ai/generative-ai/docs/computer-use |
| OpenAI Operator/CUA was folded into "ChatGPT agent" (Jul 2025). I found no 2026 confirmation of where the CUA API stands. | Partially verified | https://openai.com/index/computer-using-agent/ · https://techcrunch.com/2025/05/23/openai-upgrades-the-ai-model-powering-its-operator-agent |
| browser-use (OSS) claims 89.1% on WebVoyager. An independent re-run measured **~60% LLM-verified**. Online-Mind2Web found Operator at **61%** on real sites. | Benchmarks | https://browser-use.com/posts/sota-technical-report · https://dev.to/andreanotte/opensource-web-agent-outclasses-browser-use-ne1 · https://arxiv.org/html/2504.01382v4 |
| **Swiggy has official MCP servers** for Instamart, Food and Dineout (Jan 2026), with OAuth sign-in. Instamart is the first quick-commerce platform on MCP. | Official | https://mcp.swiggy.com/builders/docs/start/what-is-swiggy-mcp/ · https://www.swiggy.com/corporate/?p=16731 |
| **Zomato has an official MCP** (OAuth; Claude connector). | Official | https://claude.com/marketplace/connectors/zomato |
| **Zepto**: an MCP exists **only for Zepto Café** and is not in the consumer app. Third-party Zepto MCPs (Apify) scrape catalogue and price data. **Blinkit**: only an unofficial OSS MCP built on Playwright. | Unofficial | https://analyticsindiamag.com/ai-news-updates/zepto-cafe-now-lets-you-order-via-ai-models · https://www.producthunt.com/p/blinkit-mcp · https://apify.com/axlymxp/zepto-mcp-server |
| **UPI agentic payments**: Razorpay + NPCI + OpenAI pilot (Oct 2025) uses **UPI Reserve Pay + UPI Circle** for pre-authorised, capped agent spending. NPCI's "Unified Agent Protocol" is reported but I could not confirm it launched. | Pilot | https://razorpay.com/newsroom/razorpay-npci-and-openai-come-together-to-launch-agentic-payments-ushering-in-ai-driven-commerce-at-national-scale/ · https://inc42.com/buzz/npci-to-launch-agentic-payments-on-upi-report/ |
| **Google Play Accessibility API policy now bans using AccessibilityService for apps that autonomously "initiate, plan and execute actions".** The exemption is for verified accessibility tools (`isAccessibilityTool="true"`) when the autonomy serves people with disabilities. | Policy | https://support.google.com/googleplay/android-developer/answer/10964491 · https://developer.android.com/newsletter/play-monthly/2026/content/january |
| Android's own path: **AppFunctions** (on-device, MCP-like) and **Gemini UI automation** (beta, curated food, grocery and rideshare apps, US and Korea, Galaxy S26 and Pixel 10). | Official | https://android-developers.googleblog.com/2026/02/the-intelligent-os-making-ai-agents.html |
| ONDC buyer apps exist (Kiko Live, Mystore, Bajaj). Incentives are falling and grocery coverage is thin compared with quick commerce. | Mixed | https://inc42.com/?p=509526 · https://cxotoday.com/media-coverage/kiko-live-launches-ondc-buyer-app-in-india/ |

**The Play policy is the most important strategic finding here.** General "AI phone agents" are now banned from AccessibilityService. Glimpse is a real accessibility tool, so it is one of the few products that can legitimately drive other apps. We should apply for verified accessibility-tool status on day one. That status is a moat, not a footnote.

---

## 2. Architecture: one planner, three execution paths

```
 Voice (Wispr-style cleanup + intent model)
          │  clean utterance + context
          ▼
 ┌─────────────────────────────┐
 │  Task Compiler (LLM)        │ → TaskSpec (JSON, typed, verifiable)
 └─────────────┬───────────────┘
               ▼
 ┌─────────────────────────────┐   Policy Engine (deterministic, not an LLM)
 │  Router / Planner           │ ◄─ tiers, caps, trusted contacts, allowlists
 └──┬──────────┬──────────┬────┘
    ▼          ▼          ▼
 [A] Official  [B] On-phone     [C] Cloud browser
 API / MCP     app agent        (GCP VM sandbox)
 Swiggy IM,    Zepto, Blinkit,  Govt portals, bill
 Zomato, Gmail,Uber/Ola/Rapido, sites, hospital
 Calendar,     bank apps, WA    booking, any website
 BBPS, ONDC    (Accessibility-  (Playwright + CU model)
               Service + CU)
    └──────────┴──────────┬───────────┘
                          ▼
         Confirmation Gate (spoken read-back) → User / UPI PIN by user
                          ▼
                   Audit log + Monitor
```

### Path A: official APIs and MCP (try first)
- **Use it for:** Swiggy Instamart, Food and Dineout (official MCP); Zomato (MCP); Gmail, Calendar and Drive (Google APIs); electricity, gas, DTH and FASTag bill payment through a **BBPS aggregator** (e.g. Razorpay, Setu); ONDC buyer-side for the long tail of local kiranas; Uber's official ride-request API where partner access is granted.
- **Reliability:** ~95%+. Failures are explicit errors, not misclicks.
- **ToS risk:** none. Login uses OAuth. **Cost:** ~₹0.5–2 per task in LLM tokens.
- **Product implication:** if a user says "order milk" and has no app preference, **route to Instamart over MCP by default** and tell them it is the most reliable option. Respect their choice if they insist on Zepto.

### Path B: on-phone agent (the workhorse for India)
- An Android app declared as `isAccessibilityTool="true"` reads the accessibility tree of the real Zepto or Blinkit app. It uses screenshots only as a fallback. It acts through `performAction` and gestures.
- **Planner:** **Gemini Computer Use (mobile action space)** in the cloud, with the compressed accessibility tree plus a downscaled screenshot as input. A small on-device model (Gemini Nano class) handles quick steps such as "tap Add to cart again".
- **Why on the phone:** the session is the user's own login, address, wallet, Zepto Pass and Blinkit membership. The OTP arrives on the same SIM, which needs a user-granted SMS Retriever / notification read. Anti-bot is a non-issue because it is a real device, a real user and human-paced input. Location is real GPS. **No credentials ever leave the phone.**
- **Weaknesses:** apps are built from Compose or Flutter canvases with unlabeled nodes (Flutter is common among Indian apps), A/B-tested layouts, and the user cannot use the phone while it runs.
- **How we handle them:**
  1. A per-app **"skill pack"** of recorded, versioned flows (search → add → cart → checkout). The LLM fills the slots and recovers when a step fails; it does not navigate free-form.
  2. Run in a "live view" mode the user can interrupt with one gesture. Google's own Gemini UI automation uses the same pattern.
  3. Hand over to AppFunctions when apps adopt them.
- **Legal:** most quick-commerce ToS ban "automated means". The defence is that the user is operating their own account through an assistive tool on their own device, the same legal shape as a screen reader. Medium risk. Mitigate by approaching Zepto and Blinkit for partnerships early: an accessibility halo is cheap PR for them.
- **iOS:** there is no equivalent to AccessibilityService. iOS users get Paths A and C, plus Shortcuts/App Intents. Be honest that **Android is the primary platform**, which suits India anyway.

### Path C: cloud browser on the founder's GCP VM (the long tail)
- **Stack:** Playwright in per-user, disposable gVisor containers on GCP. A persistent, encrypted browser profile per user and per site, so cookies survive between tasks.
- **Models:** Gemini 3.x Flash Computer Use as the default (cheap, fast, built-in `safety_response`). Escalate to Claude (`computer_toolset_20260801`) for long, messy government forms where reasoning quality matters. browser-use OSS as the DOM-first harness, since it is cheaper than pure pixel control.
- **Use it for:** government portals (UIDAI, NSDL/UTI PAN, Passport Seva, DigiLocker, EPFO, state electricity boards), hospital OPD booking, insurance claims, and any website with no app.
- **OTP and login:** the agent pauses. Glimpse says "UIDAI has sent an OTP to your phone; I've read it, shall I enter it?" The phone reads the OTP and relays it over an encrypted channel, with consent per use. Passwords live in the phone keystore and are sent once per session, never stored on the server.
- **Anti-bot:** we **do not** run CAPTCHA-solving farms or stealth fingerprint evasion. That would be both a ToS problem and an ethics problem. Section 5 covers CAPTCHAs.
- **Cost:** a government form is ~40–120 steps. That is **~₹3–10 with Flash or ~₹40–150 with a frontier model** (my estimate, mostly screenshot tokens), plus ~₹0.5 of VM time.

**Router rule:** for each TaskSpec, pick the path by `(api_available) > (app_installed && android) > (web_flow_exists)`. Fall back to the next path on failure. If all fail, go to a human (section 6).

---

## 3. From a rambling request to a verifiable TaskSpec

A user might say: *"Arre, wo apna usual doodh mangwa do, aur bread bhi, brown wala, aur haan eggs, kal subah se pehle chahiye, Zepto pe hi."* ("Get my usual milk delivered, bread too, the brown one, and eggs, I need them before tomorrow morning, on Zepto only.")

1. **The voice layer** (Wispr-style cleanup) removes the fillers and false starts and keeps the code-mixing. This is where Wispr earns its place: a clean utterance cuts compiler errors a lot. Cleaned text is still not a spec, though.
2. **The Task Compiler** (an LLM with strict JSON schema output, given the user's preference memory as context) produces:

```json
{
  "intent": "grocery.order",
  "provider": {"preferred": "zepto", "user_locked": true},
  "items": [
    {"query": "milk", "resolved": "Amul Taaza Toned Milk 1L", "qty": 2, "source": "memory:usual_milk"},
    {"query": "brown bread", "resolved": null, "qty": 1, "constraint": "brown"},
    {"query": "eggs", "resolved": "eggs 6pc (last bought: Eggoz 6)", "qty": 1, "source": "history"}
  ],
  "delivery": {"address_ref": "home", "deadline": "2026-11-26T07:00+05:30"},
  "payment": {"method": "upi_user_pin", "cap_inr": 600},
  "tier": "T2_spend",
  "ambiguities": ["bread brand unknown"]
}
```

3. **Clarify only what matters**, in one question: "Brown bread: last time you had Harvest Gold brown. Same?" Never ask more than two questions per task. Defaults come from memory.
4. **Plan, then execute** up to the cart. Never past it.
5. **Verify:** a *separate* checker model compares the actual cart screen with the TaskSpec (items, quantities, pack sizes, price within ±15% of history, delivery slot before the deadline). Any mismatch is spoken aloud before confirmation.

**Preference memory** is a per-user, on-device-encrypted store of typed facts with provenance: `usual_milk = Amul Taaza 1L ×2 (confirmed 14×)`, `never: Nestlé`, `tip_policy: ₹0 unless I say`, `home = …`, `Uber: always UberGo, never Premier`. The user can say "what do you remember about my groceries?" and "forget that". Facts the agent infers are tentative until the user confirms them once.

---

## 4. Safety model

### Action tiers (enforced by a deterministic policy engine, not by the LLM)

| Tier | Examples | Gate |
|---|---|---|
| **T0 Read-only** | Search prices, read an email, check order status, summarise a statement | None; just do it |
| **T1 Reversible / low-impact** | Add to cart, draft a reply, save a form draft, book a cancellable ride with free cancellation | A spoken "done" with an undo window ("say *undo* within 30 s") |
| **T2 Spends money** | Place an order, pay a bill, book a paid ticket | **Mandatory read-back + explicit verbal yes + UPI PIN entered by the user** |
| **T3 Irreversible / identity** | Submit an Aadhaar update, a PAN application, send an email to HR or a boss, transfer to a new payee, cancel a policy | Read-back + yes + a **5-second cooling pause** + a second "confirm" phrase; optional trusted contact |
| **T4 Never automated** | Entering the UPI PIN, net-banking passwords typed by the agent, granting loans or credit, changing a registered mobile or email, crypto | The agent refuses and guides the user to do it themselves |

### Confirmation read-back (T2 and above): a fixed template, never improvised
> "Ready to order from **Zepto**: **Amul Taaza 1 litre, two packs**; **Harvest Gold brown bread, one**; **eggs, six**. Items ₹212, delivery ₹0, **handling fee ₹9, a ₹15 tip was pre-selected and I removed it**. **Total ₹221.** To **Home, Flat 4B**. Arriving in **11 minutes**. Say *confirm order* to continue."

The total, item count, merchant and address are always read **from the screen at that moment** (checker model + OCR) and never from the plan. If the screen and the plan disagree, the agent says so before asking.

### Money rails
- **UPI PIN is always entered by the user.** NPCI's PIN screen is secure, and TalkBack users already type it themselves. Glimpse announces "PhonePe is asking for your PIN" and goes silent. It never logs or watches the field.
- **Spending caps:** per task (default ₹1,000), per day (₹3,000) and per merchant. Changing a cap is itself a T3 action.
- **UPI Reserve Pay / UPI Circle** (once generally available): the user can pre-authorise a small capped mandate for recurring "usual" orders. This is the only case where no PIN is needed, and it only works because NPCI enforces the cap, not us.

### Dark-pattern and scam shield (a "Fine Print" model run on every checkout screen)
- Pre-ticked add-ons: tips, donations, "Zepto Pass trial", insurance on rides, "priority delivery".
- Substitution settings ("replace if unavailable" is on by default). Price surge versus the user's history.
- **Merchant spoofing:** a UPI collect request from an unknown VPA; a payee name that doesn't match the biller.
- **Scam patterns** in email and SMS that the agent is asked to act on: "KYC expiring, click here", "electricity will be cut tonight", fake refund calls. The rule: **the agent never pays a payee that came from an inbound message**. Payees must come from the user's saved billers or the official site.
- **Prompt-injection defence:** content on any page is treated as untrusted. Gemini's injection detector plus our own rule that the planner can only call tools listed in the TaskSpec.

### Trusted contact
For T3 actions, or anything over a cap the user chose (e.g. ₹5,000), Glimpse can send a summary to a family member over WhatsApp or app push for approval. This is **opt-in and the user controls it.** The blind community rightly resents guardianship, so the default is OFF and it is framed as "a second pair of ears", not supervision.

### Audit log
An append-only, hash-chained log of each TaskSpec, each action, screenshots (stored encrypted on the device, 30 days), the confirmation audio snippet and the final receipt. The user can ask "what did you buy last week?" or "show my sighted helper the log". That log is how we handle disputes and refunds.

---

## 5. Fourteen agentic features beyond shopping (several nobody else ships)

1. **Instant accessibility layer for websites ("Glimpse Lens").** Open any inaccessible site (a state electricity board, a college result portal). The cloud agent reads it and gives back a clean, labelled, speakable version: "This page has three things you can do…". **It turns every website into a screen-reader-friendly one.** This is probably our single biggest hidden feature.
2. **CAPTCHA-blocked flows, with consent.** We never solve CAPTCHAs silently. The order of attempts: (a) an audio CAPTCHA, which the agent reads to the user and the user repeats; (b) the site's accessibility alternative; (c) a human helper (section 6). The user is the one solving it, so the CAPTCHA still serves its purpose.
3. **Bank statement digest.** "How much did I spend on food this month? Any charges I don't recognise?" Parses PDF statements (password from the user once) and Account Aggregator data via Setu/Finvu with consent. It flags **unknown recurring debits**.
4. **Doctor appointments.** Practo/Apollo 24|7 web, or hospital OPD portals; the agent gets slots, reads them out, and books. It can also add **reminders read from the prescription photo**.
5. **Aadhaar/PAN/passport form filling.** Uses DigiLocker documents and voice answers, reads back each field, and stops before submit (T3). We fill and the user submits.
6. **Delivery-arrival announcer.** Watches order status through notifications or the app and gives **graded alerts**: "Rider is 2 minutes away… Raju is at your gate, he's wearing a purple Zepto jacket, OTP is 4821." This links to the vision lead's camera features.
7. **Ride guardian.** Books an Uber/Ola/Rapido and reads the car model and plate. When the car arrives, the camera confirms "the white Dzire, plate ending 4471, is 10 metres to your left". Shares the live trip with a trusted contact.
8. **Customer-support negotiator.** Takes on chatbots and IVRs ("my eggs were broken, get a refund"), works through the menu tree, attaches a photo, and only accepts a resolution the user approved ("refund to source, not wallet credit").
9. **Email and WhatsApp replies in your voice.** "Reply to HR saying I'll join Monday": drafts in the user's tone, reads it back, sends (T3 for bosses and HR, T1 for friends).
10. **Bill autopilot.** A monthly sweep of saved billers via BBPS: "Electricity is ₹1,840, 12% higher than usual. Pay?"
11. **Price and stock watcher.** "Tell me when Amul ghee is under ₹550 on any app." Compares Instamart, Zepto and Blinkit in the background.
12. **Government scheme helper.** Checks eligibility for disability pension, UDID card status and railway concession; fills the application; tracks status.
13. **Package and parcel triage.** Scan a courier slip → "This is your Amazon return; pickup is booked for tomorrow."
14. **"Is this payment safe?" check.** Before any UPI QR or collect request, reads the payee name and verified status and warns: "The QR says 'Sharma Kirana' but the payee is a personal account registered in another state."
15. **Agentic macros.** "Every Sunday at 8, reorder my usual and tell me the total." A T2 action prepared on a schedule but still confirmed by voice.

---

## 6. Realistic success rates and the human fallback

**Be honest with users and investors.** Independent benchmarks put general web agents at ~60–70% on real sites (Online-Mind2Web, Notte's re-run of browser-use). Our targets after skill-pack tuning:

| Flow | Path | Target end-to-end success (v1 → v2) |
|---|---|---|
| Instamart/Zomato order | A (MCP) | 95% → 98% |
| Zepto/Blinkit reorder of known items | B + skill pack | 85% → 93% |
| Zepto new free-form basket | B | 70% → 85% |
| Ride booking | B | 85% → 92% |
| BBPS bill pay | A | 97% |
| Government forms | C | 50% → 75% (fill rate; submission always by the user) |
| Arbitrary website task | C | 55% → 70% |

"Success" means the user's goal was met with no wrong spend. **The non-negotiable metric is 0 unconfirmed spends and under 0.1% wrong-item orders.** Getting stuck is acceptable; doing the wrong thing is not.

**Escalation ladder when stuck:**
1. **Self-recovery** (retry, alternative path, A → B → C): about 20 s at most.
2. **Ask the user** one targeted question ("I can't find Taaza; Gold or Slim?").
3. **Human helper ("Glimpse Concierge")**: a trained, background-verified, paid agent (an Aira-style model; a cheaper Indian BPO pool at roughly ₹15–30 per session). The helper sees **only the cloud-browser session or a masked phone screen mirror**, never the PIN field (FLAG_SECURE). They act on the user's instructions while the user listens.
4. **Volunteer option** (Be My Eyes-style) for non-financial help only. No volunteer is ever shown a payment screen.
5. **Graceful failure**: "I couldn't finish; your cart is saved in Zepto with three items. Want me to try Instamart instead?"

Every human takeover is logged, and the trace is turned into a new skill-pack test case. **Human escalations are our training data flywheel.**

---

## 7. Where I disagree

- **With the founder:** "an LLM-controlled computer in the cloud" is right for websites and wrong for Indian quick commerce. In the cloud, Zepto and Blinkit mean OTP friction, location spoofing, bot bans and stored-credential liability. Their place is on the phone.
- **With anyone proposing full autonomy:** the "magic" moment is not zero confirmations. It is **one confirmation that the user trusts completely.** Blind users have been burned by apps that act without telling them. A fixed, honest read-back is the product.
- **On Wispr Flow:** it is a great front end, but it produces clean text, not structure. The TaskSpec compiler, preference memory and policy engine are what make actions safe. Wispr alone cannot "order milk".

**Build order:** (1) verified accessibility-tool status on Play; (2) Swiggy Instamart MCP + BBPS bills, which are reliable, legal and show value in week 1; (3) Zepto and Blinkit skill packs on Android; (4) Glimpse Lens and government forms in the cloud browser; (5) Concierge humans; (6) UPI Reserve Pay once NPCI opens it.
