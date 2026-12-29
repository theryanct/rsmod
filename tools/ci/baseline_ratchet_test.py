#!/usr/bin/env python3
"""Fixtures for baseline_ratchet.py's re-stamp rule (stage_invisible_baseline.tsv only).

Each case builds a throwaway git repo: a base commit with the baselines and a stub
tools/ci/stage_invisible.py (its --notes-only exit is set per case), then a head commit with the
case's rows and commit message, and runs the real baseline_ratchet.py there.
Prints BASELINE-RATCHET-FIXTURES cases=N ok=M; exit 1 on any miss.
"""
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
RATCHET = os.path.join(HERE, "baseline_ratchet.py")
SI = "tools/quest-check/stage_invisible_baseline.tsv"
OTHER = "tools/quest-check/op_coverage_baseline.tsv"
A = "Cold War\t10\t1,1,0\tnearest=x\tQH-MISMATCH y qh/ColdWar.java:2 files=aaaaaaaaaaaa"
A2 = "Cold War\t10\t1,1,0\tnearest=x\tQH-MISMATCH y qh/ColdWar.java:2 files=bbbbbbbbbbbb"
A3 = "Cold War\t10\t1,1,0\tnearest=x\tQH-MISMATCH y qh/ColdWar.java:2 files=cccccccccccc"
A_BODY = "Cold War\t10\t1,1,0\tnearest=x\tQH-MISMATCH z qh/ColdWar.java:3 files=bbbbbbbbbbbb"
A_NEAR = "Cold War\t10\t1,1,0\tnearest=y\tQH-MISMATCH y qh/ColdWar.java:2 files=bbbbbbbbbbbb"
B = "Imp Catcher\t2\t3,3,0\tnearest=w"
NEW = "Dragon Slayer\t5\t9,9,0\tnearest=v"
RESTAMP = "Note-Restamp: Cold War: re-read ColdWar.java, the mismatch still holds"
GROW = "Baseline-Grow: tools/quest-check/stage_invisible_baseline.tsv: new invisible stage, see review"


def g(repo, *args):
    return subprocess.run(("git", "-C", repo) + args, capture_output=True, text=True, check=True).stdout


def put(repo, rel, text):
    p = os.path.join(repo, rel)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


def run(head_rows, msg="head", notes_rc=0, base_rows=(A, B), path=SI):
    t = tempfile.mkdtemp(prefix="ratchet-fx-")
    try:
        g(t, "init", "-q", "-b", "base")
        g(t, "config", "user.email", "fx@example.invalid")
        g(t, "config", "user.name", "fx")
        g(t, "config", "core.autocrlf", "false")
        put(t, path, "# header\n" + "".join(r + "\n" for r in base_rows))
        put(t, "tools/ci/stage_invisible.py",
            "import sys\nprint('NOTES-ONLY stub')\nsys.exit(int(open('notes_rc').read()))\n")
        put(t, "notes_rc", str(notes_rc))
        g(t, "add", "-A")
        g(t, "commit", "-q", "-m", "base")
        g(t, "checkout", "-q", "-b", "head")
        put(t, path, "# header\n" + "".join(r + "\n" for r in head_rows))
        g(t, "add", "-A")
        g(t, "commit", "-q", "-m", msg)
        r = subprocess.run((sys.executable, "-I", RATCHET, "base"), cwd=t, capture_output=True, text=True)
        return r.returncode, r.stdout + r.stderr
    finally:
        shutil.rmtree(t, ignore_errors=True)


def msg(*trailers):
    return "head\n\n" + "\n".join(trailers)


