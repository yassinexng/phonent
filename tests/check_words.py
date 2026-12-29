#!/usr/bin/env python3
import re
from collections import Counter
from pathlib import Path


def placeholders(text):
    return Counter(re.findall(r"\{[^{}]*\}|%(?:\d+\$)?[sdf]", text))


path = Path(__file__).resolve().parents[1] / "app/src/main/assets/words.tsv"
rows = path.read_text(encoding="utf-8").splitlines()
if not rows:
    raise SystemExit("words.tsv is empty")
keys = {}
errors = []
for number, row in enumerate(rows, 1):
    cells = [cell.strip() for cell in row.split("\t")]
    if len(cells) != 4 or not all(cells):
        errors.append(f"words.tsv:{number}: expected four non-empty languages")
        continue
    english = cells[0]
    if english in keys:
        errors.append(f"words.tsv:{number}: duplicate English key from line {keys[english]}")
    keys[english] = number
    expected = placeholders(english)
    if any(placeholders(cell) != expected for cell in cells[1:]):
        errors.append(f"words.tsv:{number}: placeholders differ")
if errors:
    raise SystemExit("\n".join(errors))
print(f"Checked {len(rows)} translations.")
