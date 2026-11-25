# Round 1 — Meera (Lived-Experience & Accessibility Advocate)

> My position as a daily TalkBack user who commutes by metro and pays by UPI: **Glimpse should not be another "describe the scene" app. It should be what I reach for in the 30 seconds when I'm stuck, and it should stay quiet otherwise.** We have describers. We lack something fast, trustworthy, quiet, cheap and agentic.

---

## 1. Jobs-to-be-done across a real day (ranked by pain × frequency)

Scores are 1–5 (lived experience plus Indian blind community feedback). **P×F** = pain × frequency.

| # | Job | When | Pain | Freq | P×F | Why it hurts today |
|---|-----|------|------|------|-----|--------------------|
| 1 | **Inaccessible apps and web**: unlabelled buttons, CAPTCHAs, OTP flows, bank KYC, Zepto/Blinkit carts, Swiggy coupons | All day | 5 | 5 | **25** | TalkBack reads "button, button, unlabelled 37". |
| 2 | **Money**: telling notes apart (the new ₹10/₹20/₹50 sizes are too close), checking a UPI payee name and amount, spotting QR swaps | Several times a day | 5 | 4 | **20** | A single mistake costs real money. Shop QR stickers get pasted over. |
| 3 | **The last 50 metres**: which gate, which shop, where the auto stand is, which metro exit | Every trip | 5 | 4 | **20** | GPS gets me to "nearby". Nothing gets me to the door. |
| 4 | **Bus and vehicle ID**: bus route numbers (often only in Hindi/Marathi LED), auto/cab plate matching for Uber/Rapido/Ola | Daily | 4 | 4 | **16** | Buses don't stop long enough for me to aim a phone. |
| 5 | **Work documents**: scanned PDFs, Excel charts, screen-shared slides on Teams/Meet, image-only emails | Daily | 4 | 4 | **16** | NVDA plus OCR helps, but tables and charts come out as noise. Screen-share is invisible to me. |
| 6 | **Food and medicine**: expiry dates, which strip is Thyronorm vs Metformin, dosage, packet instructions, whether the milk has gone off | Daily | 5 | 3 | **15** | Getting medicine wrong is dangerous. |
| 7 | **WhatsApp images**: forwarded photos, memes, wedding cards, screenshots of payment proofs, school circulars | 20+ a day | 3 | 5 | **15** | Socially I'm half-present. "Haha did you see this 😂" and I can't. |
| 8 | **Appliance displays**: washing machine, microwave, AC remote, induction, geyser, set-top box | Daily | 3 | 4 | **12** | Touch panels with no tactile feedback. |
| 9 | **Clothing**: colour matching, stains, which side is front, saree border | Daily | 3 | 4 | **12** | Apps say "dark greyish brown", not "these go together". |
| 10 | **Mail and paper**: electricity bill amount and due date, courier slips, govt letters, Aadhaar updates | Weekly | 4 | 2 | 8 | Mostly solved by OCR, but nobody summarises "you owe ₹1,840 by 3 Dec". |
| 11 | **Social cues**: who just walked in, is the person smiling, is anyone in the queue in front of me | Daily | 3 | 3 | 9 | Constant face narration is creepy. |
| 12 | **Emergencies**: I'm lost, my phone is at 5%, someone is harassing me, I've fallen | Rare | 5 | 1 | 5 (but catastrophic) | Must work without the internet and without fiddling. |
| 13 | **Leisure**: board games, cricket scorecards on TV, movies with no audio description, photos for my family | Weekly | 2 | 3 | 6 | Nobody builds for joy. |

**Takeaway:** the top two pains are not about seeing the world. They are about **operating inaccessible software** and **trusting money moments**. That is where the founder's agentic idea is strongest and where Be My AI, Seeing AI and Lookout barely play.

---

## 2. Feature brainstorm (29 features)

Tags: **[MVP]** = first 3–4 months, **[v2]** = 6–12 months, **[moonshot]** = research bet. ★ marks the "hidden" ones I don't believe any product ships today.

