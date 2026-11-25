"""Corpus edit distances and paired provider comparisons."""
from collections import defaultdict
import unicodedata

from .agent import slot_counts
from .data import align


def normalize(text):
    return " ".join(unicodedata.normalize("NFC", text).casefold().split())


def distance(source, target):
    previous = list(range(len(target) + 1))
    for i, left in enumerate(source, 1):
        current = [i]
        for j, right in enumerate(target, 1):
            current.append(min(current[-1] + 1, previous[j] + 1,
                               previous[j - 1] + (left != right)))
        previous = current
    return previous[-1]


def rate(errors, size):
    return errors / size if size else (None if errors else 0)


def metrics(pairs):
    words = chars = edits = char_edits = compose = errors = total = 0
    for case, pred in pairs:
        ref, hyp = normalize(case["referenceText"]), normalize(pred["text"])
        diff = distance(ref.split(), hyp.split())
        edits += diff
        words += len(ref.split())
        chars += len(ref)
        char_edits += distance(ref, hyp)
        if case["scenario"] == "compose":
            compose += diff
        else:
            hits, expected, actual = slot_counts(case["referenceTaskSpec"], pred["taskSpec"], True)
            errors += max(expected, actual) - hits
            total += max(expected, actual)
    return {"wer": rate(edits, words), "cer": rate(char_edits, chars), "wordEdits": edits,
            "composeEdits": compose, "slotErrors": errors,
            "slotAccuracy": 1 - errors / total if total else None}


def score(cases, predictions, baseline, do_baseline=None, price=None):
    groups = defaultdict(list)
    for pred in predictions:
        groups[pred["provider"]].append(pred)
    results = {p: metrics(align(cases, rows)) for p, rows in groups.items()}
    compose_ref = results[baseline]["composeEdits"]
    do_ref = results[do_baseline or baseline]["slotErrors"]
    for row in results.values():
        quality = compose_ref > 0 and 100 * row["composeEdits"] <= 70 * compose_ref
        row["composeQualityPass"] = quality
        row["composePromotion"] = ("fail" if not quality else "price_required" if price is None
                                   else "pass" if price <= 0.008 else "fail")
        row["doPromotion"] = "pass" if do_ref and 100 * row["slotErrors"] <= 75 * do_ref else "fail"
    return results, False
