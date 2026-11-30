"""Authenticated, snapshot-only HTTP adapter for NVIDIA's research worker."""
import asyncio
import base64
import binascii
import hmac
import io
import json
import os
import re
import unicodedata
from pathlib import Path

from fastapi import FastAPI, HTTPException, Request
from PIL import Image, UnidentifiedImageError
from starlette.concurrency import run_in_threadpool

MAX_BODY = 1_400_000
MAX_IMAGE_PIXELS = 4_000_000
MODEL_TOKEN = re.compile(r"<ref>([^<>]*)</ref>|<box><([0-9]{1,4})><([0-9]{1,4})><([0-9]{1,4})><([0-9]{1,4})></box>")


def parse_detections(answer, categories):
    allowed = {item.casefold(): item for item in categories}
    label = categories[0] if len(categories) == 1 else None
    items = []
    for token in MODEL_TOKEN.finditer(answer):
        if token[1] is not None:
            label = allowed.get(token[1].strip().casefold())
            continue
        left, top, right, bottom = map(int, token.groups()[1:])
        if label and 0 <= left < right <= 1000 and 0 <= top < bottom <= 1000:
            items.append({"label": label, "box": [n / 1000 for n in (left, top, right, bottom)]})
            if len(items) == 50:
                break
    return items


def has_unlabeled_boxes(answer):
    """True when the answer has boxes but no <ref> label to say which category they belong to."""
    tokens = list(MODEL_TOKEN.finditer(answer))
    return any(t[1] is None for t in tokens) and not any(t[1] is not None for t in tokens)


def _ask(detector, image, categories):
    answer = detector.detect(image, categories, generation_mode="hybrid", max_new_tokens=640, verbose=False)
    if not isinstance(answer, dict) or not isinstance(answer.get("answer"), str):
        raise RuntimeError("Invalid model output")
    return answer["answer"]


def detect(detector, jpeg, categories):
    with Image.open(io.BytesIO(jpeg), formats=["JPEG"]) as source:
        if source.width * source.height > MAX_IMAGE_PIXELS:
            raise ValueError("image dimensions exceed the limit")
        with source.convert("RGB") as image:
            answer = _ask(detector, image, categories)
            if len(categories) == 1 or not has_unlabeled_boxes(answer):
                return parse_detections(answer, categories)
            # NVIDIA's worker documents only <box> tags, not which category each box answers. Never
            # guess: ask once per category so every box's label is known. One GPU pass per category.
            items = []
            for category in categories:
                items += parse_detections(_ask(detector, image, [category]), [category])
                if len(items) >= 50:
                    break
            return items[:50]


def create_app(detector, token):
    if not token.isascii() or len(token) < 24 or any(ch.isspace() for ch in token):
        raise ValueError("Set a random server token of at least 24 ASCII characters")

    app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
    gpu = asyncio.Lock()
    expected = f"Bearer {token}".encode()

    @app.get("/healthz")
    async def health():
        return {"ready": True}

    @app.post("/detect")
    async def run(request: Request):
        authorization = request.headers.get("Authorization", "").encode()
        if not hmac.compare_digest(authorization, expected):
            raise HTTPException(401, "Authentication required")

        body = bytearray()
        async for chunk in request.stream():
            if len(body) + len(chunk) > MAX_BODY:
                raise HTTPException(413, "Snapshot is too large")
            body.extend(chunk)
        try:
            payload = json.loads(body)
            categories = payload["categories"]
            if not isinstance(categories, list) or not 1 <= len(categories) <= 32:
                raise ValueError
            for item in categories:
                if not isinstance(item, str) or not 1 <= len(item) <= 60:
                    raise ValueError
                if any(not (ch.isalnum() or ch in " '-’" or unicodedata.category(ch)[0] == "M") for ch in item):
                    raise ValueError
            jpeg = base64.b64decode(payload["image"], validate=True)
        except (TypeError, KeyError, ValueError, binascii.Error) as error:
            raise HTTPException(400, "Expected a JPEG and one to thirty-two object categories") from error

        if gpu.locked():
            raise HTTPException(429, "Detector is busy")
        async with gpu:
            try:
                items = await run_in_threadpool(detect, detector, jpeg, categories)
            except (Image.DecompressionBombError, UnidentifiedImageError, OSError, ValueError) as error:
                raise HTTPException(400, "Invalid JPEG") from error
            except RuntimeError as error:
                raise HTTPException(503, "Detector unavailable") from error
        return {"items": items}

    return app


def production_app():
    from locateanything_worker import LocateAnythingWorker

    snapshot = Path(os.environ["GLIMPSE_LOCATE_MODEL"]).resolve(strict=True)
    if not (snapshot / "config.json").is_file():
        raise ValueError("GLIMPSE_LOCATE_MODEL must point to a reviewed local model snapshot")
    token = os.environ["GLIMPSE_LOCATE_TOKEN"]
    return create_app(LocateAnythingWorker(str(snapshot)), token)
