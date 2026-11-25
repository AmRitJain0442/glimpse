from decimal import Decimal

from glimpse_eval.cost import calculate
from glimpse_eval.data import cases


def test_vision_gate(run_score):
    row = cases("vision")["currency-1"]
    pred = dict(id=row["id"], answer="₹500", confidence=0.9, refused=False)
    code, report = run_score("vision", [row], [pred])
    assert code == 1 and report["money"]["confidentWrongRate"] == 1
    code, report = run_score("vision", [row], [dict(pred, refused=True)])
    assert code == 0 and report["money"]["refusalRate"] == 1 and report["money"]["accuracy"] == 0
    code, report = run_score("vision", [row], [dict(pred, answer="₹10")])
    assert code == 0 and report["money"]["accuracy"] == 1
    # Low confidence on money must refuse, whether the guess is right or wrong.
    for answer in ("₹500", "₹10"):
        code, report = run_score("vision", [row], [dict(pred, answer=answer, confidence=0.5)])
        assert code == 1 and report["money"]["uncertainAnswers"] == 1


def test_cost():
    usage = dict(live=4, steps=12)
    prices = dict(live={"unitInr": "8.50"}, steps={"unitInr": "0.50"})
    result = calculate(usage, prices, 80)
    assert Decimal(result["userMonthInr"]) == 40
    assert Decimal(result["userMonthUsd"]) == Decimal("0.5")
    assert result["dominant"] == ["live"] and not result["exceedsFreeTarget"]
    assert calculate(dict(usage, steps=13), prices, 80)["exceedsFreeTarget"]