CASES = [
    ("pass: re-stamp with Note-Restamp and --notes-only green",
     lambda: run((A2, B), msg(RESTAMP)), 0, ["restamped=1", "added=0"]),
    ("fail: re-stamp with no Note-Restamp trailer",
     lambda: run((A2, B), "head"), 1, ["no `Note-Restamp: Cold War"]),
    ("fail: Note-Restamp naming a different quest",
     lambda: run((A2, B), msg("Note-Restamp: Imp Catcher: re-read it, the note still holds")), 1,
     ["no `Note-Restamp: Cold War"]),
    ("fail: Note-Restamp reason under 10 chars",
     lambda: run((A2, B), msg("Note-Restamp: Cold War: ok")), 1, ["no `Note-Restamp: Cold War"]),
    ("fail: re-stamp whose --notes-only fails (no trailer excuses it)",
     lambda: run((A2, B), msg(RESTAMP, GROW), notes_rc=1), 1, ["fails stage_invisible.py --notes-only"]),
    ("fail: a real new row without Baseline-Grow", lambda: run((A, B, NEW), "head"), 1, ["+1 row(s)"]),
    ("pass: Baseline-Grow still excuses a real new row", lambda: run((A, B, NEW), msg(GROW)), 0,
     ["added=1", "restamped=0"]),
    ("fail: re-stamp that also changes the note body",
     lambda: run((A_BODY, B), msg(RESTAMP)), 1, ["+1 row(s)", "restamped=0"]),
    ("fail: re-stamp that also changes nearest=",
     lambda: run((A_NEAR, B), msg(RESTAMP)), 1, ["+1 row(s)", "restamped=0"]),
    ("fail: one removed row pairs once (two re-stamped copies = one growth)",
     lambda: run((A2, A3, B), msg(RESTAMP)), 1, ["restamped=1", "+1 row(s)"]),
    ("fail: a stamp dropped is not a re-stamp",
     lambda: run(("Cold War\t10\t1,1,0\tnearest=x\tQH-MISMATCH y qh/ColdWar.java:2", B), msg(RESTAMP)), 1,
     ["+1 row(s)"]),
    ("fail: a stamp-only twin of a row HEAD still keeps is growth (r1 #1)",
     lambda: run((A, A2, B), msg(RESTAMP)), 1, ["+1 row(s)", "restamped=0"]),
    ("fail: a stamped note column added to an unnoted row is growth (r1 #2)",
     lambda: run((A, B + "\tfiles=cccccccccccc"), msg("Note-Restamp: Imp Catcher: re-read it, the note holds")), 1,
     ["+1 row(s)", "restamped=0"]),
    ("fail: a stamp glued onto nearest= is growth (r1 #3)",
     lambda: run((A, B + " files=cccccccccccc"), msg("Note-Restamp: Imp Catcher: re-read it, the note holds")), 1,
     ["+1 row(s)", "restamped=0"]),
    ("fail: a Note-Restamp reason on the next line does not count (r1 #4)",
     lambda: run((A2, B), "head\n\nNote-Restamp: Cold War:\nsome other body line here"), 1,
     ["no `Note-Restamp: Cold War"]),
    # #310: rows count as a multiset, and a Baseline-Grow reason must be on the trailer's own line.
    ("fail: a byte-identical second copy of a row is growth",
     lambda: run((A, B, B), "head", path=OTHER), 1, ["op_coverage_baseline.tsv: +1 row(s)"]),
    ("fail: a Baseline-Grow reason on the next line does not count",
     lambda: run((A, B, NEW), "head\n\nBaseline-Grow: tools/quest-check/stage_invisible_baseline.tsv:\nsome other body line here"), 1,
     ["+1 row(s)"]),
    ("fail: hash-only change in another baseline is growth",
     lambda: run((A2, B), msg(RESTAMP), path=OTHER), 1, ["op_coverage_baseline.tsv: +1 row(s)", "restamped=0"]),
]


def main():
    ok = 0
    for name, fn, want_rc, needles in CASES:
        rc, out = fn()
        good = rc == want_rc and all(n in out for n in needles)
        ok += good
        print(f"{'ok  ' if good else 'MISS'} {name}" + ("" if good else f"\n     rc={rc}\n     " + out.replace("\n", "\n     ")))
    print(f"BASELINE-RATCHET-FIXTURES cases={len(CASES)} ok={ok}")
    return 0 if ok == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
