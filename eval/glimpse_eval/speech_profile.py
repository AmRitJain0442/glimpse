"""Lexicon recall and false insertions for text and labelled speech cohorts."""

import re
import unicodedata

from .data import align
from .dictation import distance, normalize


def contains_term(text, term):
    text, term = normalize(text), normalize(term)
    for match in re.finditer(re.escape(term), text):
        before = text[match.start() - 1] if match.start() else " "
        after = text[match.end()] if match.end() < len(text) else " "
        if not any(unicodedata.category(char)[0] in "LMN" for char in (before, after)):
            return True
    return False


def score(cases, predictions):
    hits = positives = insertions = negatives = words = edits = 0
    failed_cases = []
    for case, prediction in align(cases, predictions):
        term = case["term"]
        if not term.strip() or not isinstance(prediction["text"], str):
            raise ValueError(f"{case['id']}: expected a term and a transcript")
        reference = case["referenceText"]
        transcript = prediction["text"]
        expected = contains_term(reference, term)
        found = contains_term(transcript, term)
        positives += expected
        negatives += not expected
        hits += expected and found
        insertions += not expected and found
        if found != expected:
            failed_cases.append(case["id"])
        reference_words = normalize(reference).split()
        words += len(reference_words)
        edits += distance(reference_words, normalize(transcript).split())
    if not positives or not negatives:
        raise ValueError("speech cohort needs both expected and absent terms")
    report = {"cases": len(cases), "wer": edits / words, "termRecall": hits / positives,
              "falseInsertionRate": insertions / negatives, "positiveCases": positives,
              "negativeCases": negatives, "termMismatches": failed_cases}
    return report, 10 * hits < 9 * positives or 100 * insertions > negatives
