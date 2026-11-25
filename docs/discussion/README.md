# Glimpse — Multi-agent design discussion

This folder is the full record of the discussion that produced [`../PRD.md`](../PRD.md).

## How it was run
1. **Brief:** [`BRIEF.md`](BRIEF.md) is the founder's idea, paraphrased, plus the ground rules. All five agents got the same brief.
2. **Round 1, independent proposals.** Each agent researched the current state of its area (as of 2026-11) and wrote a full proposal.
3. **Round 2, cross-critique.** [`ROUND-2-PROMPT.md`](ROUND-2-PROMPT.md) asked each agent to read the other four proposals, vote on seven contested decisions (D1–D7), argue its position, say what would change its mind, and flag any wrong or unverified facts.
4. **Synthesis.** The moderator merged the votes and corrections into the PRD. The decision log is in PRD §17.

## Participants

| Agent | Role | Round 1 | Round 2 |
|---|---|---|---|
| Meera | Lived experience and accessibility advocate | [proposal](round-1/meera-accessibility.md) | [critique](round-2/meera-accessibility.md) |
| Arjun | Voice and Wispr Flow lead | [proposal](round-1/arjun-voice.md) | [critique](round-2/arjun-voice.md) |
| Kenji | Vision and ML systems architect | [proposal](round-1/kenji-vision.md) | [critique](round-2/kenji-vision.md) |
| Sofia | Agentic actions and computer-use lead | [proposal](round-1/sofia-agents.md) | [critique](round-2/sofia-agents.md) |
| Dev | Product strategist and red-team skeptic | [proposal](round-1/dev-strategy.md) | [critique](round-2/dev-strategy.md) |

## Round 2 votes

| | D1 Wispr Flow | D2 Agent | D3 Vision | D4 Hazards in MVP | D5 Hardware | D6 Wedge |
|---|---|---|---|---|---|---|
| Meera | swappable provider + bake-off | API → on-phone | push + on-device watch | no | phone | agree + trust |
| Arjun | intent layer core; Flow if it wins | API → on-phone | push + on-demand Live | yes, limited | phone + mount | agree + writing |
| Kenji | swappable provider | on-phone + API | push + sparse Live | no (lab beta) | phone | agree, sharpened |
| Sofia | swappable provider (compose) | API → on-phone, no cloud browser | push | no | phone | agree + "never spend unheard" |
| Dev | swappable provider + `IntentInput` + bake-off | API → on-phone | push + on-demand Live | no | phone | agree, sharpened |

> Note: agents' facts were web-researched on 2026-11-25. Model IDs and prices must be re-verified at build time (see PRD §16).