### A. Software and agentic control: the biggest unmet need
1. **"Do it for me" agent for Indian apps** [MVP]. "Reorder my usual from Blinkit, cash on delivery off, UPI on." It reads back the cart, total and slot **before** paying. Start with Blinkit, Zepto, IRCTC.
2. ★ **Unlabelled-button healer** [MVP]. When TalkBack lands on an unlabelled control, a gesture sends a screenshot crop to a VLM. The guessed label is cached per app version and shared (opt-in, anonymised) with other users, building a crowd-sourced accessibility overlay.
3. ★ **CAPTCHA and OTP shepherd** [MVP]. Reads image CAPTCHAs, auto-fills OTPs, warns before timeouts.
4. **Screen-share narrator for meetings** [v2]. Desktop companion that watches the shared Teams/Meet window and says "Slide 7: bar chart, Q3 revenue up 18%, Pune highest". It speaks only on slide change.
5. ★ **Chart-to-table and table navigator** [v2]. It turns a chart image or scanned table into a real HTML table I can arrow through with my screen reader, instead of a paragraph of prose.
6. **Form-filler with memory** [v2]. Government and bank forms filled from my encrypted profile. It confirms each field aloud.

### B. Money and trust
7. ★ **UPI pre-pay guardian** [MVP]. Before I approve a UPI payment, Glimpse speaks the **payee's registered name** from the UPI intent, the amount, and a warning if the name doesn't match the shop I said I'm at ("You said Sharma Vegetables; this QR belongs to 'Rahul K'").
8. **Currency note ID, offline** [MVP]. On-device classifier for all Mahatma Gandhi (New) Series notes and coins, with a count mode ("₹500 × 3, ₹100 × 2, total ₹1,700"). (RBI's MANI app doesn't count.)
9. ★ **Receipt and change verifier** [v2]. "I gave ₹500 for ₹320. Did I get ₹180 back?" Point the phone at the change in my palm and it tells me.

### C. Navigation: the last 50 metres
10. **Bus and route reader with pre-arming** [MVP]. I say "tell me when the 534 comes". It watches continuously (YOLO-class on-device detector plus OCR on Devanagari and Latin LED boards) and buzzes only on a match. No aiming needed.
11. ★ **Ride-plate matcher** [MVP]. Pulls the plate from the Uber/Rapido notification and alerts when it's in frame: "Your auto is 3 metres to your right."
12. **Door finder** [v2]. "Find the entrance of Café Coffee Day." Maps data plus live vision gives a clock-face bearing ("door at 2 o'clock, 8 steps").
13. ★ **Metro exit and platform memory** [v2]. It learns my regular stations: "Rajiv Chowk, exit 7 is the one with the lift you used last week."
14. **Obstacle heads-up at head height** [v2]. Branches, open truck tailgates, hanging signboards, which my cane can't detect. Spatial earcons only.
15. ★ **"Mark this spot"** [MVP]. Drop an audio pin with photo context ("my building gate", "where I parked the scooter for my brother"). Return guidance comes from GPS plus a visual match.

### D. Home, food, health
16. **Medicine guardian** [MVP]. Identifies a strip or bottle against my registered prescription list. A match/no-match check, not a guess, plus refill reorders via the agent.
17. **Expiry and packet reader** [MVP]. Finds the date region on its own (dot-matrix, embossed) and tells me "the curd expired 2 days ago" rather than reading the whole label.
18. ★ **Appliance display memory** [v2]. Snap a photo of my microwave panel once. Glimpse then guides my finger live: "left, that's Start."
19. **Cooking companion** [v2]. "Is the onion golden yet?", "Is the milk about to boil over?" Watch-mode alerts, hands-free.
20. ★ **Clothes stylist and stain check** [v2]. Matching advice in plain language, plus "front/back" and "inside out" detection. Wardrobe memory: "what goes with my blue kurta?"

### E. Social and information
21. ★ **WhatsApp image triage** [MVP]. Every incoming image gets a 5-word gist in the notification ("Meme: cat in a lunchbox", "Payment screenshot ₹2,000 from Anil", "Wedding card, 12 Dec, Jaipur"), with full detail on demand.
22. **Consent-first face recognition** [v2]. Only for people who have enrolled themselves via a link I send. Never identifies strangers.
23. ★ **Photo-taking coach** [v2]. "Move phone up, Mom's head is cut off. Hold... captured." Blind people take photos for their families too.
24. **Bill and letter summariser** [MVP]. "BSES bill, ₹1,840, due 3 December, pay now?" It goes straight into the agent if I say yes.

### F. Safety, emergencies, dignity
25. **Offline SOS** [MVP]. Triple-press a hardware button. It sends location plus a 10-second audio and photo snapshot to trusted contacts via SMS when there's no data.
26. ★ **"Am I being followed / is this person a danger?" quiet mode** [moonshot]. It detects someone staying close for several minutes and gives a discreet haptic. Needs research with women's-safety groups.
27. ★ **Human handoff with context** [v2]. When the AI is unsure, it escalates to a trusted family member or a Be My Eyes volunteer **with the last 10 seconds of video and the AI's guess attached**, so I don't have to explain from scratch.
28. ★ **Sighted-world explainer** [moonshot]. Live audio description for any TV or OTT content that lacks it: cricket scoreboards, on-screen text in Hindi serials, silent scenes.
29. ★ **Personal visual memory** [moonshot]. "Where did I leave my keys?" Opt-in rolling on-device memory of what the camera saw.

