"""Regression checks for transcript_to_dialogue.py's clean() (no network; run with python).

Loads only the helper functions from the converter (its top level fetches the Wiki).
"""
import os
import re

SRC = os.path.join(os.path.dirname(os.path.abspath(__file__)), "transcript_to_dialogue.py")
src = open(SRC, encoding="utf-8").read()
ns = {"re": re}
exec(src[src.index("def _floor") : src.index("def template_arg")], ns)
clean = ns["clean"]

CASES = [
    # {{FloorNumber|uk=N}} used to become the section "uk=1" (Creature of Fenkenstrain review).
    ("{{FloorNumber|uk=1}}", "1st floor"),
    ("{{FloorNumber|uk=0}}", "ground floor"),
    ("{{FloorNumber|us=3|uk=2}}", "2nd floor"),
    ("Searching the bookcase in the {{FloorNumber|uk=1}}", "Searching the bookcase in the 1st floor"),
    ("[[Dr Fenkenstrain|Fenkenstrain]] says {{sic}}hi", "Fenkenstrain says hi"),
]

failed = 0
for given, want in CASES:
    got = clean(given)
    if got != want:
        failed += 1
        print(f"FAIL clean({given!r}) = {got!r}, want {want!r}")
print(f"transcript clean: {len(CASES) - failed}/{len(CASES)} ok")
raise SystemExit(1 if failed else 0)
