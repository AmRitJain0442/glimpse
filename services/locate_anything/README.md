# LocateAnything research worker

Live View and object queries use the existing Gemini connection by default. A qualifying research deployment can supply an HTTPS detector instead. The phone sends upright JPEG snapshots to the worker and supplies only detected tags to Gemini for scene narration. The released NVIDIA weights are licensed for academic and nonprofit research. A commercial deployment needs permission from NVIDIA or a differently licensed detector. [LocateAnything model license](https://huggingface.co/nvidia/LocateAnything-3B/blob/main/LICENSE)

1. On a Linux GPU host, follow NVIDIA's inference setup. Review and pin the worker source and model snapshot, and install the CUDA-compatible PyTorch build and NVIDIA dependencies. Put the directory containing `locateanything_worker.py` on `PYTHONPATH`. [NVIDIA worker and inference setup](https://github.com/NVlabs/Eagle/tree/main/Embodied)
2. From this directory, install `requirements.txt`. Set `GLIMPSE_LOCATE_MODEL` to the local model snapshot and provide `GLIMPSE_LOCATE_TOKEN` through your host's secret configuration. Run one GPU worker behind an HTTPS reverse proxy with request-body logging disabled.

   ```sh
   python -m uvicorn worker:production_app --factory --host 127.0.0.1 --port 8000
   ```

3. In Glimpse, open **Settings → LocateAnything research server**. Enter the HTTPS URL ending in `/detect` and the token. For Gemini on Google Cloud, configure Vertex AI under the existing Gemini settings.

`GET /healthz` checks readiness. `POST /detect` accepts `{"image":"<base64 JPEG>","categories":["pole","bottle"]}` with a bearer token. It returns `{"items":[{"label":"pole","box":[0.2,0.1,0.4,0.9]}]}`. Coordinates are normalized left, top, right, bottom. One request can use the GPU at a time. An empty result means the worker produced no usable detections.

**Labels are unverified.** NVIDIA's worker parses only `<box>` coordinate tags and does not document how a multi-category answer marks which category a box belongs to. This adapter first asks for all categories at once and accepts `<ref>label</ref>` tags if the model emits them. If the answer contains boxes with no labels, it re-asks one category at a time, so a box is never given a guessed label. That costs one GPU pass per category; Live View sends 24 categories (the worker accepts up to 32), so record a real multi-category answer and measure latency before relying on it. The phone stops waiting after 6 seconds.

Tests use stub model output: `pip install -r requirements.txt -r requirements-test.txt`, then `python -m unittest test_worker`.
