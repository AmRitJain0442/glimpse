import json
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))


@pytest.fixture
def run_score(tmp_path, capsys):
    from glimpse_eval.__main__ import main

    def run(kind, cases, predictions, *flags):
        paths = []
        for name, rows in (("cases", cases), ("predictions", predictions)):
            path = tmp_path / (name + ".jsonl")
            path.write_text("".join(json.dumps(r) + "\n" for r in rows), encoding="utf-8")
            paths.extend(["--" + name, str(path)])
        code = main(["score-" + kind, *paths, *flags])
        captured = capsys.readouterr()
        return code, json.loads(captured.out) if captured.out else captured.err
    return run
