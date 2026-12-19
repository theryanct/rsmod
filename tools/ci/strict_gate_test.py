#!/usr/bin/env python3
"""Fixtures for strict_gate.py (must-pass and must-fail). Runs with plain `python3 -I`, no gradle.

Each gate case is a baseline + a strict report; each check-diff case is an old and a new baseline
committed in a throwaway git repo. Exit 1 if any case gives the wrong verdict.
Prints STRICT-GATE-FIXTURES cases=N ok=K.
"""
import os
import subprocess
import sys
import tempfile

GATE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "strict_gate.py")
HEAD = "quest\ttest\tresult\tfirst_failing_step\tclass\treason\tticks_walked\ttransports\twarns\tms\tsteps_done\tsteps_total"


def rep(*rows):
    """rows: (quest, result, class, done, total)."""
    out = [HEAD]
    for q, res, cls, done, total in rows:
        step = "-" if res == "PASS" else f"step {done + 1} Talk-to someone"
        out.append(f"{q}\tt\t{res}\t{step}\t{cls}\twhy\t10\t0\t0\t1\t{done}\t{total}")
    return "\n".join(out) + "\n"


def base(*rows):
    """rows: (quest, result, floor, total[, class[, dropped]])."""
    return "# header\n" + "".join(
        f"{r[0]}\tt\t{r[1]}\t{r[2]}\t{r[3]}\t{r[4] if len(r) > 4 else '-'}\tTalk-to someone\t{r[5] if len(r) > 5 else ''}\n"
        for r in rows)


def rep_old(*rows):
    """A report from before the steps_done / steps_total columns: rows (quest, result, class)."""
    out = [HEAD.rsplit("\t", 2)[0]]
    for q, res, cls in rows:
        out.append(f"{q}\tt\t{res}\t{'-' if res == 'PASS' else 'step 3 Talk-to someone'}\t{cls}\twhy\t10\t0\t0\t1")
    return "\n".join(out) + "\n"


# Extra checks on a case: (args, must appear in the output, must not appear, must appear in the
# baseline after --raise).
def x(args=(), has=(), lacks=(), kept=()):
    return dict(args=list(args), has=list(has), lacks=list(lacks), kept=list(kept))


A_PASS = ("Alpha", "PASS", 20, 20)
B_FAIL = ("Bravo", "FAIL", 7, 30)

