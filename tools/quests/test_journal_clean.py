"""Regression checks for journals_from_wiki.py's clean() (no network; run with python).

Loads only the helper functions from the generator (its top level reads the arguments and the Wiki cache).
"""
import os
import re
import sys

SRC = os.path.join(os.path.dirname(os.path.abspath(__file__)), "journals_from_wiki.py")
src = open(SRC, encoding="utf-8").read()
ns = {"re": re}
exec(src[src.index("def _floor") : src.index("def plain")], ns)
clean = ns["clean"]

CASES = [
    # {{FloorNumber|uk=N}} used to become "uk=1" in 25 journals (rsmod-backlog#82), as the transcript tool's
    # dialogues once did; both now give the same words.
    ("speak to Councillor Andrews on east side of the {{FloorNumber|uk=1}}.",
     "speak to Councillor Andrews on east side of the 1st floor."),
    ("{{FloorNumber|uk=0}}", "ground floor"),
    ("{{FloorNumber|uk=2|nohelp=y}}", "2nd floor"),
    ("{{FloorNumber|uk=12}}", "12th floor"),
    ("{{Colour|#000080|Go to the {{FloorNumber|uk=3}}.}}", "<col=000080>Go to the 3rd floor.</col>"),
    # The generic rule still keeps a template's text after its first pipe.
    ("[[Lumbridge Castle|the castle]] {{plink|Bucket}}", "the castle Bucket"),
]

failed = 0
for given, want in CASES:
    got = clean(given)
    if got != want:
        failed += 1
        print(f"FAIL clean({given!r}) = {got!r}, want {want!r}")
print(f"journal clean: {len(CASES) - failed}/{len(CASES)} ok")
sys.exit(1 if failed else 0)
