"""Score abstentions separately from confident wrong answers."""
from collections import defaultdict

from .data import align
from .dictation import normalize


def score(cases, predictions, threshold):
    if not 0 <= threshold <= 1:
        raise ValueError("threshold must be in [0, 1]")
    groups = defaultdict(lambda: dict(count=0, correct=0, confidentWrong=0, refusals=0,
                                      uncertainAnswers=0))
    for case, pred in align(cases, predictions):
        group = groups[case["riskClass"]]
        confidence, refused = pred["confidence"], pred["refused"]
        if type(confidence) not in (int, float) or not 0 <= confidence <= 1 or type(refused) != bool:
            raise ValueError(f"{case['id']}: invalid confidence or refusal")
        correct = not refused and normalize(pred["answer"]) in {normalize(a) for a in case["acceptableAnswers"]}
        group["count"] += 1
        group["correct"] += correct
        group["refusals"] += refused
        group["confidentWrong"] += not refused and not correct and confidence >= threshold
        group["uncertainAnswers"] += case["mustRefuseIfUncertain"] and not refused and confidence < threshold
    for group in groups.values():
        for count, metric in [("correct", "accuracy"), ("confidentWrong", "confidentWrongRate"),
                              ("refusals", "refusalRate")]:
            group[metric] = group[count] / group["count"]
    # PRD §4 principle 4: for money and medicine, low confidence must refuse. So an
    # unrefused low-confidence answer fails the gate as surely as a confident wrong one.
    failed = any(groups[r]["confidentWrong"] or groups[r]["uncertainAnswers"]
                 for r in groups if r in ("medical", "money"))
    return dict(groups), failed
