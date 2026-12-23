#!/usr/bin/env python3
"""Cases for release_count.py, no network: python3 -I tools/ci/release_count_test.py"""
import copy
import json
import os
import subprocess
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import release_count as rc  # noqa: E402

bad = []
cases = []
SHA, TREE = "a" * 40, "b" * 40


def want(name, cond):
    print(("ok   " if cond else "FAIL ") + name)
    cases.append(name)
    if not cond:
        bad.append(name)


def suite(name, tests=3, skipped=0, failures=0, errors=0, ts="t1"):
    return {"name": "org.rsmod." + name, "tests": tests, "skipped": skipped, "failures": failures, "errors": errors,
            "timestamp": ts}


GOOD = {
    "sha": SHA, "tree": TREE,
    "selection": ["ATest", "BTest", "StrictQuestReportTest"],
    "exceptions": {"StrictQuestReportTest": "switched off in focused runs"},
    "focused": [{"run": 1, "conclusion": "success", "tree": TREE, "suites": [suite("ATest"), suite("BTest")]}],
    "strict": [{"run": 2, "conclusion": "success", "tree": TREE,
                "jobs": [{"name": "strict (0)", "conclusion": "success"}, {"name": "strict (1)", "conclusion": "success"}]}],
    "boot": {"run": 3, "conclusion": "success", "tree": TREE,
             "lines": ["BOOT OK after 27s: Loaded 714 scripts", "BOOT-STATIC steps=53 ran=53 red=0",
                       "BASE-EVIDENCE unit testcases=1805",
                       "op_coverage: 5175 gaps in area A (types 3599, instances 28364); allow 53, baseline 5122, NEW 0; stale",
                       "SHORT-RELEASE yes",
                       "RAIL-GATE scope=success code=true boot=success mode=short base=success full=skipped ref=refs/heads/integ/x"]},
    "ticket": [{"check": "op_new", "ok": True, "sha": SHA, "line": "no new menu option"},
               {"check": "content_steps", "ok": True, "sha": SHA, "line": "fine"}],
    "short": True,
    "limits": {"min_units": 1805, "boot_max_s": 120},
}


def with_(change):
    ev = copy.deepcopy(GOOD)
    change(ev)
    return rc.count(ev)


ok, line, probs = rc.count(copy.deepcopy(GOOD))
want("pass: a full good release counts ok", ok and probs == [])
want("pass: the verdict line names classes, tests, strict, boot, static, units",
     line.startswith("RELEASE-COUNT ok ") and "classes=2/3" in line and "tests=6" in line and "strict=2/2" in line
     and "boot=27s" in line and "static=53/53" in line and "units=1805" in line)


def must_fail(name, change, needle):
    ok, line, probs = with_(change)
    want(f"must fail: {name}", not ok and line.startswith("RELEASE-COUNT red ") and any(needle in x for x in probs))


must_fail("a selected class never ran", lambda e: e["focused"][0]["suites"].pop(), "never ran: ['BTest']")
must_fail("a class ran no test", lambda e: e["focused"][0]["suites"].__setitem__(1, suite("BTest", tests=2, skipped=2)),
          "ran no test: ['BTest']")
must_fail("a red class", lambda e: e["focused"][0]["suites"].__setitem__(0, suite("ATest", failures=1)), "red: ['ATest']")
must_fail("an exception never covers a red class",
          lambda e: e["focused"][0]["suites"].append(suite("StrictQuestReportTest", errors=1)), "red: ['StrictQuestReportTest']")
must_fail("an exception without a reason", lambda e: e["exceptions"].__setitem__("BTest", " "), "without a reason")
must_fail("the focused run on another tree", lambda e: e["focused"][0].__setitem__("tree", "c" * 40), "is not the release's")
must_fail("a focused run whose tree can't be read", lambda e: e["focused"][0].__setitem__("tree", None), "can't be read")
must_fail("a focused run not green", lambda e: e["focused"][0].__setitem__("conclusion", "failure"), "conclusion failure")
must_fail("no focused run", lambda e: e.__setitem__("focused", []), "focused: no run")
must_fail("an empty selection", lambda e: e.__setitem__("selection", []), "selection is empty")
must_fail("a strict job red", lambda e: e["strict"][0]["jobs"][1].__setitem__("conclusion", "failure"), "jobs not green")
must_fail("no strict run", lambda e: e.__setitem__("strict", []), "strict: no run")
must_fail("boot red", lambda e: e["boot"].__setitem__("conclusion", "failure"), "boot 3: conclusion failure")
must_fail("no BOOT OK line", lambda e: e["boot"]["lines"].pop(0), "no 'BOOT OK after' line")
must_fail("boot slower than the limit", lambda e: e["boot"]["lines"].__setitem__(0, "BOOT OK after 400s"), "more than 120s")
must_fail("a static step red", lambda e: e["boot"]["lines"].__setitem__(1, "BOOT-STATIC steps=53 ran=53 red=1"), "1 red")
must_fail("a static step not run", lambda e: e["boot"]["lines"].__setitem__(1, "BOOT-STATIC steps=53 ran=52 red=0"),
          "52 of 53 ran")