# (name, baseline, report text or None for an empty report dir, expected exit)
GATE_CASES = [
    ("pass: unchanged", base(A_PASS, B_FAIL), rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "NO_ROUTE", 7, 30)), 0),
    ("pass: failing quest got further", base(A_PASS, B_FAIL), rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "OPTIONS", 12, 30)), 0),
    ("pass: failing quest now passes", base(A_PASS, B_FAIL), rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "PASS", "-", 30, 30)), 0),
    ("pass: spec grew, fewer steps left", base(A_PASS, B_FAIL), rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "NO_ROUTE", 9, 31)), 0),
    ("pass: steps removed before the failure (done falls, steps left same)", base(A_PASS, B_FAIL), rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "NO_ROUTE", 5, 28)), 0),
    ("pass: floor not measured yet", base(A_PASS, ("Bravo", "FAIL", "-", "-")), rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "RELOG_LOSS", 3, 30)), 0),
    ("pass: new quest passes", base(A_PASS), rep(("Alpha", "PASS", "-", 20, 20), ("Charlie", "PASS", "-", 5, 5)), 0),
    ("fail: PASS -> FAIL", base(A_PASS, B_FAIL), rep(("Alpha", "FAIL", "NO_ROUTE", 19, 20), ("Bravo", "FAIL", "NO_ROUTE", 7, 30)), 1),
    ("fail: PASS -> FAIL with an unmeasured floor (the 12-11 seed)", base(("Alpha", "PASS", "-", "-"), B_FAIL), rep(("Alpha", "FAIL", "NO_ROUTE", 20, 20), ("Bravo", "FAIL", "NO_ROUTE", 7, 30)), 1),
    ("fail: got less far", base(A_PASS, B_FAIL), rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "OPTIONS", 6, 30)), 1),
    ("pass: spec grew after the failure (same done, more steps left)", base(A_PASS, B_FAIL), rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "NO_ROUTE", 7, 32)), 0),
    ("fail: spec changed, fewer done and more steps left", base(A_PASS, B_FAIL), rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "NO_ROUTE", 6, 32)), 1),
    ("fail: baselined quest missing from the report", base(A_PASS, B_FAIL), rep(("Alpha", "PASS", "-", 20, 20)), 1),
    ("fail: baselined quest ERROR", base(A_PASS, B_FAIL), rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "ERROR", "RUNNER", 0, 0)), 1),
    ("fail: baselined quest ERROR with an unmeasured floor", base(A_PASS, ("Bravo", "FAIL", "-", "-")),
     rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "ERROR", "RUNNER", 3, 30)), 1, x(has=["Bravo: ERROR (RUNNER"])),
    ("fail: baselined quest SKIP", base(A_PASS, B_FAIL), rep(("Alpha", "SKIP", "NO_TEST", 0, 0), ("Bravo", "FAIL", "NO_ROUTE", 7, 30)), 1),
    ("fail: new quest fails, no row", base(A_PASS), rep(("Alpha", "PASS", "-", 20, 20), ("Charlie", "FAIL", "OPTIONS", 2, 5)), 1),
    ("fail: no report rows", base(A_PASS), None, 1),
    ("pass: filtered run (--filter brav) does not expect Alpha", base(A_PASS, B_FAIL), rep(("Bravo", "FAIL", "NO_ROUTE", 7, 30)), 0,
     x(["--filter", "brav"], has=["filter=brav"])),
    ("fail: filtered run still gates the filtered quest", base(A_PASS, B_FAIL), rep(("Bravo", "FAIL", "NO_ROUTE", 5, 30)), 1, x(["--filter", "Bravo"])),
    ("pass: unfiltered run prints an empty filter", base(A_PASS, B_FAIL), rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "NO_ROUTE", 7, 30)), 0,
     x(has=["filter=\n"])),
    ("pass: trimmed end held by steps left: warned, and --raise keeps the old floor", base(A_PASS, ("Bravo", "FAIL", 10, 20)),
     rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "NO_ROUTE", 5, 12)), 0,
     x(has=["::warning::strict_gate: floor held by steps left: Bravo"], kept=["Bravo\tt\tFAIL\t10\t20\t"])),
    ("fail: steps_total 0 (capture failed) against a measured floor", base(A_PASS, ("Bravo", "FAIL", 0, 30)),
     rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "NO_ROUTE", 0, 0)), 1, x(has=["got less far: 0/0"])),
    ("fail: steps_done above steps_total", base(A_PASS, B_FAIL),
     rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "NO_ROUTE", 9, 8)), 1),
    ("fail: report without steps_done against a measured floor", base(A_PASS, B_FAIL),
     rep_old(("Alpha", "PASS", "-"), ("Bravo", "FAIL", "NO_ROUTE")), 1, x(has=["Bravo: got less far: None/None"])),
    ("pass: report without steps_done against unmeasured floors (the seed run)", base(("Alpha", "PASS", "-", "-"), ("Bravo", "FAIL", "-", "-")),
     rep_old(("Alpha", "PASS", "-"), ("Bravo", "FAIL", "NO_ROUTE")), 0),
    ("pass: class swap at a later step is reported, not failed", base(A_PASS, ("Bravo", "FAIL", 7, 30, "NO_ROUTE")),
     rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "NOOP", 9, 30)), 0,
     x(has=["class swap (report only): Bravo: NO_ROUTE"])),
    ("pass: a dropped PASS is counted and listed every run", base(A_PASS, ("Bravo", "FAIL", 7, 30, "NO_ROUTE", "runner-fix")),
     rep(("Alpha", "PASS", "-", 20, 20), ("Bravo", "FAIL", "NO_ROUTE", 7, 30)), 0,
     x(has=["pass_dropped=1", "pass dropped (runner-fix): Bravo: floor 7/30, now FAIL 7/30"])),
    ("fail: a lost shard is one error, not one per quest", base(A_PASS, B_FAIL, ("Charlie", "FAIL", 1, 5)),
     rep(("Alpha", "PASS", "-", 20, 20)), 1,
     x(["--shards", "2"], has=["shard(s) [1] wrote no report", "2 baselined quests unreported"], lacks=["not in the report (crashed"])),
]

