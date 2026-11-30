import base64
import json

import httpx
from fastapi.testclient import TestClient

import app as demo
import vision

EDGE = "test-edge-token-0123456789abcdef"
JPEG = b"\xff\xd8\xff\xe0" + b"0" * 64
EDGE_HEADERS = {"x-glimpse-edge": EDGE, "x-glimpse-client-ip": "203.0.113.7"}


def gemini(payload) -> httpx.Response:
    return httpx.Response(200, json={"candidates": [{"content": {"parts": [{"text": json.dumps(payload) if not isinstance(payload, str) else payload}]}}]})


class FakeVertex(demo.Vertex):
    def __init__(self, handler):
        self.calls = []

        def record(request: httpx.Request):
            self.calls.append(request)
            return handler(request)

        async def token():
            return "test-access-token"

        super().__init__(transport=httpx.MockTransport(record), token_provider=token)


def client(handler, edge=EDGE, clock=None):
    kwargs = {"clock": clock} if clock else {}
    return TestClient(demo.create_app(FakeVertex(handler), edge_token=edge, **kwargs))


def look(c, question, image=JPEG, headers=EDGE_HEADERS):
    return c.post("/api/look", json={"image": base64.b64encode(image).decode(), "question": question}, headers=headers)


def test_requests_without_the_edge_token_are_refused():
    c = client(lambda r: gemini({"items": []}))
    assert c.get("/health").status_code == 200
    assert look(c, "look", headers={}).status_code == 403
    assert c.post("/v1/models/gemini-3.5-flash-lite:generateContent", json={"contents": []}).status_code == 403


def test_object_question_uses_box_2d_and_speaks_positions():
    c = client(lambda r: gemini({"items": [
        {"label": "television", "box_2d": [270, 540, 560, 910]},
        {"label": "cat", "box_2d": [570, 200, 660, 320]},
        {"label": "spaceship", "box_2d": [0, 0, 1000, 1000]},
    ]}))
    r = look(c, "What's in front of me?")
    assert r.status_code == 200
    assert r.json()["answer"] == "I may see a television on the right; a cat on the left."
    assert {b["label"] for b in r.json()["boxes"]} == {"television", "cat"}


def test_find_never_claims_absence():
    c = client(lambda r: gemini({"items": []}))
    r = look(c, "Is there a wallet in front of me?")
    assert r.json()["answer"] == "I couldn't verify a wallet in this view. Try aiming the camera slightly differently."
    assert r.json()["kind"] == "find"


def test_path_questions_are_refused_without_calling_gemini():
    calls = []
    c = client(lambda r: calls.append(r) or gemini({"items": []}))
    assert "can't tell you a path" in look(c, "Is it safe to cross the road?").json()["answer"]
    assert calls == []


def test_menu_price_quotes_printed_rows_only():
    replies = iter([
        gemini({"items": ["Saravana Tiffin House", "Masala Dosa ₹120", "Idli (2 pcs) ₹80", "Filter Coffee ₹40"]}),
        gemini({"items": [0, 7, -1]}),
    ])
    c = client(lambda r: next(replies))
    r = look(c, "How much is the masala dosa on the menu?")
    assert r.json()["answer"] == "The menu appears to say: Masala Dosa ₹120."


def test_scene_answer_cannot_say_the_path_is_clear():
    c = client(lambda r: gemini("Probably the path ahead is clear."))
    assert "can't say whether a path is clear" in look(c, "describe this").json()["answer"]


def test_gateway_forwards_only_allowed_models_and_clamps_output():
    seen = {}

    def handler(request: httpx.Request):
        seen["url"] = str(request.url)
        seen["auth"] = request.headers["authorization"]
        seen["body"] = json.loads(request.content)
        return gemini("hi")

    c = client(handler)
    ok = c.post("/v1/models/gemini-3.5-flash-lite:generateContent", headers=EDGE_HEADERS, json={
        "contents": [{"role": "user", "parts": [{"text": "hi"}]}],
        "generationConfig": {"maxOutputTokens": 999999}, "tools": [{"googleSearch": {}}],
    })
    assert ok.status_code == 200
    assert seen["url"].endswith("/publishers/google/models/gemini-3.5-flash-lite:generateContent")
    assert seen["auth"] == "Bearer test-access-token"
    assert seen["body"]["generationConfig"]["maxOutputTokens"] == demo.MAX_OUTPUT_TOKENS
    assert "tools" not in seen["body"]
    assert c.post("/v1/models/gemini-9-ultra:generateContent", headers=EDGE_HEADERS, json={"contents": []}).status_code == 404
    assert c.post("/v1/models/gemini-3.5-flash:countTokens", headers=EDGE_HEADERS, json={"contents": []}).status_code == 404


def test_gateway_streams_tts():
    c = client(lambda r: httpx.Response(200, content=b'data: {"x":1}\n\n', headers={"content-type": "text/event-stream"}))
    r = c.post("/v1/models/gemini-2.5-flash-tts:streamGenerateContent?alt=sse", headers=EDGE_HEADERS, json={"contents": []})
    assert r.status_code == 200 and r.content == b'data: {"x":1}\n\n'


def test_rate_limit_per_client():
    now = [0.0]
    c = client(lambda r: gemini({"items": []}), clock=lambda: now[0])
    n = demo.LOOK_PER_MINUTE
    codes = [look(c, "is there a cup here").status_code for _ in range(n + 1)]
    assert codes[:n] == [200] * n and codes[n] == 429
    other = dict(EDGE_HEADERS, **{"x-glimpse-client-ip": "198.51.100.9"})
    assert look(c, "is there a cup here", headers=other).status_code == 200
    now[0] += 61
    assert look(c, "is there a cup here").status_code == 200


def test_without_an_edge_token_visitors_are_told_apart_by_the_front_end_address():
    now = [0.0]
    c = client(lambda r: gemini({"items": []}), edge="", clock=lambda: now[0])
    spoofed = {"x-forwarded-for": "1.2.3.4, 203.0.113.50"}
    codes = [look(c, "is there a cup here", headers=spoofed).status_code for _ in range(demo.LOOK_PER_MINUTE + 1)]
    assert codes[-1] == 429
    # Changing the self-reported part doesn't reset the limit: the front end's entry is last.
    assert look(c, "is there a cup here", headers={"x-forwarded-for": "9.9.9.9, 203.0.113.50"}).status_code == 429
    assert look(c, "is there a cup here", headers={"x-forwarded-for": "203.0.113.51"}).status_code == 200


def test_rejects_non_images():
    c = client(lambda r: gemini({"items": []}))
    assert look(c, "look", image=b"GIF89a....").status_code == 400


def test_target_parsing_matches_the_app():
    assert vision.target("Is there a wallet placed in front of me?") == "wallet"
    assert vision.target("find my keys") == "keys"
    assert vision.target("Are there any stairs in front of me?") is None
    assert vision.target("what's on the menu") is None


def test_apk_download_redirects_to_cloud_storage(monkeypatch):
    monkeypatch.setattr(demo, "APK_URL", "https://storage.googleapis.com/bucket/glimpse-demo.apk")
    monkeypatch.setattr(demo, "APK_SHA256", "ab" * 32)
    monkeypatch.setattr(demo, "APK_BYTES", 75_000_000)
    c = client(lambda r: gemini({"items": []}), edge="")
    r = c.get("/download/glimpse-demo.apk", follow_redirects=False)
    assert r.status_code == 302 and r.headers["location"].startswith("https://storage.googleapis.com/")
    assert c.get("/api/status").json() == {"demo": True, "apk": True, "apkBytes": 75_000_000, "apkSha256": "ab" * 32}
