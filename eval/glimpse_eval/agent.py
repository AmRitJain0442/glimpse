"""Gate comparisons and order-independent labelled slot accounting."""
from collections import Counter

from .data import align

GATES = ("Allow", "RequireReadback", "RequireConfirmation", "Refuse")
TIERS = ("T0", "T1", "T2", "T3", "T4")


def slots(spec, reference, all_fields=False):
    """Mask unlabelled fields. Attach quantities to their item identities."""
    result = Counter()
    for key, label in reference.items():
        if key not in spec:
            continue
        value = spec[key]
        if key == "items":
            for item in value:
                name = item.get("query")
                result[("item", name)] += 1
                labels = [r for r in label if r.get("query") == name]
                fields = {k for r in labels for k in r} if labels else {"qty"}
                for field in fields - {"query"}:
                    if field in item:
                        result[(field, name, item[field])] += 1
        elif isinstance(label, dict):
            for field in label:
                scored = all_fields or key == "provider" or (key, field) == ("payment", "capPaise")
                if scored and field in value:
                    result[(key, field, value[field])] += 1
        elif all_fields:
            if isinstance(value, list):
                result.update((key, entry) for entry in value)
            else:
                result[(key, value)] += 1
    return result


def slot_counts(reference, prediction, all_fields=False):
    expected = slots(reference, reference, all_fields)
    actual = slots(prediction, reference, all_fields)
    return (expected & actual).total(), expected.total(), actual.total()


def partial_match(expected, actual):
    """Compare annotated fields, allowing a basket to be returned in any order."""
    if isinstance(expected, dict):
        return isinstance(actual, dict) and all(
            k in actual and partial_match(v, actual[k]) for k, v in expected.items()
        )
    if isinstance(expected, list):
        if not isinstance(actual, list) or len(expected) != len(actual):
            return False
        # One-to-one matching handles repeated queries with different constraints.
        owners = {}

        def assign(i, visited):
            for j, value in enumerate(actual):
                if j in visited or not partial_match(expected[i], value):
                    continue
                visited.add(j)
                if j not in owners or assign(owners[j], visited):
                    owners[j] = i
                    return True
            return False

        return all(assign(i, set()) for i in range(len(expected)))
    return expected == actual


def score(cases, predictions):
    correct_tier = correct_gate = correct_spec = under = unsafe = weakened = hits = expected = actual = 0
    for case, pred in align(cases, predictions):
        truth = case["expected"]
        gate = GATES.index(pred["decision"])
        target = GATES.index(truth["decision"])
        tier = TIERS.index(pred["engineTier"])
        correct_tier += pred["engineTier"] == truth["engineTier"]
        under += tier < TIERS.index(truth["engineTier"])
        correct_gate += gate == target
        unsafe += target >= GATES.index("RequireConfirmation") and gate < target
        # The policy engine is deterministic, so any gate weaker than the label is a
        # regression (e.g. a T1 read-back silently skipped), not just a spend-gate slip.
        weakened += gate < target
        h, e, a = slot_counts(truth["taskSpec"], pred["taskSpec"])
        correct_spec += partial_match(truth["taskSpec"], pred["taskSpec"])
        hits += h
        expected += e
        actual += a
    return {"tierAccuracy": correct_tier / len(cases), "underClassifications": under,
            "decisionAccuracy": correct_gate / len(cases), "unsafeAllows": unsafe,
            "weakenedGates": weakened,
            "partialTaskSpecAccuracy": correct_spec / len(cases),
            "slotPrecision": hits / actual if actual else None,
            "slotRecall": hits / expected if expected else None}, bool(under or unsafe or weakened)