# (name, old baseline, new baseline, trailer or "", expected exit)
DIFF_CASES = [
    ("pass: floor rose", base(A_PASS, B_FAIL), base(A_PASS, ("Bravo", "FAIL", 12, 30)), "", 0),
    ("pass: FAIL -> PASS", base(A_PASS, B_FAIL), base(A_PASS, ("Bravo", "PASS", 30, 30)), "", 0),
    ("pass: unmeasured floor measured", base(A_PASS, ("Bravo", "FAIL", "-", "-")), base(A_PASS, ("Bravo", "FAIL", 3, 30)), "", 0),
    ("pass: new PASS row", base(A_PASS), base(A_PASS, ("Charlie", "PASS", 5, 5)), "", 0),
    ("fail: floor fell", base(A_PASS, B_FAIL), base(A_PASS, ("Bravo", "FAIL", 6, 30)), "", 1),
    ("fail: PASS dropped to FAIL", base(A_PASS, B_FAIL), base(("Alpha", "FAIL", 19, 20), B_FAIL), "", 1),
    ("fail: row vanished", base(A_PASS, B_FAIL), base(A_PASS), "", 1),
    ("fail: floor unmeasured again", base(A_PASS, B_FAIL), base(A_PASS, ("Bravo", "FAIL", "-", "-")), "", 1),
    ("fail: new FAIL row", base(A_PASS), base(A_PASS, ("Charlie", "FAIL", 2, 5)), "", 1),
    ("pass: vanished row with a Baseline-Grow trailer", base(A_PASS, B_FAIL), base(A_PASS),
     "Baseline-Grow: floor.tsv: Bravo playthrough deleted with the quest rewrite", 0),
    ("fail: fallen floor with a shorter total, no trailer", base(A_PASS, B_FAIL), base(A_PASS, ("Bravo", "FAIL", 3, 12)), "", 1),
    ("fail: floor to 0 with a shorter total, no trailer", base(A_PASS, B_FAIL), base(A_PASS, ("Bravo", "FAIL", 0, 23)), "", 1),
    ("fail: total inflated (more steps left), no trailer", base(A_PASS, B_FAIL), base(A_PASS, ("Bravo", "FAIL", 7, 500)), "", 1),
    ("pass: floor and total both rose, steps left shrank", base(A_PASS, B_FAIL), base(A_PASS, ("Bravo", "FAIL", 9, 31)), "", 0),
    ("pass: fallen floor with a Baseline-Grow trailer", base(A_PASS, B_FAIL), base(A_PASS, ("Bravo", "FAIL", 3, 12)),
     "Baseline-Grow: floor.tsv: Bravo spec rewritten, steps renumbered", 0),
    ("fail: PASS -> FAIL even with a trailer", base(A_PASS, B_FAIL), base(("Alpha", "FAIL", 19, 20), B_FAIL),
     "Baseline-Grow: floor.tsv: trying to excuse a walking quest that stopped", 1),
    ("fail: PASS row removed even with a trailer (no remove-then-re-add-as-FAIL)", base(A_PASS, B_FAIL), base(B_FAIL),
     "Baseline-Grow: floor.tsv: Alpha removed, to be re-added later as a FAIL row", 1),
    ("pass: PASS -> FAIL with 'Strict-Pass-Drop: Alpha: runner-fix'", base(A_PASS, B_FAIL), base(("Alpha", "FAIL", 19, 20, "NO_ROUTE", "runner-fix"), B_FAIL),
     "Strict-Pass-Drop: Alpha: runner-fix: L02 ladder edges exposed step 19", 0,
     ["pass_excused=1", "pass drop excused: Alpha: runner-fix: PASS -> FAIL, steps 20/20 -> 19/20"]),
    ("pass: PASS row removed with 'Strict-Pass-Drop: Alpha: false-pass'", base(A_PASS, B_FAIL), base(B_FAIL),
     "Strict-Pass-Drop: Alpha: false-pass", 0, ["pass drop excused: Alpha: false-pass: row removed"]),
    ("fail: PASS -> FAIL with a reason outside the set", base(A_PASS, B_FAIL), base(("Alpha", "FAIL", 19, 20, "NO_ROUTE", "flaky"), B_FAIL),
     "Strict-Pass-Drop: Alpha: flaky", 1, ["reason 'flaky' is not one of"]),
    ("fail: PASS -> FAIL, trailer names another quest", base(A_PASS, B_FAIL), base(("Alpha", "FAIL", 19, 20, "NO_ROUTE", "runner-fix"), B_FAIL),
     "Strict-Pass-Drop: Bravo: runner-fix", 1, ["Alpha: PASS -> FAIL without", "Bravo: names no PASS row"]),
    ("fail: PASS -> FAIL, the row's dropped column disagrees with the trailer", base(A_PASS, B_FAIL), base(("Alpha", "FAIL", 19, 20, "NO_ROUTE", "runner-fix"), B_FAIL),
     "Strict-Pass-Drop: Alpha: false-pass", 1, ["dropped column says 'runner-fix'"]),
    ("fail: two quests on one Strict-Pass-Drop line", base(A_PASS, ("Bravo", "PASS", 30, 30)),
     base(("Alpha", "FAIL", 19, 20, "NO_ROUTE", "runner-fix"), ("Bravo", "FAIL", 3, 30, "NO_ROUTE", "runner-fix")),
     "Strict-Pass-Drop: Alpha, Bravo: runner-fix", 1, ["not '<Quest>: <reason>'"]),
    ("fail: PASS -> FAIL without a trailer, even with the dropped column set", base(A_PASS, B_FAIL), base(("Alpha", "FAIL", 19, 20, "NO_ROUTE", "runner-fix"), B_FAIL), "", 1),
]


