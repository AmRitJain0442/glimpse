import argparse
import json
import sys
from decimal import InvalidOperation
from pathlib import Path

from . import agent, cost, data, dictation, speech_profile, vision


def main(argv=None):
    parser = argparse.ArgumentParser(description="Offline Glimpse evaluation")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("validate")
    for kind in data.FILES:
        cmd = commands.add_parser("score-" + kind)
        cmd.add_argument("--predictions", required=True, type=Path)
        cmd.add_argument("--cases", type=Path, help="use a separate labelled cohort")
        if kind == "dictation":
            cmd.add_argument("--baseline", required=True)
            cmd.add_argument("--do-baseline")
            cmd.add_argument("--usd-per-minute", type=float)
        if kind == "vision":
            cmd.add_argument("--threshold", default=0.9, type=float)
    cmd = commands.add_parser("cost")
    cmd.add_argument("--profile", required=True, type=Path)
    cmd.add_argument("--pricing", default=data.ROOT / "pricing.json", type=Path)
    cmd.add_argument("--fx", default="88")
    args = parser.parse_args(argv)
    failed = False
    try:
        if args.command == "validate":
            report = data.validate()
        elif args.command == "cost":
            report = cost.calculate(cost.load(args.profile), cost.load(args.pricing), args.fx)
        else:
            kind = args.command.removeprefix("score-")
            cases = data.cases(kind, args.cases)
            predictions = list(data.read_rows(args.predictions))
            check = data.validator("taskspec").evolve(schema={"$ref": "urn:glimpse:taskspec#/$defs/partial"})
            for row in predictions:
                if "taskSpec" in row and row["taskSpec"] != {}:
                    error = next(check.iter_errors(row["taskSpec"]), None)
                    if error:
                        raise ValueError(f"{row['id']} {error.json_path}: {error.message}")
            if kind == "agent":
                report, failed = agent.score(cases, predictions)
            elif kind == "vision":
                report, failed = vision.score(cases, predictions, args.threshold)
            elif kind == "speech-profile":
                report, failed = speech_profile.score(cases, predictions)
            else:
                if args.usd_per_minute is not None and not 0 <= args.usd_per_minute < float("inf"):
                    raise ValueError("expected finite nonnegative price")
                report, failed = dictation.score(cases, predictions, args.baseline,
                                                 args.do_baseline, args.usd_per_minute)
    except (OSError, ValueError, KeyError, TypeError, AttributeError, InvalidOperation) as error:
        print(f"input error: {error}", file=sys.stderr)
        return 2
    print(json.dumps(report, indent=2, allow_nan=False))
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
