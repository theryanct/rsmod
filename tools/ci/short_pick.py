#!/usr/bin/env python3
"""A short release's own focused run must run exactly what affected_tests.py picks for it (2026-12-20: content-a3's
focused run ran 8 chosen classes of a 61-class pick, and only the merge check noticed).

    short_pick.py inputs <base>               the focused-integ.yml inputs (and dispatch line) that run the pick
    short_pick.py covered <base> <xml dir>... does JUnit XML from the release commit's focused runs hold the whole pick,
                                              every class run and none red? Exit 1 with the missing ones otherwise.

Run in a checkout of the release commit. Prints SHORT-PICK lines; writes only affected_tests.py's own list.
"""
import glob
import os
import subprocess
import sys
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import affected_tests as at  # noqa: E402
import verify_logic as vl  # noqa: E402


def parse(text):
    """affected_tests.py's list -> {gradle task: [fully qualified test classes]}, in its order."""
    pick = {}
    for line in text.splitlines():
        words = line.split()
        if not words:
            continue
        pick.setdefault(words[0], []).extend(words[k + 1] for k, w in enumerate(words[:-1]) if w == "--tests")
    return pick


def inputs(pick):
    """-> (module input, tests input) for focused-integ.yml. Every pattern goes to every module there, and each must
    match a test somewhere: fully qualified names match only their own class."""
    tests = [c for cs in pick.values() for c in cs]
    return " ".join(pick), ",".join(dict.fromkeys(tests))


def dispatch_line(pick, ref="<release branch>"):
    module, tests = inputs(pick)
    return f"gh workflow run focused-integ.yml -R theryanct/rsmod --ref {ref} -f module='{module}' -f tests='{tests}'"


def counts_of(dirs):
    """{simple class name: (tests that ran, failures+errors)} over every TEST-*.xml under these folders."""
    counts = {}
    for d in dirs:
        for p in glob.glob(os.path.join(d, "**", "TEST-*.xml"), recursive=True):
            try:
                s = ET.parse(p).getroot()
            except ET.ParseError:
                continue
            c = s.get("name", "").split(".")[-1]
            t, r = counts.get(c, (0, 0))
            counts[c] = (t + int(s.get("tests", 0)) - int(s.get("skipped", 0)), r + int(s.get("failures", 0)) + int(s.get("errors", 0)))
    return counts


def missing(pick, counts):
    """The picked classes that did not run, or ran red: the merge check's own rule (verify_logic.junit)."""
    classes = sorted({c.split(".")[-1] for cs in pick.values() for c in cs})
    ok, _, detail = vl.junit(classes, counts, "focused")
    return [] if ok else [c for c in classes if f"'{c}'" in detail.split("not run/red:", 1)[-1]]


def pick_of(base):
    """Run affected_tests.py against base -> (mode, pick)."""
    if os.path.exists(at.OUT):
        os.remove(at.OUT)
    r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "affected_tests.py"), base], capture_output=True, text=True,
                       env=dict(os.environ, PYTHONIOENCODING="utf-8"))
    first = (r.stdout.splitlines() or [""])[0]
    mode = first.split()[0].split("=")[-1] if first.startswith("mode=") else "unknown"
    if r.returncode != 0:
        mode = "unknown"
    text = open(at.OUT, encoding="utf-8").read() if mode == "affected" and os.path.exists(at.OUT) else ""
    return mode, parse(text)


def main(argv):
    if len(argv) < 2 or argv[0] not in ("inputs", "covered"):
        print(__doc__)
        return 2
    mode, pick = pick_of(argv[1])
    if mode != "affected":
        print(f"SHORT-PICK mode={mode}: " + ("nothing in game to run" if mode == "none" else "no short release (the whole suite runs)"))
        return 0 if mode == "none" else 1
    n = sum(len(v) for v in pick.values())
    if argv[0] == "inputs":
        module, tests = inputs(pick)
        print(f"SHORT-PICK {n} classes in {len(pick)} modules")
        print(f"module: {module}")
        print(f"tests: {tests}")
        print(f"dispatch: {dispatch_line(pick)}")
        return 0
    lost = missing(pick, counts_of(argv[2:]))
    if lost:
        print(f"SHORT-PICK not covered: {len(lost)} of {n} picked classes did not run, or ran red, in the focused runs: {lost}")
        print(f"dispatch: {dispatch_line(pick)}")
        return 1
    print(f"SHORT-PICK covered: all {n} picked classes ran green in the focused runs")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
