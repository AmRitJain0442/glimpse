"""Local schema resolution and complete-cohort JSONL loading."""
import json
from collections import Counter
from datetime import datetime
from pathlib import Path

from jsonschema import Draft202012Validator, FormatChecker

ROOT = Path(__file__).resolve().parents[1]
FILES = {"agent": ("agent_cases", "agent_case"),
         "dictation": ("dictation_cases", "dictation_case"),
         "speech-profile": ("speech_profile_cases", "speech_profile_case"),
         "vision": ("vision_manifest.example", "vision_case")}
FORMATS = FormatChecker()


@FORMATS.checks("offset-timestamp", raises=ValueError)
def offset_timestamp(value):
    return not isinstance(value, str) or datetime.fromisoformat(value).utcoffset() is not None


def read_rows(path):
    with Path(path).open(encoding="utf-8-sig") as stream:
        for number, line in enumerate(stream, 1):
            try:
                row = json.loads(line)
                if not isinstance(row, dict):
                    raise ValueError("expected an object")
            except ValueError as error:
                raise ValueError(f"{path}:{number}: {error}") from error
            yield row


def index(rows):
    result = {}
    for row in rows:
        key = row["id"]
        if not isinstance(key, str) or not key or key in result:
            raise ValueError(f"invalid or duplicate id: {key}")
        result[key] = row
    if not result:
        raise ValueError("empty cohort")
    return result


def align(cases, predictions):
    by_id = index(predictions)
    if cases.keys() != by_id.keys():
        raise ValueError(f"prediction ID mismatch: {sorted(cases.keys() ^ by_id.keys())}")
    return [(case, by_id[key]) for key, case in cases.items()]


def validator(name):
    def load(contract):
        path = ROOT / "schemas" / f"{contract}.schema.json"
        return json.loads(path.read_text(encoding="utf-8"))

    schema = load(name)
    if name in ("agent_case", "dictation_case"):
        # Bundle the referenced URN as a local Draft 2020-12 schema resource.
        schema["$defs"] = {"taskSpec": load("taskspec")}
    Draft202012Validator.check_schema(schema)
    return Draft202012Validator(schema, format_checker=FORMATS)


def cases(kind, path=None):
    filename, schema = FILES[kind]
    check = validator(schema)
    rows = index(read_rows(path or ROOT / "fixtures" / (filename + ".jsonl")))
    for key, row in rows.items():
        error = next(check.iter_errors(row), None)
        if error:
            raise ValueError(f"{key} {error.json_path}: {error.message}")
    return rows


def validate():
    report = {}
    for kind in FILES:
        rows = cases(kind)
        if kind == "agent" and len(rows) != 200:
            raise ValueError("expected exactly 200 agent cases")
        report[kind] = {"count": len(rows),
                        "languages": Counter(r["language"] for r in rows.values() if "language" in r),
                        "tags": Counter(t for r in rows.values() for t in r.get("tags", []))}
    return report
