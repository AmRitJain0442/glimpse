"""Glimpse public demo: landing page, in-browser camera demo, APK download, and the Gemini gateway
the demo APK uses.

No API key exists anywhere. On Cloud Run the service's own identity (Application Default
Credentials) calls Gemini on Vertex AI. Abuse is bounded by per-visitor and per-instance limits, a
model/method allow-list and Cloud Run's max instances. If EDGE_TOKEN is set (a CDN in front), only
requests carrying it are served. Nothing a visitor sends (photos, questions) is stored or logged.
"""
from __future__ import annotations

import asyncio
import base64
import functools
import hashlib
import hmac
import json
import logging
import os
import time
from collections import defaultdict, deque
from pathlib import Path

import httpx
from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import FileResponse, JSONResponse, RedirectResponse, Response, StreamingResponse
from fastapi.staticfiles import StaticFiles

import vision

log = logging.getLogger("glimpse-demo")
logging.basicConfig(level=logging.INFO, format="%(levelname)s %(message)s")

ROOT = Path(__file__).parent
SITE_DIR = Path(os.environ.get("GLIMPSE_SITE_DIR", ROOT / "site"))
APK_PATH = Path(os.environ.get("GLIMPSE_APK", ROOT / "downloads" / "glimpse-demo.apk"))
PROJECT = os.environ.get("GOOGLE_CLOUD_PROJECT", "")
LOCATION = os.environ.get("VERTEX_LOCATION", "global")
EDGE_TOKEN = os.environ.get("EDGE_TOKEN", "")
# On Cloud Run the APK lives in a public Cloud Storage bucket (responses over 32 MB can't come from
# Cloud Run itself); deploy.sh sets these. Locally, APK_PATH is served directly.
APK_URL = os.environ.get("APK_URL", "")
APK_SHA256 = os.environ.get("APK_SHA256", "")
APK_BYTES = int(os.environ.get("APK_BYTES", "0") or 0)

FLASH_LITE = "gemini-3.5-flash-lite"
FLASH = "gemini-3.5-flash"
TTS = "gemini-2.5-flash-tts"
GATEWAY_MODELS = {FLASH_LITE, FLASH, TTS}
GATEWAY_METHODS = {"generateContent", "streamGenerateContent"}
MAX_GATEWAY_BODY = 4 * 1024 * 1024
MAX_IMAGE_BYTES = 2 * 1024 * 1024
MAX_OUTPUT_TOKENS = 4096
# One browser Live View is ~10 looks per 30 s and one phone Live View ~25 gateway calls a minute;
# offices and mobile carriers put many people behind one address.
LOOK_PER_MINUTE, LOOK_PER_DAY = 30, 600
GATEWAY_PER_MINUTE, GATEWAY_PER_DAY = 120, 3_000


class RateLimiter:
    """Sliding windows per client and a daily ceiling per instance. In memory: Cloud Run's max
    instances bounds the total, and Cloudflare adds its own per-IP rule in front."""

    def __init__(self, per_minute: int, per_day: int, instance_per_day: int, clock=time.monotonic):
        self.per_minute, self.per_day, self.instance_per_day, self.clock = per_minute, per_day, instance_per_day, clock
        self.hits: dict[str, deque] = defaultdict(deque)
        self.instance: deque = deque()

    def allow(self, client: str) -> bool:
        now = self.clock()
        q = self.hits[client]
        while q and now - q[0] > 86_400:
            q.popleft()
        while self.instance and now - self.instance[0] > 86_400:
            self.instance.popleft()
        last_minute = sum(1 for t in q if now - t <= 60)
        if last_minute >= self.per_minute or len(q) >= self.per_day or len(self.instance) >= self.instance_per_day:
            return False
        q.append(now)
        self.instance.append(now)
        if len(self.hits) > 50_000:  # forget idle clients
            for key in [k for k, v in self.hits.items() if not v or now - v[-1] > 3_600][:10_000]:
                del self.hits[key]
        return True


