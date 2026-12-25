"""Regression check (#1543): food_to_tsv.py's reading of the Wiki "Food/All food" heal cell.

The old reading took any two numbers for "heal x bites": "8 – 12" (cave eel) became 8 a bite in 12 bites, "3 + 7%"
(kebab) 3 in 7. The cells below are the table's own (raw wikitext, 12-25). Run: python tools/skills/test_food_heals.py
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from food_heals import BAD, heal_cell  # noqa: E402

CASES = [
    # (cell, (heal a bite, bites, rule))
    ("20", (20, 1, False)),
    (" data-sort-value=12 |6 \u00d7 2", (6, 2, False)),
    (" data-sort-value=12 |4 \u00d7 3", (4, 3, False)),
    (" data-sort-value=100 | 5 x 20", (5, 20, False)),
    (" data-sort-value=12 |8 \u2013 12", (8, 1, True)),
    (" data-sort-value=5 |1 \u2013 5", (1, 1, True)),
    (" data-sort-value=3 |3 + 7%", (3, 1, True)),
    ("3 - 22", (3, 1, True)),
    ("12 + 9", (12, 1, True)),
    (' data-sort-value=64 style="white-space: nowrap;" |(3 - 16) \u00d7 4', None),
]
NAMES = [("trail_sweets", False), ("trail_clue_scroll", True), ("cert_shark", True), ("shark", False),
         ("placeholder_kebab", True), ("kebab", False), ("trail_sweets2", True)]

bad = []
for cell, want in CASES:
    got = heal_cell(cell)
    if got != want:
        bad.append(f"heal_cell({cell!r}) = {got}, want {want}")
for name, want in NAMES:
    if bool(BAD.search(name)) != want:
        bad.append(f"BAD({name}) = {not want}, want {want}")
for line in bad:
    print("FAIL", line)
print(f"food heals: {len(CASES) + len(NAMES) - len(bad)} of {len(CASES) + len(NAMES)} ok")
sys.exit(1 if bad else 0)