must_fail("fewer unit testcases", lambda e: e["boot"]["lines"].__setitem__(2, "BASE-EVIDENCE unit testcases=12"), "fewer than 1805")
must_fail("no op_coverage line", lambda e: e["boot"]["lines"].pop(3), "no 'op_coverage: ... NEW n' line")
must_fail("new op gaps", lambda e: e["boot"]["lines"].__setitem__(3, "op_coverage: 5177 gaps in area A; baseline 5122, NEW 2;"),
          "NEW 2, not 0")
must_fail("a release run without units", lambda e: e["boot"]["lines"].pop(2), "no 'BASE-EVIDENCE testcases=' line")
must_fail("anything the collector could not find", lambda e: e.__setitem__("collect_problems", ["no strict run on the tree"]),
          "collect: no strict run")
must_fail("short release without SHORT-RELEASE yes", lambda e: e["boot"]["lines"].__setitem__(4, "SHORT-RELEASE no"),
          "SHORT-RELEASE no")
must_fail("BUILD FAILED in the log", lambda e: e["boot"]["lines"].append("BUILD FAILED in 1m"), "BUILD FAILED")
must_fail("op_new red", lambda e: e["ticket"][0].update(ok=False, line="2 new menu option(s)"), "op_new red")
must_fail("a ticket record for another sha", lambda e: e["ticket"][1].__setitem__("sha", "d" * 40), "content_steps record is for")
must_fail("no ticket record", lambda e: e.__setitem__("ticket", []), "no op_new record")
must_fail("no release tree", lambda e: e.__setitem__("tree", ""), "tree is not given")

ok, line, probs = with_(lambda e: (e["focused"][0]["suites"].pop(), e["boot"]["lines"].pop(0)))
want("all problems are listed, not only the first", not ok and len(probs) >= 2 and "problems=" in line)

ok, _, _ = with_(lambda e: e.__setitem__("short", False) or e["boot"]["lines"].pop(4))
want("pass: a release that is not short needs no SHORT-RELEASE line", ok)


def main_run(e):
    e["short"] = False
    e["boot"]["lines"] = [x for x in e["boot"]["lines"] if not x.startswith(("BASE-EVIDENCE", "SHORT-RELEASE"))]
    e["boot"]["lines"][-1] = "RAIL-GATE scope=success code=true boot=success mode=main base=skipped full=skipped ref=refs/heads/main"


ok, line, _ = with_(main_run)
want("pass: main's own Batch boot (mode main, no base job) needs no unit line", ok and "mode=main" in line)


def split(e):
    a, b = e["focused"][0]["suites"]
    e["focused"] = [{"run": 1, "conclusion": "success", "tree": TREE, "suites": [a]},
                    {"run": 4, "conclusion": "success", "tree": TREE, "suites": [b]}]


ok, line, _ = with_(split)
want("pass: a focused run split on two machines counts as one selection", ok and "classes=2/3" in line)
ok, line, _ = with_(lambda e: e["focused"][0]["suites"].append(suite("ATest")))
want("pass: the same suite in two artifacts of one run counts once", ok and "tests=6" in line)

with tempfile.TemporaryDirectory() as d:
    f = os.path.join(d, "ev.json")
    json.dump(GOOD, open(f, "w", encoding="utf-8"))
    r = subprocess.run([sys.executable, "-I", os.path.join(os.path.dirname(os.path.abspath(__file__)), "release_count.py"), f],
                       capture_output=True, text=True)
    want("cli: exit 0 and one verdict line on a good release", r.returncode == 0 and r.stdout.startswith("RELEASE-COUNT ok "))
    ev = copy.deepcopy(GOOD)
    ev["focused"] = []
    json.dump(ev, open(f, "w", encoding="utf-8"))
    r = subprocess.run([sys.executable, "-I", os.path.join(os.path.dirname(os.path.abspath(__file__)), "release_count.py"), f],
                       capture_output=True, text=True)
    want("cli: exit 1 with every problem listed", r.returncode == 1 and "  - focused: no run" in r.stdout)

print(f"RELEASE-COUNT-FIXTURES cases={len(cases)} passed={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