class Vertex:
    """Gemini on Vertex AI with the runtime's own identity. Tests pass a fake transport."""

    def __init__(self, transport: httpx.AsyncBaseTransport | None = None, token_provider=None):
        self.http = httpx.AsyncClient(transport=transport, timeout=httpx.Timeout(30.0, connect=10.0))
        self._token_provider = token_provider
        self._creds = None
        self._lock = asyncio.Lock()

    async def token(self) -> str:
        if self._token_provider:
            return await self._token_provider()
        if os.environ.get("GLIMPSE_DEV_GCLOUD_TOKEN") == "1" and not os.environ.get("K_SERVICE"):
            # Local development only (never on Cloud Run): borrow the developer's gcloud login.
            out = await asyncio.to_thread(__import__("subprocess").run, "gcloud auth print-access-token", shell=True, capture_output=True, text=True)
            return out.stdout.strip()
        async with self._lock:
            if self._creds is None:
                import google.auth
                self._creds, _ = google.auth.default(scopes=["https://www.googleapis.com/auth/cloud-platform"])
            if not self._creds.valid:
                import google.auth.transport.requests
                await asyncio.to_thread(self._creds.refresh, google.auth.transport.requests.Request())
            return self._creds.token

    def url(self, model: str, method: str) -> str:
        host = "aiplatform.googleapis.com" if LOCATION == "global" else f"{LOCATION}-aiplatform.googleapis.com"
        return f"https://{host}/v1/projects/{PROJECT}/locations/{LOCATION}/publishers/google/models/{model}:{method}"

    async def json_call(self, model: str, instruction: str, parts: list, schema: dict) -> list:
        body = {
            "systemInstruction": {"parts": [{"text": instruction}]},
            "contents": [{"role": "user", "parts": parts}],
            "generationConfig": {"temperature": 0, "responseMimeType": "application/json", "responseJsonSchema": schema, "maxOutputTokens": 2048},
        }
        r = await self.http.post(self.url(model, "generateContent"), json=body, headers={"Authorization": f"Bearer {await self.token()}"})
        if r.status_code != 200:
            raise RuntimeError(f"Gemini HTTP {r.status_code}")
        text = "".join(p.get("text", "") for p in r.json()["candidates"][0]["content"]["parts"])
        items = json.loads(text).get("items")
        if not isinstance(items, list):
            raise RuntimeError("Invalid Gemini response")
        return items

    async def text_call(self, model: str, instruction: str, parts: list) -> str:
        body = {
            "systemInstruction": {"parts": [{"text": instruction}]},
            "contents": [{"role": "user", "parts": parts}],
            "generationConfig": {"temperature": 0.2, "maxOutputTokens": 256},
        }
        r = await self.http.post(self.url(model, "generateContent"), json=body, headers={"Authorization": f"Bearer {await self.token()}"})
        if r.status_code != 200:
            raise RuntimeError(f"Gemini HTTP {r.status_code}")
        return "".join(p.get("text", "") for p in r.json()["candidates"][0]["content"]["parts"]).strip()