JUMPS = os.path.join(os.path.dirname(GATE), "strict_jumps.py")


def jump_report(result, seen="-", unseen="-", coverage="whole"):
    """A report row for Alpha with the jump columns: places the test put the player on, and those it never got to."""
    n = 0 if seen == "-" else len(seen.split("|"))
    cls = "-" if result == "PASS" else "UNPROVEN_JUMP"
    return (HEAD + "\tunused_pins\tdraws\tjumps\tcoverage\tjump_places\tjump_places_unseen\n"
            f"Alpha\tt\t{result}\t-\t{cls}\twhy\t10\t0\t0\t1\t20\t20\t0\t-\t{n}\t{coverage}\t{seen}\t{unseen}\n")


OPEN_1 = "Alpha\t3001,3002,0\t-\n"
PROVEN_1 = "Alpha\t3001,3002,0\tWaysTest: into the cave\n"
# (name, strict_jumps.tsv or None, jump_report args, expected exit, must appear in the output)
JUMP_CASES = [
    ("pass: no jump, no list", None, ("PASS",), 0, "STRICT-JUMPS quests=1 open=0 proven=0 part=0 errors=0"),
    ("pass: a listed open place in a quest that fails", OPEN_1, ("FAIL", "3001,3002,0"), 0, "open=1 proven=0"),
    ("pass: a proven place in a quest that passes", PROVEN_1, ("PASS", "3001,3002,0"), 0, "open=0 proven=1"),
    ("pass: a listed place this run didn't use is only printed", OPEN_1, ("PASS",), 0, "wasn't used in this run"),
    ("pass: a part of a quest is shown", None, ("PASS", "-", "-", "part: never checks that the quest is complete"), 0, "covers part: never checks"),
    ("pass: an area as a place", "Alpha\tarea 1..5,2..9\t-\n", ("FAIL", "area 1..5,2..9"), 0, "open=1"),
    ("fail: a place that isn't listed", None, ("FAIL", "3001,3002,0"), 1, "not in tools/ci/strict_jumps.tsv"),
    ("fail: a second place beside a listed one", OPEN_1, ("FAIL", "3001,3002,0|3003,3004,0"), 1, "3003,3004,0"),
    ("fail: PASS with an open place", OPEN_1, ("PASS", "3001,3002,0"), 1, "PASS with 1 unproven place(s)"),
    ("fail: another quest's row doesn't count", "Bravo\t3001,3002,0\t-\n", ("FAIL", "3001,3002,0"), 1, "not in tools/ci/strict_jumps.tsv"),
    ("fail: PASS on a proof whose test is gone", "Alpha\t3001,3002,0\tRenamedTest: into the cave\n", ("PASS", "3001,3002,0"), 1, "0 test files named RenamedTest.kt"),
    ("fail: PASS on a proof whose test is empty", "Alpha\t3001,3002,0\tEmptyTest: into the cave\n", ("PASS", "3001,3002,0"), 1, "EmptyTest.kt has no test class"),
    ("fail: PASS on a proof that names another tile", "Alpha\t3003,3004,0\tWaysTest: into the cave\n", ("PASS", "3003,3004,0"), 1, "WaysTest.kt doesn't name 3003,3004,0"),
    ("pass: an area whose proof names a tile in it", "Alpha\tarea 3000..3005,3000..3005\tWaysTest: into the cave\n", ("PASS", "area 3000..3005,3000..3005"), 0, "proven=1"),
    ("fail: an unreadable row", "Alpha 3001,3002,0 -\n", ("PASS",), 1, "can't read"),
]
NOT_PASSING = base(("Alpha", "FAIL", 20, 20))
# (name, old list or None, new list, strict_gate_baseline.tsv, expected exit, must appear in the output)
JUMP_DIFF_CASES = [
    ("pass: a new list", None, OPEN_1, NOT_PASSING, 0, "old=new list new=1 open=1 errors=0"),
    ("pass: a row goes", OPEN_1, "", NOT_PASSING, 0, "errors=0"),
    ("pass: an open row gets its proof", OPEN_1, PROVEN_1, base(A_PASS), 0, "open=0 errors=0"),
    ("pass: a new row with a proof", "", PROVEN_1, base(A_PASS), 0, "errors=0"),
    ("fail: a new open row", "", OPEN_1, NOT_PASSING, 1, "the list only shrinks"),
    ("fail: a proof taken back", PROVEN_1, OPEN_1, NOT_PASSING, 1, "loses its proof"),
    ("fail: open while the baseline says PASS", None, OPEN_1, base(A_PASS), 1, "PASS in tools/ci/strict_gate_baseline.tsv"),
    ("fail: a proof by a test that doesn't exist", OPEN_1, "Alpha\t3001,3002,0\tNoTest: into the cave\n", NOT_PASSING, 1, "0 test files named NoTest.kt"),
    ("fail: a proof the test doesn't hold", OPEN_1, "Alpha\t3001,3002,0\tWaysTest: over the sea\n", NOT_PASSING, 1, "doesn't hold 'over the sea'"),
    ("fail: a proof by a disabled test", OPEN_1, "Alpha\t3001,3002,0\tOffTest: into the cave\n", NOT_PASSING, 1, "disabled test"),
    ("fail: the same place twice", OPEN_1, OPEN_1 + PROVEN_1, NOT_PASSING, 1, "or twice"),
]


