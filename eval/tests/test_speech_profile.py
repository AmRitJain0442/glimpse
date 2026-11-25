from glimpse_eval.data import cases
from glimpse_eval.speech_profile import contains_term, score


def test_speech_gate_fails_for_false_insertion():
    cohort = cases("speech-profile")
    predictions = [{"id": key, "text": row["referenceText"]} for key, row in cohort.items()]
    report, failed = score(cohort, predictions)
    assert report["cases"] == 60
    assert report["termRecall"] == 1
    assert not failed

    negative = next(row for row in cohort.values() if not contains_term(row["referenceText"], row["term"]))
    next(row for row in predictions if row["id"] == negative["id"])["text"] += " " + negative["term"]
    report, failed = score(cohort, predictions)
    assert report["falseInsertionRate"] > 0.01
    assert failed


def test_detection_preserves_hindi_word_boundaries():
    assert contains_term("रवि को फोन करो", "रवि")
    assert not contains_term("रविवार को फोन करो", "रवि")