def create_app(vertex: Vertex | None = None, edge_token: str = EDGE_TOKEN, clock=time.monotonic) -> FastAPI:
    app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
    app.state.vertex = vertex or Vertex()
    look_limits = RateLimiter(per_minute=LOOK_PER_MINUTE, per_day=LOOK_PER_DAY, instance_per_day=6_000, clock=clock)
    gateway_limits = RateLimiter(per_minute=GATEWAY_PER_MINUTE, per_day=GATEWAY_PER_DAY, instance_per_day=40_000, clock=clock)

    def client_id(request: Request) -> str:
        if edge_token:  # behind a CDN that proved itself with the edge token
            forwarded = request.headers.get("x-glimpse-client-ip", "")
            if forwarded:
                return forwarded
        # Google's front end appends the real client address last; anything a client sends itself
        # lands to its left, so the right-most entry can't be spoofed.
        xff = [part.strip() for part in request.headers.get("x-forwarded-for", "").split(",") if part.strip()]
        if xff:
            return xff[-1]
        return request.client.host if request.client else "unknown"

    @app.middleware("http")
    async def guard(request: Request, call_next):
        if request.url.path != "/health" and edge_token:
            supplied = request.headers.get("x-glimpse-edge", "")
            if not hmac.compare_digest(supplied.encode(), edge_token.encode()):
                return JSONResponse({"error": "Use the public Glimpse demo address."}, status_code=403)
        response = await call_next(request)
        response.headers.setdefault("X-Content-Type-Options", "nosniff")
        response.headers.setdefault("Referrer-Policy", "no-referrer")
        response.headers.setdefault("Permissions-Policy", "camera=(self), microphone=(), geolocation=()")
        if response.headers.get("content-type", "").startswith("text/html"):
            response.headers.setdefault(
                "Content-Security-Policy",
                "default-src 'self'; img-src 'self' data: blob:; media-src 'self' blob:; style-src 'self' 'unsafe-inline'; "
                "script-src 'self' 'unsafe-inline'; connect-src 'self'; font-src 'self'; frame-ancestors 'none'; base-uri 'self'",
            )
        return response

    @app.get("/health")  # not /healthz: Cloud Run's front end reserves it
    async def health():
        return {"ok": True}

    @app.get("/api/status")
    async def status():
        if APK_URL:
            return {"demo": True, "apk": True, "apkBytes": APK_BYTES, "apkSha256": APK_SHA256}
        if not APK_PATH.is_file():
            return {"demo": True, "apk": False, "apkBytes": 0}
        return {"demo": True, "apk": True, "apkBytes": APK_PATH.stat().st_size, "apkSha256": apk_sha256(str(APK_PATH))}

    @app.post("/api/look")
    async def look(request: Request):
        if not look_limits.allow(client_id(request)):
            return JSONResponse({"error": "You've tried a lot of photos. Please wait a minute and try again."}, status_code=429)
        try:
            payload = await request.json()
            question = str(payload.get("question", "")).strip()[:300] or "What's in front of me?"
            image = base64.b64decode(str(payload["image"]).split(",")[-1], validate=True)
        except Exception:
            raise HTTPException(400, "Send a JPEG or PNG photo and a question.")
        if len(image) > MAX_IMAGE_BYTES or not (image[:3] == b"\xff\xd8\xff" or image[:8] == b"\x89PNG\r\n\x1a\n"):
            raise HTTPException(400, "Send a JPEG or PNG photo under 2 MB.")
        mime = "image/png" if image[:4] == b"\x89PNG" else "image/jpeg"
        started = time.monotonic()
        try:
            result = await answer(app.state.vertex, question, base64.b64encode(image).decode(), mime)
        except Exception as e:  # never echo upstream details
            log.warning("look failed: %s", type(e).__name__)
            return JSONResponse({"error": "Camera analysis is temporarily unavailable. Try again in a moment."}, status_code=503)
        result["ms"] = int((time.monotonic() - started) * 1000)
        log.info("look kind=%s ms=%d", result["kind"], result["ms"])  # never the photo or the question
        return result

    @app.post("/v1/models/{target}")
    async def gateway(target: str, request: Request):
        model, _, method = target.partition(":")
        if model not in GATEWAY_MODELS or method not in GATEWAY_METHODS:
            raise HTTPException(404, "Not available through the Glimpse demo gateway.")
        if not gateway_limits.allow(client_id(request)):
            return JSONResponse({"error": {"code": 429, "message": "Glimpse demo limit reached. Try again later."}}, status_code=429)
        body = await request.body()
        if len(body) > MAX_GATEWAY_BODY:
            raise HTTPException(413, "Request too large.")
        try:
            doc = json.loads(body)
            if not isinstance(doc, dict) or not isinstance(doc.get("contents"), list):
                raise ValueError
        except ValueError:
            raise HTTPException(400, "Expected a Gemini generateContent request.")
        config = doc.setdefault("generationConfig", {})
        if not isinstance(config, dict):
            raise HTTPException(400, "Invalid generationConfig.")
        config["maxOutputTokens"] = min(int(config.get("maxOutputTokens") or MAX_OUTPUT_TOKENS), MAX_OUTPUT_TOKENS)
        doc.pop("tools", None)  # no function calling or grounding tools through the public gateway
        doc.pop("cachedContent", None)
        vertex: Vertex = app.state.vertex
        url = vertex.url(model, method) + ("?alt=sse" if method == "streamGenerateContent" else "")
        headers = {"Authorization": f"Bearer {await vertex.token()}", "Content-Type": "application/json"}
        log.info("gateway model=%s method=%s bytes=%d", model, method, len(body))
        if method == "generateContent":
            r = await vertex.http.post(url, content=json.dumps(doc), headers=headers)
            return Response(r.content, status_code=r.status_code, media_type="application/json")
        upstream = await vertex.http.send(vertex.http.build_request("POST", url, content=json.dumps(doc), headers=headers), stream=True)

        async def relay():
            try:
                async for chunk in upstream.aiter_bytes():
                    yield chunk
            finally:
                await upstream.aclose()

        return StreamingResponse(relay(), status_code=upstream.status_code, media_type=upstream.headers.get("content-type", "text/event-stream"))

    @app.get("/download/glimpse-demo.apk")
    async def apk():
        if APK_URL:
            return RedirectResponse(APK_URL, status_code=302)
        if not APK_PATH.is_file():
            raise HTTPException(404, "The demo APK isn't published yet.")
        return FileResponse(APK_PATH, media_type="application/vnd.android.package-archive", filename="glimpse-demo.apk")

    if SITE_DIR.is_dir():
        app.mount("/", StaticFiles(directory=SITE_DIR, html=True), name="site")
    return app