---

## 3. What existing apps get wrong (from the user's chair)

**Be My AI / Be My Eyes**
- **Verbosity.** It writes a novel: "The image shows a warmly lit kitchen with wooden cabinets..." when I asked if the milk is expired.
- **Snapshot-first.** Photo, wait, read. For anything dynamic the human-volunteer flow is still better.
- On Meta glasses, the Be My Eyes integration is now hands-free ("Hey Meta, Be My Eyes") and extends to family groups and company help desks, and it's free ([Be My Eyes news](https://www.bemyeyes.com/news/be-my-eyes-and-meta-launch-new-accessibility-functions/?lang=el), [Meta accessibility page](https://www.meta.com/in/ai-glasses/blind-visually-impaired/)). Great, but it still mostly routes me to **a human**, which is dignity-costly for reading a microwave.

**Seeing AI (Microsoft)**
- Great **channels**, but I must pick one before pointing. Mode-switching is a tax.
- Weak Hindi OCR on poor print.

**Envision (app and glasses)**
- Strong OCR, and Envision is now doing on-device Gemma 4 for offline description ([Envision blog](https://www.letsenvision.com/blog/envision-arm-and-google-are-bringing-powerful-visual-ai-on-device)). Good direction.
- **Price.** Ally Solos glasses launched at $399 and list at about $699 ([Envision](https://www.letsenvision.com/blog/ally-solos-glasses), [CO/AI](https://getcoai.com/news/envision-and-solos-launch-399-ai-glasses-for-blind-users/)). Out of reach for most Indian blind workers.

**Lookout (Google)**
- Free and decent on Android, but feels like a side project with slow updates. Modes again.

**Aira**
- Professional agents are genuinely excellent, but metered minutes (reports put entry plans around $26/month for 20 minutes, [rohitai.com, low-authority](https://rohitai.com/blog/google-ai-glasses-human-visual-help)) make me **ration help**. Rationing is the opposite of independence.

**Meta Ray-Ban + Meta AI**
- The best form factor I've tried: hands-free, open-ear, and it looks normal. But:
  - **Hallucination with confidence.** It once told a friend a ₹200 note was ₹500. There's no "I'm not sure".
  - **Battery.** Live AI drains it in under an hour of continuous use. My commute is 90 minutes.
  - **Wake-word awkwardness** in quiet offices and metros.
  - **Detailed responses are a buried setting**; defaults target sighted users.

**Cross-cutting failures**
1. **Latency.** 3–6 seconds per question is fine for a letter and useless for a bus that's pulling away.
2. **Camera aiming.** Every app assumes I know where to point. Almost none give continuous "tilt up, move left" guidance before capture.
3. **No confidence disclosure.** A wrong answer delivered confidently is worse than no answer, especially for medicine and money.
4. **Screen-reader conflict.** Apps that self-voice talk over TalkBack, or hijack gestures.
5. **No memory.** Every session starts from zero. They don't know my medicine list, my building, or my wardrobe.
6. **They describe; they don't act.**

---

## 4. Non-negotiable UX principles

1. **Never fight the screen reader.** Speak via accessibility announcements or duck cleanly. Never steal gestures. Test with TalkBack/VoiceOver/NVDA users weekly, not at launch.
2. **Interruptible always.** Any speech stops the instant I speak, touch, or squeeze. A stop gesture (two-finger tap / volume-down hold) works everywhere.
3. **Answer first, details on request.** Lead with the answer: "Curd, expired 2 days ago." Then: "Say 'more' for details." Default responses are under 12 words. Verbosity is a user setting, not a model mood.
4. **Confidence disclosure, graded.** Three tiers with distinct earcons. *Sure* (plain tone), *probably* (rising tone, "I think"), *can't tell* ("I can't read that; tilt left"). For money, medicine and payments, low confidence **refuses** and offers a human.
5. **Earcons and haptics over speech.** Spatial audio pings for direction. Haptic patterns for "match found", "bus arriving", "payment safe". Speech is the most expensive channel and should be used least.
6. **One-handed, eyes-free, cane-compatible.** Phone in pocket or on a chest mount; hardware-button triggers.
7. **Aiming assistance before capture.** The system guides the frame ("document edge at top, move back") and auto-captures. The user never has to "take a good photo".
8. **Bone-conduction and open-ear first.** I must hear traffic. Never require noise-cancelling earbuds when I'm outdoors.
9. **Offline floor.** Currency, OCR, bus numbers, medicine match, SOS and obstacle earcons work **with no network**, using on-device models (Gemma-class VLM, YOLO-nano detectors, on-device OCR). Cloud (Gemini Live/Flash) is the upgrade, not the dependency. Metro tunnels and basements have no signal.
10. **Agent actions need explicit, spoken confirmation of what matters**: payee, amount, address, irreversible steps. An undo window where possible. Never auto-pay.
11. **Privacy of bystanders.** No stranger face ID. Camera-active indicator for people around me. On-device processing by default for anything continuous.
12. **Indian price point.** A useful free tier. Paid tier ≤ ₹199/month. Works on a ₹12k Android phone with 4 GB RAM. Battery cost published per mode.
13. **Languages people actually speak.** Hinglish code-switching, Tamil, Marathi, Bengali and so on, at both input and output.
14. **Social discretion.** Whisper/murmur input works. Tap patterns work for silent queries.

---

## 5. The Wispr Flow question, from a user's angle

**What plain voice commands give me:** short intents. "Read this." "What colour?" "Call Mom." **We do not need Wispr Flow for commands.**

**What high-quality dictation actually gives a blind person**, and this is underrated:
1. **Writing is our biggest productivity bottleneck.** TalkBack touch-typing runs at maybe 10–20 wpm. Gboard voice typing gives a wall of unpunctuated text that I then have to **proofread by ear, character by character**. That proofreading is the real cost. A Wispr-class layer that removes "um", fixes punctuation, handles Hinglish ("kal 5 baje meeting rakh do with Rohan") and formats emails **cuts the proofreading loop**.
2. **Rich, messy intents for the agent.** "Order the same atta as last time but the 10 kg one, and if Zepto doesn't have it, try Blinkit, under ₹500, deliver after 7 because I'm at work." A command parser chokes on that. A dictation layer that faithfully captures the full, self-correcting utterance ("no wait, make it 5 kg") and passes **clean text** to the LLM is the difference between an agent that works and one I fight.
3. **Self-correction handling.** We correct ourselves aloud constantly. "Scratch that" and "actually, Tuesday" must be understood, not transcribed literally.
4. **Same quality in every app**: WhatsApp, Gmail, Slack, forms.

**My verdict:** Wispr Flow (or a Wispr-class dictation layer) is **not the star**. The star is *trustworthy perception plus action*. Dictation is the **input quality layer**. It's essential for writing and for complex agent intents, but irrelevant for "what's in front of me". Use a fast local command path for sub-second control (stop, repeat, read) and route long-form speech through dictation. Before we bet the product on Wispr, verify whether it exposes a developer API or SDK and whether it runs on Android with TalkBack. If it doesn't, Gemini Live/Flash plus a cleanup prompt, or a Sarvam/AI4Bharat model for Indic languages, can approximate it. **Test with blind users: measure "time to a correct, sent message", not WER.**

---

## 6. Suggested MVP wedge

If I could only ship five things to blind Indians in 4 months:
1. WhatsApp image triage (daily delight, viral in the community)
2. UPI pre-pay guardian plus offline currency counter (trust)
3. Unlabelled-button healer plus "do it for me" agent for Blinkit/Zepto (independence)
4. Pre-armed bus/plate watcher (commute)
5. Medicine match plus expiry reader (safety)

This beats every competitor on **action, trust and price**, not prettier descriptions.

---

**Sources**
- Be My Eyes × Meta new functions (Mar 2026): https://www.bemyeyes.com/news/be-my-eyes-and-meta-launch-new-accessibility-functions/?lang=el
- Meta AI glasses for blind/low vision: https://www.meta.com/in/ai-glasses/blind-visually-impaired/
- Meta wearables & disability (May 2026): https://about.fb.com/news/2026/05/meta-ai-wearables-changing-the-game-for-disabled-people
- Envision on-device Gemma 4 (Apr 2026): https://www.letsenvision.com/blog/envision-arm-and-google-are-bringing-powerful-visual-ai-on-device
- Envision Ally Solos pricing: https://www.letsenvision.com/blog/ally-solos-glasses ; https://getcoai.com/news/envision-and-solos-launch-399-ai-glasses-for-blind-users/
- Aira plan price (secondary, low-authority): https://rohitai.com/blog/google-ai-glasses-human-visual-help
- Gemini Live guided vision: https://www.androidauthority.com/gemini-live-guided-vision-3705480/
