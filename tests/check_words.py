#!/usr/bin/env python3
import re
from collections import Counter
from pathlib import Path


def placeholders(text):
    return Counter(re.findall(r"\{[^{}]*\}|%(?:\d+\$)?[sdf]", text))


assets = Path(__file__).resolve().parents[1] / "app/src/main/assets"
rows = []
for name in ("words.tsv", "answers.tsv"):
    lines = (assets / name).read_text(encoding="utf-8").splitlines()
    if not lines:
        raise SystemExit(f"{name} is empty")
    rows += [(f"{name}:{number}", row) for number, row in enumerate(lines, 1)]
keys = {}
errors = []
for place, row in rows:
    cells = [cell.strip() for cell in row.split("\t")]
    if len(cells) != 4 or not all(cells):
        errors.append(f"{place}: expected four non-empty languages")
        continue
    english = cells[0]
    if english in keys:
        errors.append(f"{place}: duplicate English key from {keys[english]}")
    keys[english] = place
    expected = placeholders(english)
    if any(placeholders(cell) != expected for cell in cells[1:]):
        errors.append(f"{place}: placeholders differ")
# Fixed texts in the code. Texts put together from parts are not found this way.
SHOWN = re.compile(r'\b(?:text|button|toast|sheet|say|reply|status|confirm|field)\(\s*(?:m\.\w+, )?"((?:[^"\\]|\\.)*)"')
for file in sorted((assets.parent / "java").rglob("*.kt")):
    for literal in SHOWN.findall(file.read_text(encoding="utf-8")):
        if "$" not in literal and re.search("[A-Za-z]{2}", literal) and literal.replace('\\"', '"').strip() not in keys:
            errors.append(f"{file.name}: no translation for: {literal}")
if errors:
    raise SystemExit("\n".join(errors))
print(f"Checked {len(rows)} translations.")