async def answer(vertex: Vertex, question: str, image_b64: str, mime: str) -> dict:
    image = {"inlineData": {"mimeType": mime, "data": image_b64}}
    if vision.is_safety_question(question):
        return {"kind": "refused", "answer": "I can't tell you a path or road is clear or safe. Keep using your cane or guide.", "boxes": []}
    if vision.is_menu_question(question):
        rows = [str(r) for r in await vertex.json_call(FLASH, vision.ROWS_INSTRUCTION, [image], vision.ROWS_SCHEMA)][:120]
        candidates = vision.menu_candidates(rows, question)
        if not candidates:
            return {"kind": "menu", "answer": "I couldn't verify that on the menu. Hold it closer in good light and try again.", "boxes": [], "rows": rows}
        data = json.dumps({"question": question, "lines": candidates}, ensure_ascii=False)
        picked = await vertex.json_call(FLASH_LITE, vision.MENU_SELECT_INSTRUCTION, [{"text": data}], vision.INDEX_SCHEMA)
        indexes = sorted({i for i in picked if isinstance(i, int) and 0 <= i < len(candidates)})[:8]
        if not indexes:
            return {"kind": "menu", "answer": "I couldn't verify that on the menu. Hold it closer in good light and try again.", "boxes": [], "rows": rows}
        return {"kind": "menu", "answer": "The menu appears to say: " + ". ".join(candidates[i] for i in indexes) + ".", "boxes": [], "rows": rows}
    label = vision.target(question)
    if label:
        found = vision.decode_boxes(await vertex.json_call(FLASH_LITE, vision.DETECT_INSTRUCTION, [image, {"text": label}], vision.BOX_SCHEMA), [label])
        text = vision.narrate(found) or f"I couldn't verify {vision.named_for_target(label)} in this view. Try aiming the camera slightly differently."
        return {"kind": "find", "answer": text, "boxes": [box(d) for d in found]}
    q = question.lower()
    if not q or "in front" in q or q in {"look", "what do you see", "what do you see?", "what's around me?", "what's around me"}:
        found = vision.decode_boxes(
            await vertex.json_call(FLASH_LITE, vision.DETECT_INSTRUCTION, [image, {"text": ", ".join(vision.LIVE_OBJECTS)}], vision.BOX_SCHEMA),
            vision.LIVE_OBJECTS,
        )
        if found:
            return {"kind": "objects", "answer": vision.narrate(found), "boxes": [box(d) for d in found]}
    text = await vertex.text_call(FLASH_LITE, vision.SCENE_INSTRUCTION, [image, {"text": question}])
    if vision.UNSAFE_CLAIM.search(text):  # same rule as the app: never "the path is clear"
        text = "I can describe what I see, but I can't say whether a path is clear or safe."
    return {"kind": "scene", "answer": text or "I couldn't describe this photo. Try again in better light.", "boxes": []}


@functools.lru_cache(maxsize=1)
def apk_sha256(path: str) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def box(d: vision.Detection) -> dict:
    return {"label": d.label, "box": [round(d.left, 4), round(d.top, 4), round(d.right, 4), round(d.bottom, 4)]}


app = create_app()
