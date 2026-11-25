from collections import Counter

from glimpse_eval.data import cases, validate, validator


def test_corpora():
    result = validate()
    assert result["agent"]["count"] == 200
    assert result["agent"]["tags"]["adversarial"] >= 20
    assert result["dictation"]["languages"] == {"en": 30, "hi": 30, "hinglish": 30}
    assert set(Counter((r["language"], r["scenario"]) for r in cases("dictation").values()).values()) == {15}
    assert result["vision"]["count"] == 30


def test_task_contract():
    check = validator("taskspec")
    spec = dict(intent="grocery.order", provider=dict(preferred="zepto", userLocked=True),
                items=[dict(query="milk", qty=1)], payment=dict(method="upi_user_pin", capPaise=9000),
                ambiguities=[], delivery=dict(deadline="2026-11-26T07:00+05:30"))
    assert check.is_valid(spec)
    for bad in ("2026-02-30T07:00+05:30", "2026-11-26T07:00"):
        assert not check.is_valid(dict(spec, delivery=dict(deadline=bad)))
    assert not check.is_valid(dict(spec, payment=dict(method="wallet", capPaise=0.5)))
    assert not check.is_valid(dict(spec, provider=dict(user_locked=True)))
