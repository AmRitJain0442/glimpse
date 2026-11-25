"""Monthly usage times marginal unit cost in INR."""
import json
from decimal import Decimal
from pathlib import Path


def nonnegative(value):
    number = Decimal(str(value))
    if not number.is_finite() or number < 0:
        raise ValueError("expected a finite nonnegative amount")
    return number


def calculate(profile, pricing, fx):
    fx = nonnegative(fx)
    if not fx:
        raise ValueError("FX must be positive")
    if profile.keys() != pricing.keys() or not pricing:
        raise ValueError("profile must specify every priced unit exactly once")
    lines = {key: nonnegative(units) * nonnegative(pricing[key]["unitInr"])
             for key, units in profile.items()}
    total = sum(lines.values())
    return {"lineItemsInr": {key: str(amount) for key, amount in lines.items()},
            "userMonthInr": str(total), "userMonthUsd": str(round(total / fx, 4)),
            "exceedsFreeTarget": total > 40,
            "dominant": [key for key in lines if lines[key] == max(lines.values()) and total]}


def load(path):
    return json.loads(Path(path).read_text(encoding="utf-8-sig"), parse_float=Decimal)
