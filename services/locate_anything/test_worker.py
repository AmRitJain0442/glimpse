import base64
import io
import unittest

from fastapi.testclient import TestClient
from PIL import Image

from worker import create_app, parse_detections

TOKEN = "fake-research-token-for-tests"
HEADERS = {"Authorization": f"Bearer {TOKEN}"}


class Detector:
    def detect(self, image, categories, **kwargs):
        assert image.mode == "RGB"
        assert categories == ["bottle", "pole"]
        return {"answer": "<ref>pole</ref><box><300><100><600><900></box>"}


class WorkerTests(unittest.TestCase):
    def test_label_and_coordinates_are_validated(self):
        answer = ("<ref>bottle</ref><box><0><200><100><500></box>"
                  "<box><105><220><200><550></box><box><1001><1><1002><9></box>"
                  "<ref>unexpected</ref><box><0><0><1000><1000></box>")
        self.assertEqual(parse_detections(answer, ["bottle", "pole"]), [
            {"label": "bottle", "box": [0, 0.2, 0.1, 0.5]},
            {"label": "bottle", "box": [0.105, 0.22, 0.2, 0.55]},
        ])

    def test_snapshot_route(self):
        client = TestClient(create_app(Detector(), TOKEN))
        jpeg = io.BytesIO()
        Image.new("RGB", (8, 8), color="white").save(jpeg, format="JPEG")
        request = {"image": base64.b64encode(jpeg.getvalue()).decode(), "categories": ["bottle", "pole"]}
        self.assertEqual(client.post("/detect", json=request).status_code, 401)
        response = client.post("/detect", json=request, headers=HEADERS)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["items"], [{"label": "pole", "box": [0.3, 0.1, 0.6, 0.9]}])

    def test_unlabeled_boxes_are_resolved_one_category_at_a_time(self):
        calls = []

        class Unlabeled:
            def detect(self, image, categories, **kwargs):
                calls.append(list(categories))
                if categories == ["pole"]:
                    return {"answer": "<box><300><100><600><900></box>"}
                if categories == ["bottle"]:
                    return {"answer": ""}
                return {"answer": "<box><300><100><600><900></box><box><0><0><50><50></box>"}

        client = TestClient(create_app(Unlabeled(), TOKEN))
        jpeg = io.BytesIO()
        Image.new("RGB", (8, 8), color="white").save(jpeg, format="JPEG")
        request = {"image": base64.b64encode(jpeg.getvalue()).decode(), "categories": ["bottle", "pole"]}
        response = client.post("/detect", json=request, headers=HEADERS)
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["items"], [{"label": "pole", "box": [0.3, 0.1, 0.6, 0.9]}])
        self.assertEqual(calls, [["bottle", "pole"], ["bottle"], ["pole"]])

    def test_rejects_non_jpeg(self):
        client = TestClient(create_app(Detector(), TOKEN))
        response = client.post("/detect", json={"image": "aGVsbG8=", "categories": ["pole"]}, headers=HEADERS)
        self.assertEqual(response.status_code, 400)


if __name__ == "__main__":
    unittest.main()
