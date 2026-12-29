"""Tests weakness_check.weaknesses() on fixtures (rsmod-backlog#1477).

Plain infobox (Vardorvis form: one type, ids over id1..idN), versioned (Kraken form: type1 None,
type2 Earth with its own id2), a blank percent, and "None". Run: python tools/bosses/test_weakness_check.py
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import weakness_check as wc  # noqa: E402

problems = []


def check(name, text, want):
    got = wc.weaknesses(wc.fields(text))
    if got != want:
        problems.append(f"{name}: {got}, want {want}")


check("plain", "|name = V\n|elementalweaknesstype = Fire\n|elementalweaknesspercent = 35\n|id1 = 12223,12426\n|id2 = 12223,12426\n|id3 = 12224\n",
      [([12223, 12224, 12426], "Fire", 35)])
check("versioned", "|elementalweaknesstype1 = None\n|elementalweaknesstype2 = Earth\n|elementalweaknesspercent1 = \n|elementalweaknesspercent2 = 50\n|id1 = 496\n|id2 = 494\n",
      [([494], "Earth", 50)])
check("blank percent", "|elementalweaknesstype = Water\n|elementalweaknesspercent = \n|id1 = 1\n", [])
check("none", "|elementalweaknesstype = None\n|elementalweaknesspercent = 10\n|id1 = 1\n", [])

print(f"weakness_check parse: {'ok' if not problems else 'FAIL'}")
for p in problems:
    print("  " + p)
sys.exit(0 if not problems else 1)
