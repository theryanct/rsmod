#!/usr/bin/env python3
"""Must-pass and must-fail cases for base_checks.py, and for the wiring that makes base come first."""
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import base_checks as b  # noqa: E402

GOOD = "QH-SEMANTIC quests=150 coord=0 meaning=0 trace=9 endstate=0 multivar=45\n"
SKRACH = "QH-SEMANTIC quests=150 coord=2 meaning=11 trace=0 endstate=2 multivar=45\n"  # f4cf72ff3


def wf(name):
    return open(os.path.join(HERE, "..", "..", ".github", "workflows", name), encoding="utf-8").read().replace("\r\n", "\n")


def job(text, name):
    m = re.search(rf"^  {name}:\n(.*?)(?=^  [\w-]+:\n|\Z)", text, re.M | re.S)
    return m.group(1) if m else ""


def needs(text, name):
    m = re.search(r"^    needs: (.*)$", job(text, name), re.M)
    return set(re.findall(r"[\w-]+", m.group(1))) if m else set()


has = {"api/player", "content/skills/cooking"}.__contains__
row = ["content/quests/src/integration/kotlin/x/FooTest.kt", "x.FooTest", "MISSING", "0"]
slow = ["content/quests/src/integration/kotlin/x/InterruptionTest.kt", "x.InterruptionTest", "MISSING", "0"]
far = ["content/bosses/src/integration/kotlin/x/BarTest.kt", "x.BarTest", "MISSING", "0"]
bb, full, strict, focused = (wf(x) for x in ("batch-boot.yml", "nightly-ci.yml", "strict-quests.yml", "focused-integ.yml"))
CASES = [
    ("pass: clean Quest Helper result", b.qh_problems(GOOD) == []),
    ("fail: Skrach's step numbers", len(b.qh_problems(SKRACH)) == 3),
    ("fail: no result line", b.qh_problems("boom") != []),
    ("fail: a category is missing", b.qh_problems(GOOD.replace("meaning=0 ", "")) != []),
    ("fail: nothing compared", b.qh_problems(GOOD.replace("150", "0")) != []),
    ("fail: too few traces", b.qh_problems(GOOD, 2000) != []),
    ("pass: enough traces", b.qh_problems(GOOD, 2001) == []),
    ("filter: names are fine", b.too_wide("Rfd, *BiohazardPlaythroughTest*,org.x.FooTest") == []),
    ("filter: match-everything pieces are refused", all(b.too_wide(x) for x in (",", " ", "*", "Test", "*PlaythroughTest*", "Rfd,", "*.*Test"))),
    ("tasks: docs or CI change still runs the quests", b.tasks([".github/workflows/x.yml", "README.md"], has) == [":content:quests:integration"]),
    ("tasks: changed modules with tests", b.tasks(["api/player/src/main/A.kt", "content/skills/cooking/build.gradle.kts", "api/none/src/main/B.kt", "content/quests/src/main/C.kt"], has)
     == [":content:quests:integration", ":api:player:integration", ":content:skills:cooking:integration"]),
    ("evidence: a class without a result fails", len(b.evidence_problems([row], {"content/quests"})) == 1),
    ("evidence: sweeps and modules that were not asked to run do not", b.evidence_problems([slow, far], {"content/quests"}) == []),
    ("sweeps: all left out when nothing of theirs changed", b.left_out(["README.md", b.PLAYTHROUGHS + "FooTest.kt"], lambda c: "") == list(b.SLOW)),
    ("sweeps: one whose own file changed runs", "InterruptionTest" not in b.left_out([b.PLAYTHROUGHS + "InterruptionTest.kt"], lambda c: "")),
    ("sweeps: one whose data file changed runs",
     set(b.SLOW) - set(b.left_out(["content/quests/src/integration/resources/menu.txt"], lambda c: '"/menu.txt"' if c == "SharedNpcTalkTest" else "")) == {"SharedNpcTalkTest"}),
    ("evidence: a sweep that had to run but did not fails", len(b.evidence_problems([slow], {"content/quests"}, [])) == 1),
    ("the sweeps exist (a renamed one would run in base unnoticed)",
     all(os.path.exists(os.path.join(HERE, "../../content/quests/src/integration/kotlin/org/rsmod/content/quests/playthrough", c + ".kt")) for c in b.SLOW)),
    ("wiring: batch boot's full and integ wait for base and boot", all({"base", "boot"} <= needs(bb, j) for j in ("full", "integ"))),
    ("wiring: rail-gate reads base", "base" in needs(bb, "rail-gate") and "needs.base.result" in job(bb, "rail-gate")),
    ("wiring: shards, strict and whole-module runs wait for base",
     all("base" in needs(t, j) and "needs.base.result == 'success'" in job(t, j) for t, j in ((full, "shard"), (strict, "strict"), (focused, "focused")))),
    ("wiring: the same Quest Helper categories as the full run", re.search(r"QH_FAIL_ON: (.*)", full).group(1).split() == list(b.QH_ZERO)),
]


def main():
    bad = [n for n, ok in CASES if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"base_checks_test: {len(CASES) - len(bad)}/{len(CASES)} pass")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
