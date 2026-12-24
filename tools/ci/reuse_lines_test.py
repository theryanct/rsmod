#!/usr/bin/env python3
"""Fixtures for tools/ci/reuse_lines.py: every refusal (must-fail) and the passes. Prints REUSE-LINES-FIXTURES cases=N
ok=K; exit 1 when any case decides wrongly."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import reuse_lines as rl  # noqa: E402

T, S = "a" * 40, "b" * 40  # this run's tree; the source run's head sha
LINE = {"STATIC": f"REUSED-STATIC run=11 job=111 sha={S} tree={T} source=focused-integ.yml:static",
        "BOOTSTATIC": f"REUSED-BOOTSTATIC run=11 job=112 sha={S} tree={T} source=focused-integ.yml:boot-static",
        "UNIT": f"REUSED-UNIT run=13 job=131 sha={S} tree={T} source=batch-boot.yml:base / unit"}
SKIPPED = [("scope", "success"), ("reused", "success"), ("base / static", "skipped"), ("boot-static", "skipped"),
           ("base / unit", "skipped"), ("boot", "success")]
RAN = [("base / static", "success"), ("boot-static", "success"), ("base / unit", "success"), ("boot", "success")]
RUNS = {11: {"status": "completed", "conclusion": "success", "path": ".github/workflows/focused-integ.yml",
             "head_sha": S, "tree": T, "event": "workflow_dispatch"},
        12: {"status": "completed", "conclusion": "success", "path": ".github/workflows/core-ci.yml", "head_sha": S, "tree": T,
             "event": "push"},
        13: {"status": "completed", "conclusion": "success", "path": ".github/workflows/batch-boot.yml", "head_sha": S, "tree": T,
             "event": "push"}}
STAMP = "2026-12-24T01:00:00.1234567Z "
UNITS = STAMP + "BASE-EVIDENCE unit testcases=4810"
STATIC_OK = STAMP + "FOCUSED-BOOT-STATIC 41/41 green"
ECHO = STAMP + '\x1b[36;1mecho "BASE-EVIDENCE unit testcases=$cases"\x1b[0m'
LOGS = {111: STAMP + "static checks ok", 112: STATIC_OK, 121: UNITS, 131: f"{ECHO}\n{UNITS}", 132: "", 133: STATIC_OK}
JOBS = {111: {"run_id": 11, "name": "static", "status": "completed", "conclusion": "success"},
        112: {"run_id": 11, "name": "boot-static", "status": "completed", "conclusion": "success"},
        121: {"run_id": 12, "name": "build", "status": "completed", "conclusion": "success"},
        131: {"run_id": 13, "name": "base / unit", "status": "completed", "conclusion": "success"},
        132: {"run_id": 13, "name": "base / static", "status": "completed", "conclusion": "success"},
        133: {"run_id": 13, "name": "boot-static", "status": "completed", "conclusion": "success"}}


def look(runs=None, jobs=None, logs=None):
    runs, jobs, logs = runs or RUNS, jobs or JOBS, LOGS if logs is None else logs
    return lambda r, j: {"run": runs[r], "job": jobs[j], "log": logs.get(j)} if r in runs and j in jobs else None


def unit_log(text):  # only the UNIT twin's log differs, so only the S1 rule can refuse
    return look(logs=dict(LOGS) | {131: text})


def static_log(text):
    return look(logs=dict(LOGS) | {112: text})


def go(lines=None, jobs=None, tree=T, real=False, lookup=None, job="reused"):
    log = [("scope", "SCOPE code=true")] + [x if isinstance(x, tuple) else (job, x) for x in (LINE.values() if lines is None else lines)]
    return rl.check(log, SKIPPED if jobs is None else jobs, tree, real, lookup or look())


def ok(*a, **k):
    return go(*a, **k)[0]


def bad(*a, **k):
    r = go(*a, **k)
    return (not r[0]) and bool(r[1])


def L(kind, **sub):
    x = LINE[kind]
    for k, v in sub.items():
        x = x.replace(k, v)
    return x


OTHER = dict(LINE)
with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "fixtures", "reuse_proof_lines.txt"), encoding="utf-8") as _f:
    REAL = [tuple(x.rstrip("\n").split("\t", 4)) for x in _f if x.strip() and not x.startswith("#")]
CASES = [
    ("all three checks reused from green twins on this tree: pass, three twins", (ok(), sorted(go()[2])),
     (True, ["BOOTSTATIC", "STATIC", "UNIT"])),
    ("nothing skipped and no line: pass; REUSE-TWIN none lines are information", ok([f"REUSE-TWIN {k} none: changed" for k in rl.KINDS], RAN), True),
    ("UNIT from batch-boot.yml:base / unit (a source with spaces) passes",
     ok([LINE["STATIC"], LINE["BOOTSTATIC"], f"REUSED-UNIT run=13 job=131 sha={S} tree={T} source=batch-boot.yml:base / unit"]), True),
    ("the same line twice counts once", ok(list(LINE.values()) + [LINE["UNIT"]]), True),
    ("as_success: a proved skip reads as success, nothing else changes",
     rl.as_success(SKIPPED, go()[2]), [(n, "success" if c == "skipped" else c) for n, c in SKIPPED]),
    # 1. the echo line / malformed
    ("must-fail 1: the echo line run=$RUN (nothing skipped, so only this rule refuses)", bad([L("STATIC", **{"run=11": "run=$RUN"})], RAN), True),
    ("must-fail 1: a non-digit job id, a short sha, an upper-case tree",
     [bad([L("STATIC", **{"job=111": "job=1x1"}), LINE["BOOTSTATIC"], LINE["UNIT"]]),
      bad([L("STATIC", **{S: S[:39]}), LINE["BOOTSTATIC"], LINE["UNIT"]]),
      bad([L("STATIC", **{T: T.upper()}), LINE["BOOTSTATIC"], LINE["UNIT"]])], [True] * 3),
    # 2. another job
    ("must-fail 2: a REUSED line from job boot (nothing skipped, so only this rule refuses)", bad([LINE["UNIT"]], RAN, job="boot"), True),
    ("must-fail 2: the right three from reused, plus a copy of one from job boot", bad(list(LINE.values()) + [("boot", LINE["UNIT"])]), True),
    # 3. two runs for one kind
    ("must-fail 3: two REUSED-STATIC lines naming different runs",
     bad(list(LINE.values()) + [f"REUSED-STATIC run=13 job=132 sha={S} tree={T} source=batch-boot.yml:base / static"]), True),
    ("the second STATIC twin alone is good (so must-fail 3 refuses only the two runs)",
     ok([f"REUSED-STATIC run=13 job=132 sha={S} tree={T} source=batch-boot.yml:base / static", LINE["BOOTSTATIC"], LINE["UNIT"]]), True),
    # 4. a source outside the list
    ("must-fail 4: BOOTSTATIC from batch-boot.yml, STATIC from core-ci.yml:build, UNIT from focused-integ.yml:static",
     [bad([LINE["STATIC"], L("BOOTSTATIC", **{"focused-integ.yml:boot-static": "batch-boot.yml:boot-static", "run=11 job=112": "run=13 job=133"}), LINE["UNIT"]]),
      bad([L("STATIC", **{"focused-integ.yml:static": "core-ci.yml:build", "run=11 job=111": "run=12 job=121"}), LINE["BOOTSTATIC"], LINE["UNIT"]]),
      bad([LINE["STATIC"], LINE["BOOTSTATIC"], L("UNIT", **{"batch-boot.yml:base / unit": "focused-integ.yml:static", "run=13 job=131": "run=11 job=111"})])], [True] * 3),
    ("must-fail 4 (12-24): core-ci.yml:build is no UNIT source, even green with its count in the log",
     bad([LINE["STATIC"], LINE["BOOTSTATIC"], f"REUSED-UNIT run=12 job=121 sha={S} tree={T} source=core-ci.yml:build"]), True),
    # 5. not this run's tree
    ("must-fail 5: the line's tree is not this run's own tree", bad(tree="c" * 40), True),
    # 6. the source now
    ("must-fail 6: the source run red, still going, of another workflow, another sha, another tree",
     [bad(lookup=look(runs=dict(RUNS) | {11: dict(RUNS[11], conclusion="failure")})),
      bad(lookup=look(runs=dict(RUNS) | {11: dict(RUNS[11], status="in_progress", conclusion=None)})),
      bad(lookup=look(runs=dict(RUNS) | {11: dict(RUNS[11], path=".github/workflows/batch-boot.yml")})),
      bad(lookup=look(runs=dict(RUNS) | {13: dict(RUNS[13], head_sha="d" * 40)})),
      bad(lookup=look(runs=dict(RUNS) | {13: dict(RUNS[13], tree="d" * 40)}))], [True] * 5),
    ("must-fail 6: the source job red, of another run, another name; a twin that can't be read or raises",
     [bad(lookup=look(jobs=dict(JOBS) | {111: dict(JOBS[111], conclusion="failure")})),
      bad(lookup=look(jobs=dict(JOBS) | {131: dict(JOBS[131], run_id=12)})),
      bad(lookup=look(jobs=dict(JOBS) | {112: dict(JOBS[112], name="static")})),
      bad(lookup=lambda r, j: None), bad(lookup=lambda r, j: 1 / 0)], [True] * 5),
    # 7. skipped with no line
    ("must-fail 7: base/static, boot-static or base/unit skipped with no line (each alone)",
     [bad([v for k, v in LINE.items() if k != gone]) for gone in ("STATIC", "BOOTSTATIC", "UNIT")], [True] * 3),
    ("must-fail 7: skipped with only a REUSE-TWIN none line", bad([LINE["STATIC"], LINE["BOOTSTATIC"], "REUSE-TWIN UNIT none: no twin"]), True),
    # 8. the line and its own job
    ("must-fail 8: a REUSED-UNIT line while base / unit also ran",
     bad(jobs=[x if x[0] != "base / unit" else ("base / unit", "success") for x in SKIPPED]), True),
    ("must-fail: Real-Run: in R's message and any REUSED line", bad(real=True), True),
    ("Real-Run: with no lines and nothing skipped passes", ok([], RAN, real=True), True),
    ("must-fail: a REUSE-TWIN line from another job, or without a reason",
     [bad(list(LINE.values()) + ["REUSE-TWIN UNIT none: x"], job="boot"), bad(list(LINE.values()) + ["REUSE-TWIN UNIT none:"])],
     [True, True]),
    ("every problem is listed, not only the first", len(go([L("STATIC", **{"run=11": "run=$RUN"})], tree="c" * 40)[1]) >= 3, True),
    # 3.2 review S1/S3: a twin proves from its own job log that the work ran; S2: a line needs its own skipped job
    ("UNIT twin: exactly the limit (1805) passes; a STATIC twin needs no line",
     [ok(lookup=unit_log(STAMP + "BASE-EVIDENCE testcases=1805")), ok(lookup=look(logs=dict(LOGS) | {111: ""}))], [True, True]),
    ("must-fail S1: a UNIT twin whose log has no count, only the echoed script line, 1804, two counts, no log; a twin "
     "run started by pull_request",
     [bad(lookup=unit_log(t)) for t in ("", ECHO, STAMP + "BASE-EVIDENCE unit testcases=1804", f"{UNITS}\n{UNITS}",
                                        STAMP + "x BASE-EVIDENCE unit testcases=4810")] +
     [bad(lookup=look(logs={k: v for k, v in LOGS.items() if k != 131})),
      bad(lookup=look(runs=dict(RUNS) | {13: dict(RUNS[13], event="pull_request")})),
      bad(lookup=look(runs=dict(RUNS) | {13: {k: v for k, v in RUNS[13].items() if k != "event"}}))], [True] * 8),
    ("must-fail S1: the release count's own limit holds for a twin (a higher min_units refuses 4810)",
     go(lookup=look())[0] and not rl.check([("reused", x) for x in LINE.values()], SKIPPED, T, False, look(), 5000)[0], True),
    ("must-fail S3: a BOOTSTATIC twin whose FOCUSED-BOOT-STATIC line has steps not run, says RED, has no steps; no line, two lines, or only Batch boot's own BOOT-STATIC form",
     [bad(lookup=static_log(t)) for t in (STAMP + "FOCUSED-BOOT-STATIC 40/41 green", STAMP + "FOCUSED-BOOT-STATIC 41/41 RED",
                                          STAMP + "FOCUSED-BOOT-STATIC 0/0 green", "", f"{STATIC_OK}\n{STATIC_OK}",
                                          STAMP + "BOOT-STATIC steps=41 ran=41 red=0")], [True] * 6),
    ("must-fail S2: a REUSED-BOOTSTATIC line in a run without a boot-static job; base / static listed twice, skipped",
     [bad([LINE["BOOTSTATIC"]], [("reused", "success"), ("boot", "success")]),
      bad(jobs=SKIPPED + [("base / static", "skipped")])], [True, True]),
    ("must-fail S6: STATIC from batch-boot.yml:base / unit, UNIT from batch-boot.yml:base / static, BOOTSTATIC from "
     "focused-integ.yml:static (each with a real job of that name, so only the source list refuses)",
     [bad([f"REUSED-STATIC run=13 job=131 sha={S} tree={T} source=batch-boot.yml:base / unit", LINE["BOOTSTATIC"], LINE["UNIT"]]),
      bad([LINE["STATIC"], LINE["BOOTSTATIC"], f"REUSED-UNIT run=13 job=132 sha={S} tree={T} source=batch-boot.yml:base / static"],
          lookup=look(logs=dict(LOGS) | {132: UNITS})),
      bad([LINE["STATIC"], f"REUSED-BOOTSTATIC run=11 job=111 sha={S} tree={T} source=focused-integ.yml:static", LINE["UNIT"]],
          lookup=look(logs=dict(LOGS) | {111: STATIC_OK}))],
     [True] * 3),
    ("real lines (fixtures/reuse_proof_lines.txt, shared with tree_reuse): each proves or is refused as listed",
     [(k, w, not rl.proof(k, txt)) for k, _, _, w, txt in REAL], [(k, w, w == "proves") for k, _, _, w, _ in REAL]),
    ("as_success never flips a job that wasn't skipped", rl.as_success([("base / unit", "failure")], {"UNIT": {}}),
     [("base / unit", "failure")]),
]


def main():
    good = 0
    for name, got, want in CASES:
        g = got == want
        good += g
        print(f"{'ok  ' if g else 'BAD '} {name}" + ("" if g else f": got {got!r}, want {want!r}"))
    print(f"REUSE-LINES-FIXTURES cases={len(CASES)} ok={good}")
    return 0 if good == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