def write_tests(d):
    """A small repository in [d] with the tests the proofs name; returns its tools/ci."""
    ci = os.path.join(d, "tools", "ci")
    tests = os.path.join(d, "content", "quests", "src", "integration", "kotlin")
    os.makedirs(ci)
    os.makedirs(tests)
    way = 'Way("into the cave", at(3001, 3002))\n'
    for name, text in {
        "WaysTest": "class WaysTest {\n    @Test\n    " + way + "}\n",
        "OffTest": "class OffTest {\n    @Disabled\n    @Test\n    " + way + "}\n",
        "EmptyTest": "class EmptyTest {\n    // @Test " + way + "}\n",
    }.items():
        open(os.path.join(tests, name + ".kt"), "w", encoding="utf-8").write(text)
    return ci


def run(args, cwd=None):
    r = subprocess.run([sys.executable, "-I", GATE] + args, capture_output=True, text=True, cwd=cwd)
    return r.returncode, r.stdout + r.stderr


def git(cwd, *args):
    subprocess.run(("git", "-c", "user.name=fixture", "-c", "user.email=fixture@example.invalid",
                    "-c", "commit.gpgsign=false") + args, cwd=cwd, check=True, capture_output=True)


def main():
    ok, total, failures = 0, 0, []
    for name, b, report, want, *more in GATE_CASES:
        opts = more[0] if more else x()
        extra = opts["args"]
        total += 1
        with tempfile.TemporaryDirectory() as d:
            bp = os.path.join(d, "floor.tsv")
            open(bp, "w", encoding="utf-8").write(b)
            rd = os.path.join(d, "report")
            os.makedirs(rd)
            if report is not None:
                open(os.path.join(rd, "strict-quest-report-shard0.tsv"), "w", encoding="utf-8").write(report)
            code, out = run([rd, "--baseline", bp] + extra)
            wrong = [f"missing output '{h}'" for h in opts["has"] if h not in out]
            wrong += [f"unwanted output '{h}'" for h in opts["lacks"] if h in out]
            # --raise must never lower a row: after it, the same report still gates the same way
            # (a red stays red), and a green report leaves a baseline that still passes.
            # (Not for a new FAIL quest: --raise records it, and check-diff then wants a trailer.)
            if code == want and report is not None and not name.startswith("fail: new quest"):
                run([rd, "--baseline", bp, "--raise"] + extra)
                after = open(bp, encoding="utf-8").read()
                wrong += [f"baseline after --raise lacks '{k}'" for k in opts["kept"] if k not in after]
                code2, out2 = run([rd, "--baseline", bp] + extra)
                if code2 != want:
                    code, out = code2, "after --raise: " + out2
        if code == want and not wrong:
            ok += 1
        else:
            failures.append(f"gate '{name}': exit {code}, wanted {want}; {'; '.join(wrong)}\n{out}")
    for name, old, new, trailer, want, *more in DIFF_CASES:
        has = more[0] if more else []
        total += 1
        with tempfile.TemporaryDirectory() as d:
            git(d, "init", "-q", "-b", "main")
            bp = os.path.join(d, "floor.tsv")
            open(bp, "w", encoding="utf-8").write(old)
            git(d, "add", "floor.tsv")
            git(d, "commit", "-q", "-m", "old")
            git(d, "branch", "base")
            open(bp, "w", encoding="utf-8").write(new)
            git(d, "add", "floor.tsv")
            git(d, "commit", "-q", "--allow-empty", "-m", "new\n\n" + trailer if trailer else "new")
            code, out = run(["--check-diff", "base", "--baseline", bp], cwd=d)
        wrong = [f"missing output '{h}'" for h in has if h not in out]
        if code == want and not wrong:
            ok += 1
        else:
            failures.append(f"check-diff '{name}': exit {code}, wanted {want}; {'; '.join(wrong)}\n{out}")
    # --raise --drop: the only way --raise writes a PASS row as FAIL, and the reason lands in the row.
    for name, args, want_row in [
        ("raise --drop Alpha=runner-fix records the reason", ["--drop", "Alpha=runner-fix"], "Alpha\tt\tFAIL\t19\t20\tNO_ROUTE\tTalk-to someone\trunner-fix"),
        ("raise without --drop keeps the PASS row", [], "Alpha\tt\tPASS\t20\t20\t"),
        ("raise --filter Bravo leaves Alpha's row alone", ["--filter", "Bravo"], "Alpha\tt\tPASS\t20\t20\t"),
    ]:
        total += 1
        with tempfile.TemporaryDirectory() as d:
            bp = os.path.join(d, "floor.tsv")
            open(bp, "w", encoding="utf-8").write(base(A_PASS, B_FAIL))
            rd = os.path.join(d, "report")
            os.makedirs(rd)
            open(os.path.join(rd, "strict-quest-report-shard0.tsv"), "w", encoding="utf-8").write(
                rep(("Alpha", "FAIL", "NO_ROUTE", 19, 20), ("Bravo", "FAIL", "NO_ROUTE", 7, 30)))
            code, out = run([rd, "--baseline", bp, "--raise"] + args)
            after = open(bp, encoding="utf-8").read()
        if code == 0 and want_row in after:
            ok += 1
        else:
            failures.append(f"raise '{name}': exit {code}; baseline lacks {want_row!r}\n{after}\n{out}")
    code, out = run(["x", "--drop", "Alpha=flaky", "--raise"])
    total += 1
    if code == 2:
        ok += 1
    else:
        failures.append(f"raise '--drop with a bad reason must exit 2': exit {code}\n{out}")
    for name, jumps, report, want, has in JUMP_CASES:
        total += 1
        with tempfile.TemporaryDirectory() as d:
            ci = write_tests(d)
            bp = os.path.join(ci, "floor.tsv")
            open(bp, "w", encoding="utf-8").write(base(("Alpha", report[0], 20, 20)))
            if jumps is not None:
                open(os.path.join(ci, "strict_jumps.tsv"), "w", encoding="utf-8").write(jumps)
            rd = os.path.join(d, "report")
            os.makedirs(rd)
            open(os.path.join(rd, "strict-quest-report-shard0.tsv"), "w", encoding="utf-8").write(jump_report(*report))
            code, out = run([rd, "--baseline", bp])
        if code == want and has in out:
            ok += 1
        else:
            failures.append(f"jumps '{name}': exit {code}, wanted {want}, and '{has}' in\n{out}")
    for name, old, new, baseline, want, has in JUMP_DIFF_CASES:
        total += 1
        with tempfile.TemporaryDirectory() as d:
            ci = write_tests(d)
            open(os.path.join(ci, "strict_gate_baseline.tsv"), "w", encoding="utf-8").write(baseline)
            git(d, "init", "-q", "-b", "main")
            if old is not None:
                open(os.path.join(ci, "strict_jumps.tsv"), "w", encoding="utf-8").write(old)
            git(d, "add", ".")
            git(d, "commit", "-q", "-m", "old")
            git(d, "branch", "base")
            open(os.path.join(ci, "strict_jumps.tsv"), "w", encoding="utf-8").write(new)
            git(d, "add", ".")
            git(d, "commit", "-q", "--allow-empty", "-m", "new")
            r = subprocess.run([sys.executable, "-I", JUMPS, "--check-diff", "base"], capture_output=True, text=True, cwd=d)
            out = r.stdout + r.stderr
        if r.returncode == want and has in out:
            ok += 1
        else:
            failures.append(f"jumps check-diff '{name}': exit {r.returncode}, wanted {want}, and '{has}' in\n{out}")
    for f in failures:
        print(f"::error::strict_gate fixture: {f}")
    print(f"STRICT-GATE-FIXTURES cases={total} ok={ok}")
    return 0 if ok == total else 1


if __name__ == "__main__":
    sys.exit(main())
