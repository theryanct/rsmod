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

# Headings followed by an editor comment must stay their own section. Dialogues generated before the
# converter stripped the comment lost the header and their lines merged into the previous section
# (Fight Arena spectator, Priest in Peril "Unlocking Drezel's cell", +7; checker audit 2026-12-08).
ns_rows = {"re": re}
exec(src[src.index("def _floor") : src.index("def fetch")], ns_rows)
to_rows = ns_rows["to_rows"]
ROW_CASES = [
    (
        "===Talking to Spectator after getting the armour=== <!--armour need not be equipped-->\n"
        "* '''Spectator:''' Hello there.",
        [("0", "section", "Talking to Spectator after getting the armour"), ("1", "line", "Spectator", "Hello there.")],
    ),
    (
        "===Unlocking Drezel's cell=== <!-- also same dialogue for talking to him again-->\n"
        "* '''Player:''' The key fit the lock!",
        [("0", "section", "Unlocking Drezel's cell"), ("1", "line", "Player", "The key fit the lock!")],
    ),
    ("==Two== <!-- a --> <!-- b -->", [("0", "section", "Two")]),
    ("==Plain==", [("0", "section", "Plain")]),
]
row_failed = 0
for given, want in ROW_CASES:
    got = to_rows(given)
    if got != want:
        row_failed += 1
        print(f"FAIL to_rows({given!r}) = {got!r}, want {want!r}")
print(f"transcript headings: {len(ROW_CASES) - row_failed}/{len(ROW_CASES)} ok")
raise SystemExit(1 if failed or row_failed else 0)
