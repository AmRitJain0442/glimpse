# Round 2 — Meera (Lived-Experience & Accessibility Advocate)

> We agree on most things: push-to-look, the user always types the UPI PIN, read-back before money moves, Android first. I change two of my Round 1 positions.

## D1 — Wispr Flow's role → **(b), but adopt Arjun's `IntentInput` interface and his week-1 test**

Arjun's cost-of-correction argument is the strongest of the round. But by his own findings, Flow is cloud only, its pricing is opaque, Hinglish must be selected by hand, and interim results arrive "roughly every 30 seconds". That can't sit under *every* action. My MVP plan: ship compose and DO-mode through our own STT plus a Flash-Lite cleanup pass. Run Flow as an A/B provider from week 1. Promote it once it wins on Arjun's metric, edits-after-dictation.

**One-sentence answer to the founder:** *Voice commands let you tell the phone what to do; blind people mostly need to say what they mean (long, self-correcting, Hinglish) and have it come out right the first time, because we can't glance at the result and have to proofread it by ear.*

**What would change my mind:** if Flow plus Glimpse context cuts edits-after-dictation by 30% or more against our cleanup, at under about $0.008/min, it goes into the MVP compose path.

## D2 — Action agent → **official APIs/MCP first, then on-phone AccessibilityService, cloud browser only for the web long tail**

On the phone, the agent uses *my* session, *my* OTP and *my* GPS, and no credentials sit on a server. Sofia found that Play now bans AccessibilityService for autonomous agents unless the app is a genuine accessibility tool., which makes our legitimacy a moat ([Play policy](https://support.google.com/googleplay/android-developer/answer/10964491)).

**Two user-side conditions:**
1. **The agent driving my phone must not fight TalkBack.** I need a distinct "agent is driving" earcon, a one-gesture take-back, and focus returned to where I left it.
2. **I object to Sofia's "route to Instamart by default."** It's fine as a default when I state no preference. If it ever overrides "Zepto pe hi", that's the paternalism this community rejects.

**What would change my mind:** Play refusing verification, which would force us to Path A and Path C only.

## D3 — Vision mode → **push-to-look, plus on-device "pre-armed watch" modes, plus Live on demand**

Continuous narration isn't what I want, even if it were free. The middle ground nobody named is a **watch mode that runs on-device, not in the cloud**: "tell me when the 534 comes" or "buzz when my auto's plate is in frame". It costs nothing in the cloud and stays silent until it matches.

**What would change my mind:** nothing at current prices.

## D4 — Hazard warnings in MVP → **No. Run it as a research track with O&M instructors, unmarketed.**

I **change my Round 1 view** here. I had head-height obstacles in v2, and I now think even that timeline needs proof first. The danger isn't a false alarm. It's the **silence trap**. Within a week, users learn that "no beep" means "clear". One missed open drain then costs a life, and our name. Even Google ships Guided Vision with an explicit "not a white cane replacement" ([Mixed](https://mixed-news.com/en/gemini-live-guided-vision-android-launch-aira)). Build Kenji's Tier 0, but gate it on his "zero confident-wrong in the safety class" eval plus real-street trials. The MVP can still ship *informational* mobility features: the bus and plate watcher, and "mark this spot".

**What would change my mind:** a 3-month supervised trial with an O&M instructor showing a miss rate below the cane's on head-height hazards.

## D5 — MVP hardware → **the phone, mostly in hand or pocket; chest mount optional; bone conduction recommended, not required**

Kenji is right that phone beats glasses. But most blind Indians won't buy or wear a chest harness on day one, and it marks you out in public. Every MVP feature must work phone-in-hand with a hardware-key trigger. The chest mount is an *accessory* for watch modes. Meta glasses (via DAT) are the v1.5 camera source, because many power users already own them.

## D6 — The wedge → **Agree, with one amendment: "Seeing is free. Doing isn't, and neither is trust."**

Guided Vision is free, live, and reachable from the TalkBack menu ([Google](https://blog.google/innovation-and-ai/products/gemini-app/guided-vision-gemini-live/), [support](https://support.google.com/accessibility/android/answer/18365638?hl=en)). But "does" alone isn't enough: the first wrong ₹500 order ends us. The wedge line I'd use: **"Glimpse finishes the job in your language and never lies to you about money."** The fixed read-back, the Fine Print shield and spoken confidence are *product*, not compliance.

## D7 — Top 3 MVP features, and one to cut

1. **Grocery reorder on one quick-commerce app**, using Sofia's fixed read-back template and the Fine Print shield (pre-ticked tips, substitutions).
2. **Screen Sight / unlabelled-button healer.** Useful in every app on day one, and the fallback when the agent is stuck.
3. **UPI pre-pay guardian plus the offline currency counter.** Payee-name mismatch and "never pay a payee from an inbound message" protect the money moments, which are the second-highest pain on my map.

**Demoted:** WhatsApp image triage moves to v2, since TalkBack already describes images on-device.

**Cut:** the **always-on "be with me" Live companion narration.** It's over-hyped, and it's the demo sighted investors love and blind users switch off. It's expensive and noisy, and it invites mobility reliance. **I also retract my own "CAPTCHA shepherd reads image CAPTCHAs."** Sofia is right: the user solves it, through audio CAPTCHA or a human helper.

## Factual flags

1. **Live API cost contradiction.** Dev says $0.03–0.10/min ($27–90/month). Kenji says about $1 per active hour, which is about $15/month at 30 min/day. Both are over budget; measure one real session.
2. **Model names are inconsistent.** Kenji cites `gemini-3.8-live/flash`. Dev says the 3.1 Flash Live preview shut down on 17 Nov 2026. Arjun says the 2.5 native-audio previews are deprecated Nov/Dec 2026. We need one verified model table.
3. **Arjun's "interim results every ~30 s" from Flow** needs a benchmark.
4. **The Play policy (Sofia) is verified,** with one nuance. The ban excludes *rule-based fixed scripts*, so Sofia's recorded skill packs may carry lower policy risk than free-form LLM navigation ([Play policy](https://support.google.com/googleplay/android-developer/answer/10964491)).
5. **Aira pricing is unverified.** My $26 and Dev's $29 both come from low-authority sources.
6. **Unverified claims from my own Round 1:** "MANI doesn't count notes" (from memory) and the Meta ₹200→₹500 misread (an anecdote).
