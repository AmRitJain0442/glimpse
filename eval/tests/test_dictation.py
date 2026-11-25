from glimpse_eval.data import cases
from glimpse_eval.dictation import distance, normalize, rate


def test_edits():
    assert distance([], []) == 0
    assert distance("", "a") == 1
    assert distance("क्या", "क्या") == 0
    assert distance(normalize("घर, चलो").split(), ["घर", "चलो"]) == 1
    assert distance("one two".split(), "one extra two".split()) == 1
    assert rate(0, 0) == 0 and rate(1, 0) is None


def test_promotion(run_score):
    rows = cases("dictation")
    compose, do = rows["dict-en-1"], rows["dict-en-16"]
    preds = []
    for provider in ("base", "flow"):
        preds.extend([dict(id=compose["id"], provider=provider,
                           text=compose["referenceText"] if provider == "flow" else ""),
                      dict(id=do["id"], provider=provider, text=do["referenceText"],
                           taskSpec=do["referenceTaskSpec"] if provider == "flow" else {})])
    code, report = run_score("dictation", [compose, do], preds, "--baseline", "base",
                             "--usd-per-minute", "0.008")
    assert code == 0
    assert report["flow"]["composePromotion"] == report["flow"]["doPromotion"] == "pass"
    assert report["flow"]["slotAccuracy"] == 1 and report["base"]["slotAccuracy"] == 0
    assert report["flow"]["wer"] == report["flow"]["cer"] == 0
    assert report["base"]["wordEdits"] == len(compose["referenceText"].split())
