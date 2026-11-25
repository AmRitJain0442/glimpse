# Round 1 — Kenji (Vision & ML Systems Architect)

> Remit: giving the LLM eyes. Facts checked on 2026-11-25; sources are linked inline and listed at the end.

## 0. Thesis

Most people picture the "eyes" as one big multimodal model watching a video stream. That is the wrong design for this user group, and it is the most dangerous one. A frontier VLM samples video at **1 fps** (Gemini Live's documented input rate is 768×768 at 1 FPS, [Google Cloud][g38live]), its latency swings with the network, and it can produce a fluent, confident sentence about a traffic light it never saw. Someone walking at 1.3 m/s covers 1.3 m between frames. So my position is:

1. **Safety lives on the device and is deterministic.** Small, fast detectors run there, with physical (depth) reasoning and no free-form generation.
2. **Understanding lives in the cloud and comes with a confidence score.** VLMs describe, read and reason. They never have the final say on anything safety-critical without an independent check.
3. **A router, not a model, is the product.** Each query goes to the cheapest tier that can answer it correctly within its latency budget. Privacy and connectivity are hard constraints on that choice.

## 1. The tiered perception stack

### Tier 0: on-device (phone NPU first, glasses as a camera source)

| Capability | Model (current as of Nov 2026) | Runtime | Notes |
|---|---|---|---|
| Hazard and object detection | **Ultralytics YOLO26-n/s**. It is end-to-end and NMS-free, scoring 40.9–57.5 COCO mAP at 1.7–11.8 ms on a T4 with TensorRT ([arXiv][yolo26], [press][yolo26pr]) | LiteRT/QNN (Android), Core ML (iOS) | Fine-tuned on Indian streets: autos, cycle-rickshaws, open drains, cattle, hawker carts, low branches, bollards |
| Open-vocabulary "find X" | **YOLOE-26**, with text, visual-prompt and prompt-free modes ([arXiv][yoloe26]) | same | Lets a user say "find my blue water bottle" with no retraining |
| Depth, drop-offs, stairs | **Depth Anything 3 Small** (24.7M params, LiteRT and Core ML ports exist) ([HF da3-small][da3], [Qualcomm AI Hub][da3q]) | GPU/NPU at 5–10 fps | DA3-Small gives **relative** depth only; metric depth is the Large model ([HF][da3]). We get metric scale from ARCore Depth, iPhone LiDAR, or ground-plane plus IMU camera-height calibration |
| OCR | **PP-OCRv5 mobile** (~5M params, includes a Devanagari recogniser) or the new **PP-OCRv6 tiny/small** in PaddleOCR 3.7 ([PP-OCRv5][ppocr], [PaddleOCR-VL card][pvl]). ML Kit Text Recognition as fallback | ONNX/NCNN | Covers short text, signs, labels and Hindi. Instant mode, no cloud |
| Currency | Custom YOLO26-cls/det trained on RBI Mahatma Gandhi (New) series notes and coins, plus USD/EUR packs | NPU | Answers only when two frames and both faces of the note agree |
| Offline describe | **Gemma 4 E2B** (text+image+audio, `.litertlm`, Apache-2.0) ([LiteRT-LM Gemma 4][gemma4]) | LiteRT-LM | Slow (a few seconds) but works in a lift, the metro, or a village with no 4G |
| Framing assistant | Corner and edge detector plus a blur/exposure scorer | CPU | Says "tilt up, move left" until the document or object is in frame. Bad framing is the most common reason blind users fail with camera apps |

### Tier 1: self-hosted on the founder's GCP

Tier 1 exists for three reasons: (a) **privacy**, because documents, medicine, mail and home interiors stay on infrastructure we control; (b) **cost at scale**, because a warm L4 is a fixed cost; (c) **specialists** that beat generalists, such as document parsing.

| Role | Model | Why |
|---|---|---|
| General VLM ("what's in front of me", Q&A) | **Qwen3.5-9B** (native multimodal, early fusion, Apache-2.0, released Mar 2026, supported in vLLM/SGLang) ([HF][qwen35]). Fallback: **Qwen3-VL-8B-Instruct** ([tech report][qwen3vl]) | The best open model at about 9B with strong OCR and grounding (returns boxes we can cross-check) |
| Document and form parsing | **PaddleOCR-VL-1.6** (0.9B lineage, 109 languages including Hindi) ([HF][pvl]) | Reading order, tables and layout for bills, prescriptions and letters |
| Cheap captioning/grounding | Qwen3.5-2B or Gemma 4 E4B on the same GPU | Background jobs: object memory indexing, change detection |

**Serving:** vLLM with FP8 weights and FP8 ViT attention. vLLM supports FP8 ViT encoder attention for the Qwen3-VL family, and ChartQA accuracy held at 0.780 vs 0.780 BF16 ([vLLM docs][vllmfp8]). Add prefix caching for the system prompt and an image-embedding cache. NVIDIA measured −27.7% TTFT from embedding caching on Qwen3-VL ([Dynamo recipe][dynamo]).

**GPU and platform choice:**

| Option | $/hr (GPU) | Use |
|---|---|---|
| **Cloud Run + L4 (24 GB)** | ~$0.67/hr (non-zonal-redundant, $0.0001867/s) or ~$1.05/hr (zonal default, $0.0002909/s), billed per second, scales to zero ([Cloud Run pricing][crp], [GPU docs][crgpu]) | **MVP.** One FP8 9B VLM fits with KV headroom. Instance start is ~5 s, but weight loading adds much more, so keep `min-instances=1` from 06:00 to 23:00 IST |
| GKE Autopilot + L4 node pools | similar list price, plus committed-use and Spot discounts | Above roughly 5k DAU, when we need several models, autoscaling on queue depth, and Spot for batch jobs |
| Compute Engine A100 40/80 GB | several $/hr | Only for fine-tuning (currency, Indian-street detector, LoRA on Qwen). Not for serving |
| T4 | cheapest | Avoid for serving. It has no FP8, poor ViT throughput, and is fine only for YOLO training experiments |

I could not find a published L4 benchmark for Qwen3-VL-8B FP8 ([search notes][vllmfp8]). My working estimate is **~0.8–1.3 s end-to-end** for one 768-px image with a 60-token answer, and **~8–15 concurrent requests per L4** before p95 breaks 2 s. **We must run `vllm bench` on VisionArena-style data in week 1.** If the estimate holds, one warm L4 at ~$0.67–1.05/hr serves a few hundred DAU at typical query rates (~20 queries/user/day).

### Tier 2: cloud frontier (Gemini)

| Model | Use | Price (paid tier, per 1M tokens) |
|---|---|---|
| **`gemini-3.8-live`** (Live API, bidirectional audio+video, 128K context, 30 HD voices, proactive audio, affective dialog, function calling, Search grounding) ([Cloud docs][g38live]) | "Be with me" companion mode: conversational, continuous narration | In: $3.00 audio (~$0.005/min), **$1.00 image/video (~$0.002/min)**. Out: $12.00 audio (~$0.018/min) ([pricing][gpricing]) |
| **`gemini-3.8-flash`** | Heavy reasoning: multi-page documents, "compare these two medicine strips", agentic hand-off | $0.75 in / $3.75 out until 31 Dec 2026, then **$1.50 / $7.50 from 1 Jan 2027** ([pricing][gpricing]) |
| **`gemini-3.1-flash-lite`** | Cheap second opinion and verifier calls | $0.25 / $1.50 ([pricing][gpricing]) |

**Live API constraints that shape the design:**
- **1 fps video.** Live is a conversational partner, not a hazard detector.
- **Sessions:** without compression, audio+video sessions are capped at **2 minutes** and audio-only at 15. With context-window compression they can run indefinitely ([session docs][gsess]). Connections drop at about 10 minutes, with a GoAway notice 60 s ahead ([Firebase limits][fblimits]). Resumption tokens last 2 h on the Gemini API but only about 10 minutes on Vertex ([session docs][gsess], [Vertex][vsess]). The client must therefore treat reconnects as routine: hold the resumption handle, reconnect without a gap, and keep Tier 0 running across any reconnect.
- **Cost:** raw media is about $0.007/min input. Add ~25% talk time at $0.018/min, and the list cost is roughly **$0.50–0.60 per active hour**. Accumulated context makes the real figure higher, so budget **~$1/active hour**. We should only stream video to Live when the user asks for companion mode. It should never be the default.

## 2. Architecture

```
   CAMERA SOURCES                 PHONE (the brain on the body)                        GCP / CLOUD
 ┌──────────────┐      ┌─────────────────────────────────────────────────┐
 │ Chest-mount  │─────▶│  Frame bus (30 fps)  ──► Framing assistant       │
 │ phone camera │      │       │                                         │
 └──────────────┘      │       ▼                                         │
 ┌──────────────┐ BT/  │  TIER 0  ┌──────────┐ ┌──────────┐ ┌─────────┐  │
 │ Meta Ray-Ban │ WiFi │  15 fps  │ YOLO26-s │ │ DA3-S +  │ │PP-OCRv6 │  │
 │ (DAT stream) │─────▶│          │ YOLOE-26 │ │ ARCore   │ │ tiny    │  │
 └──────────────┘      │          └────┬─────┘ └────┬─────┘ └────┬────┘  │
                       │               ▼            ▼            ▼       │
                       │        ┌────────────────────────────────────┐   │
                       │        │ SAFETY ARBITER (deterministic)     │──┼──► Haptic + earcon
                       │        │ hazards, drop-offs, TTC estimates  │   │    (<150 ms, never
                       │        └────────────────────────────────────┘   │     waits on network)
                       │        ┌────────────────────────────────────┐   │
                       │        │ WORLD MEMORY (on-device)           │   │
                       │        │ object sightings, anchors, faces*  │   │
                       │        └────────────────────────────────────┘   │
 Voice (Wispr-style  ──┼──────► │ ROUTER: intent × latency × privacy │   │
 dictation / STT)      │        │   × connectivity × cost × risk     │   │
                       │        └──┬────────────┬────────────┬───────┘   │
                       │           │ offline    │ private    │ rich      │
                       │           ▼            ▼            ▼           │
                       │     Gemma 4 E2B   ┌─────────┐  ┌───────────────┐ │
                       │     (on-device)   │ TIER 1  │  │ TIER 2        │ │
                       └───────────────────│ Cloud   │──│ gemini-3.8-   │─┘
                                           │ Run L4  │  │ live (WS)     │
                                           │ vLLM:   │  │ gemini-3.8-   │
                                           │ Qwen3.5-│  │ flash         │
                                           │ 9B FP8, │  │ 3.1-flash-lite│
                                           │ PaddleOCR│ │ (verifier)    │
                                           │ -VL-1.6 │  └───────────────┘
                                           └─────────┘
            * faces: opt-in, consented contacts only, embeddings never leave device
```

## 3. The router

The router runs on the phone. It is a small rules engine plus an intent classifier, which can be the same dictation/NLU pass the voice layer already does. Its inputs are **intent class**, **risk class** (safety / money / medical / general), **privacy class** (user-marked private, a document, or the home interior), **connectivity** (RTT probe, offline), **battery/thermal state**, and **monthly cost budget**.

| Query / event | Latency budget | Route (primary → fallback) | Verifier | Never |
|---|---|---|---|---|
| Obstacle, step, drop-off, approaching vehicle | **<150 ms** | T0 detector + depth → haptic | Temporal: 3 of 5 frames | Never routed to cloud |
| "What's in front of me?" | **<1.5 s** first words | T1 Qwen3.5-9B → T2 Flash-Lite → T0 Gemma E2B | T0 detector labels injected as grounding | — |
| Short text ("what does this sign say") | <700 ms | T0 PP-OCR → T1 | OCR vs VLM string agreement | — |
| Read a document/letter/bill | <3 s to first sentence, streamed | T1 PaddleOCR-VL → T2 3.8-flash for summary | Spans read verbatim from OCR, not paraphrased | No summary without "read it fully" option |
| Medicine strip / prescription | <3 s | T1 OCR + VLM, **on-device spelling out** | Two OCR engines + drug-name lexicon match | Never infers dosage or frequency not printed |
| Currency note | <500 ms | T0 currency model only | 2 frames, both faces | Never VLM-only |
| Traffic signal | <300 ms | T0 detector + colour + pedestrian-signal classifier | Temporal + T1 check | **Never says "safe to cross"** |
| Companion / navigation narration | continuous; speech <800 ms | T2 `gemini-3.8-live` at 1 fps + T0 hazards in parallel | T0 overrides Live on any hazard | Live never handles hazard alerts |
| "Find my keys" | <1 s from memory; live search 15 fps | T0 World Memory → YOLOE-26 live sweep with sonar-style earcon | — | — |
| Private mode / offline | best effort | T0 only (Gemma 4 E2B + OCR + detectors) | — | No frames leave device |

**Privacy rule:** frames sent to T1/T2 have faces and screens blurred on the device by default, unless the question is about them. Tier 1 keeps no logs of images beyond the request lifetime.

## 4. Battery and thermal

Running a detector, depth model and camera constantly will cook a mid-range Android phone in 20–30 minutes. The plan:
- **Duty-cycle by motion (IMU):** stationary means 2 fps detection and no depth; walking means 15 fps YOLO26-s plus 5–8 fps DA3-S; in a vehicle, hazards are off.
- **Thermal state machine:** step down YOLO26-s → n, then depth to 3 fps, then resolution, and announce "hazard detection reduced, phone is hot". **Degradation is never silent.**
- **Screen off, camera on:** a foreground service with no preview rendering.
- **Target:** at least 4 h of active walking mode on a Snapdragon 7-gen-3 class phone plus a 10,000 mAh pocket battery, and a full day in query-only mode.

## 5. Hardware: what we ship first

| Form factor | Verdict |
|---|---|
| **Android phone in a chest harness + bone-conduction earphones (Shokz-class)** | **MVP.** Cheapest, most robust, gives full NPU access. A chest-level camera faces the direction of travel, which is what hazard detection needs, and doesn't swing around with head turns. Bone conduction leaves the ears free for traffic sounds, which is non-negotiable for O&M safety |
| **Meta Ray-Ban (Gen 2) / Ray-Ban Display via Wearables Device Access Toolkit** | **v1.5 "premium" camera.** DAT gives app access to the glasses' camera stream and photo capture, with compute on the phone ([Meta blog][dat], [FAQ][datfaq]). It is still **developer preview**, and Meta documents session reliability issues alongside camera streams ([known issues][datki]). Head-mounted is better for "what am I looking at" and worse for hazards. Low-vision users may value the Display model's monocular HUD for magnification and high-contrast captions |
| **Android XR glasses** | Watch closely. Developer Preview 4 (May 2026) ships Glimmer UI, Projected apps and Gemini Live integration, but **display glasses have no launch date**. Audio glasses are targeted for "this fall" ([Android XR DP4][axr]). Plan the second hardware SKU on Android XR |
| ESP32-CAM / OpenGlass DIY | Dev and hackathon rig only. The sensor, low-light quality and battery are not good enough for safety use. Fine for collecting training data cheaply |

## 6. Hallucination and trust

Blind users cannot audit what we tell them. Trust is the product, so it gets an explicit protocol:

1. **Risk-classed answers.** Every response carries `risk ∈ {safety, money, medical, general}` and a `confidence` computed from signals the model does not generate itself:
   - detector score
   - agreement between detector and VLM. The VLM is asked to return grounded boxes, and we check IoU against YOLO.
   - self-consistency across two samples, or two crops
   - OCR character confidence
   - image quality score (blur, exposure)
2. **Verbal confidence ladder:** "That's a ₹500 note" (≥0.95, two-frame agreement) → "It looks like a ₹500 note, turn it over to confirm" → "I can't tell, the image is too dark. Try moving closer to the window." An *I'm not sure* earcon precedes any low-confidence answer, so users learn the sound.
3. **Hard lines (never the VLM's call):**
   - Traffic signals: report state only ("pedestrian signal looks red"), never permission to cross.
   - Medicine: read printed text verbatim and spell drug names. Never derive a dosage. If OCR engines disagree, say so and offer a human (Be My Eyes hand-off).
   - Currency: Tier 0 only.
   - Expiry dates: read verbatim, then compute "expired 3 days ago" only from a parsed date.
4. **No invented negatives.** "I don't see any stairs" is a safety claim. The VLM is prompted never to assert absence, and hazard absence is only ever stated by Tier 0, with field-of-view caveats.
5. **Human-in-the-loop escape hatch:** one gesture escalates to a sighted volunteer or a paid agent with the last 10 s of frames. This complements Be My Eyes/Aira rather than competing with them.
6. **Eval set before launch.** 5,000 labelled Indian street, home and document frames. We measure the *confident-wrong rate* per risk class, not average accuracy. Ship gate: 0 confident-wrong answers in the safety and money classes on the held-out set.

## 7. Hidden perception features

1. **"Where did I leave my keys?" (object memory).** Tier 0 logs sightings of user-registered objects (keys, wallet, specs, phone, remote) using YOLOE visual prompts plus ARCore anchors and room labels. "Last seen on the kitchen counter, left of the kettle, 9:14 am." Then a live sonar search guides the hand in.
2. **Change detection at home.** "Something new is on the floor in the hallway." This compares against a nightly scene embedding. It catches trip hazards a cleaner or child left behind.
3. **"Tell me when bus 342 arrives."** A YOLO bus detector triggers OCR on the LED route board. The 342 match must hold across 3 frames, then: "Bus 342 is arriving, about 10 metres to your left." It also handles metro platform displays.
4. **LCD and 7-segment reader.** A specialised model for microwaves, AC remotes, glucometers, BP monitors, thermometers, washing-machine panels and weighing scales. Generic OCR fails on these, and it's an everyday pain point.
5. **Inaccessible screens and expiry dates.** ATMs, kiosks, lift panels, POS machines, UPI QR merchant names, and the tiny dot-matrix expiry/MRP print on packs (the framing assistant guides the user to rotate the pack).
6. **Clothing colour, pattern and matching**, plus **stain and spill detection**. "Navy checked shirt. It goes with your grey trousers."
7. **Consented face recognition.** Opt-in only. Contacts enrol themselves via a share link (dual consent, built for India's DPDP Act). Embeddings stay on the device. "Priya is approaching, smiling." Strangers are never identified, only described.
8. **Queue/door finder and ambient alerts.** "End of the queue, 4 people ahead." "Exit door at 2 o'clock, about 6 m." "The stove flame is still on."

## 8. Disagreements and open risks

- **With the founder:** "LLM with eyes" should not mean the LLM sees everything. Always-on Gemini video is costly, slow (1 fps) and a privacy liability. The detector is the always-on sense; the LLM is called on demand.
- **With glasses-first:** ship on the phone, and put glasses behind a camera-source abstraction.
- **Risks:** no L4 benchmarks yet; Live session rules differ between the Gemini API and Vertex; Flash prices double on 1 Jan 2027, which favours Tier 1; and metric depth on the phone is unproven.

## Sources

- [g38live]: https://docs.cloud.google.com/gemini-enterprise-agent-platform/models/gemini/3-8-live
- [gpricing]: https://aistudio.google.com/docs/pricing (redirected from https://ai.google.dev/gemini-api/docs/pricing)
- [gsess]: https://ai.google.dev/gemini-api/docs/live-api/session-management
- [vsess]: https://docs.cloud.google.com/vertex-ai/generative-ai/docs/live-api/start-manage-session
- [fblimits]: https://firebase.google.com/docs/ai-logic/live-api/limits-and-specs
- [yolo26]: https://arxiv.org/html/2509.25164v2 · [yolo26pr]: https://www.businesswire.com/news/home/20260114168538/en · [yoloe26]: https://arxiv.org/pdf/2602.00168
- [da3]: https://huggingface.co/depth-anything/da3-small · [da3q]: https://aihub.qualcomm.com/mobile/models/depth_anything_v3
- [ppocr]: https://huggingface.co/blog/baidu/ppocrv5 · [pvl]: https://huggingface.co/paddlepaddle/PaddleOCR-VL
- [gemma4]: https://ai.google.dev/edge/litert-lm/models/gemma-4
- [qwen35]: https://huggingface.co/Qwen/Qwen3.5-9B · [qwen3vl]: https://arxiv.org/pdf/2511.21631
- [vllmfp8]: https://docs.vllm.ai/en/latest/features/quantization/fp8_vit_attn/ · [dynamo]: https://docs.nvidia.com/dynamo/recipes/benchmarks/qwen3-vl-embedding-cache
- [crp]: https://cloud.google.com/run/pricing · [crgpu]: https://docs.cloud.google.com/run/docs/configuring/services/gpu
- [dat]: https://developers.meta.com/blog/introducing-meta-wearables-device-access-toolkit/ · [datfaq]: https://developers.meta.com/wearables/faq/ · [datki]: https://wearables.developer.meta.com/docs/knownissues
- [axr]: https://android-developers.googleblog.com/2026/05/android-xr-sdk-developer-preview-4-updates.html

[g38live]: https://docs.cloud.google.com/gemini-enterprise-agent-platform/models/gemini/3-8-live
[gpricing]: https://aistudio.google.com/docs/pricing
[gsess]: https://ai.google.dev/gemini-api/docs/live-api/session-management
[vsess]: https://docs.cloud.google.com/vertex-ai/generative-ai/docs/live-api/start-manage-session
[fblimits]: https://firebase.google.com/docs/ai-logic/live-api/limits-and-specs
[yolo26]: https://arxiv.org/html/2509.25164v2
[yolo26pr]: https://www.businesswire.com/news/home/20260114168538/en
[yoloe26]: https://arxiv.org/pdf/2602.00168
[da3]: https://huggingface.co/depth-anything/da3-small
[da3q]: https://aihub.qualcomm.com/mobile/models/depth_anything_v3
[ppocr]: https://huggingface.co/blog/baidu/ppocrv5
[pvl]: https://huggingface.co/paddlepaddle/PaddleOCR-VL
[gemma4]: https://ai.google.dev/edge/litert-lm/models/gemma-4
[qwen35]: https://huggingface.co/Qwen/Qwen3.5-9B
[qwen3vl]: https://arxiv.org/pdf/2511.21631
[vllmfp8]: https://docs.vllm.ai/en/latest/features/quantization/fp8_vit_attn/
[dynamo]: https://docs.nvidia.com/dynamo/recipes/benchmarks/qwen3-vl-embedding-cache
[crp]: https://cloud.google.com/run/pricing
[crgpu]: https://docs.cloud.google.com/run/docs/configuring/services/gpu
[dat]: https://developers.meta.com/blog/introducing-meta-wearables-device-access-toolkit/
[datfaq]: https://developers.meta.com/wearables/faq/
[datki]: https://wearables.developer.meta.com/docs/knownissues
[axr]: https://android-developers.googleblog.com/2026/05/android-xr-sdk-developer-preview-4-updates.html
