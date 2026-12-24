#!/usr/bin/env python3
"""Fixtures for tools/ci/reuse_lines.py: every refusal (must-fail) and the passes, on the twins line contract (3.4: items
1-4 and 2b). Prints REUSE-LINES-FIXTURES cases=N ok=K; exit 1 when any case decides wrongly."""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import reuse_lines as rl  # noqa: E402
import tree_reuse as tr  # noqa: E402  (the writer: writer-to-reader cases use its real functions)

T, S = "a" * 40, "b" * 40  # this run's tree; the source run's head sha
LINE = {"STATIC": f"REUSED-STATIC run=11 job=111 sha={S} tree={T} source=focused-integ.yml:static",
        "BOOTSTATIC": f"REUSED-BOOTSTATIC run=11 job=112 sha={S} tree={T} source=focused-integ.yml:boot-static",
        "UNIT": f"REUSED-UNIT run=13 job=131 sha={S} tree={T} source=batch-boot.yml:base / unit"}
# Contract 2: BOOTSTATIC is no job. Job boot ran (success) and every step of the head's boot_checks.txt is skipped.
SKIPPED = [("scope", "success"), ("reused", "success"), ("base / static", "skipped"), ("base / unit", "skipped"),
           ("boot", "success")]
RAN = [("base / static", "success"), ("base / unit", "success"), ("boot", "success")]
LISTED = ["Base fixtures", "Release plan fixtures", "Rail rows fixtures"]
MAIN = ["Base fixtures", "Release plan fixtures", "Old step main still lists"]
UNION = rl.union_of(MAIN, LISTED)  # main's, then the head's new ones
OWN_STEPS = [("Set up job", "success"), ("Install", "success")]


def boot(steps=None, listed=None, union=None, **kw):
    b = {"status": "completed", "conclusion": "success",
         "steps": OWN_STEPS + [(n, "skipped") for n in LISTED] if steps is None else steps,
         "listed": LISTED if listed is None else listed, "union": UNION if union is None else union}
    return dict(b, **kw)


RAN_BOOT = boot(steps=OWN_STEPS + [(n, "success") for n in LISTED])
RUNS = {11: {"status": "completed", "conclusion": "success", "path": ".github/workflows/focused-integ.yml",
             "head_sha": S, "tree": T, "event": "workflow_dispatch"},
        12: {"status": "completed", "conclusion": "success", "path": ".github/workflows/core-ci.yml", "head_sha": S, "tree": T,
             "event": "push"},
        13: {"status": "completed", "conclusion": "success", "path": ".github/workflows/batch-boot.yml", "head_sha": S, "tree": T,
             "event": "push"}}
STAMP = "2026-12-24T01:00:00.1234567Z "
UNITS = STAMP + "BASE-EVIDENCE unit testcases=4810"
ECHO = STAMP + '\x1b[36;1mecho "BASE-EVIDENCE unit testcases=$cases"\x1b[0m'


def oks(names):
    return "".join(f"{STAMP}LOCAL-CHECK ok rc=0 1.2s {n}\n" for n in names)


STATIC_OK = oks(UNION) + STAMP + f"FOCUSED-BOOT-STATIC {len(UNION)}/{len(UNION)} green"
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


def go(lines=None, jobs=None, tree=T, real=False, lookup=None, job="reused", b="default"):
    log = [("scope", "SCOPE code=true")] + [x if isinstance(x, tuple) else (job, x) for x in (LINE.values() if lines is None else lines)]
    return rl.check(log, SKIPPED if jobs is None else jobs, tree, real, lookup or look(), boot=boot() if b == "default" else b)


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


def no_boot_twin(**k):  # STATIC and UNIT only; job boot ran its steps
    return go([LINE["STATIC"], LINE["UNIT"]], b=k.pop("b", RAN_BOOT), **k)


with open(os.path.join(HERE, "fixtures", "reuse_proof_lines.txt"), encoding="utf-8") as _f:
    REAL = [tuple(x.rstrip("\n").split("\t", 4)) for x in _f if x.strip() and not x.startswith("#")]
with open(os.path.join(HERE, "fixtures", "bootstatic_ok_159203501303.txt"), encoding="utf-8") as _f:
    REAL_BOOT = _f.read()  # a real focused boot-static job's signal lines (66 LOCAL-CHECK ok + the summary)
def fixture_list(name):
    with open(os.path.join(HERE, "fixtures", name), encoding="utf-8") as f:
        return rl.step_names(f.read())


# The log's own commit's list (the tools-only R 8525de5e2), and W1's 3.4 list (3af5bf32b), which adds two steps that
# 8525de5e2's boot-static never ran: a real "step R adds that the source never ran".
REAL_LIST = fixture_list("boot_checks_8525de5e2.txt")
LIST_34 = fixture_list("boot_checks_3af5bf32b.txt")


# ---- writer to reader (contract 1, 3): tree_reuse's own twin_lines, printed the way job `reused` prints them ----------
FOUND = {"STATIC": ((11, 111, S, "focused-integ.yml", "static"), "green"),
         "BOOTSTATIC": ((11, 112, S, "focused-integ.yml", "boot-static"), "green"),
         "UNIT": ((13, 131, S, "batch-boot.yml", "base / unit"), "green")}
W_LOOKUP, W_OUTS = tr.twin_lines(FOUND, T)
W_TWINS = next(o for o in W_OUTS if o.startswith("twin_lines=")).split("=", 1)[1]
SCRIPT = "if [ -n \"$TWINS\" ]; then printf '%s\\n' \"$TWINS\" | tr '|' '\\n'; fi"


def reused_job_log(twins):
    """Job `reused`'s step as GitHub logs it: the script echoed (group line + colour), the env block, then the output."""
    out = [f"{STAMP}##[group]Run {SCRIPT}", f"{STAMP}\x1b[36;1m{SCRIPT}\x1b[0m", f"{STAMP}env:",
           f"{STAMP}  TWINS: {twins}", f"{STAMP}##[endgroup]"]
    out += [STAMP + x for x in twins.split("|") if x]
    return [("reused", x) for x in out] + [("scope", STAMP + x) for x in W_LOOKUP]


def w_go(twins=W_TWINS, b="default", jobs=None):
    log = [("scope", "SCOPE code=true")] + reused_job_log(twins)
    return rl.check(log, SKIPPED if jobs is None else jobs, T, False, look(), boot=boot() if b == "default" else b)


def raw_job(name, conclusion, steps, status="completed"):
    return {"name": name, "status": status, "conclusion": conclusion,
            "steps": [{"name": n, "conclusion": c, "status": "completed"} for n, c in steps]}


CASES = [
    ("all three checks reused from green twins on this tree: pass, three twins", (ok(), sorted(go()[2])),
     (True, ["BOOTSTATIC", "STATIC", "UNIT"])),
    ("nothing skipped and no line: pass; REUSE-TWIN none lines are information",
     ok([f"REUSE-TWIN {k} none: changed" for k in rl.KINDS], RAN, b=RAN_BOOT), True),
    ("TWIN-LOOKUP / TWIN-RECHECK lines anywhere are ignored (contract 3)",
     ok([("scope", f"TWIN-LOOKUP {k} none: changed") for k in rl.KINDS] + [("rail-gate", "TWIN-RECHECK STATIC 11: same")],
        RAN, b=RAN_BOOT), True),
    ("UNIT from batch-boot.yml:base / unit (a source with spaces) passes",
     ok([LINE["STATIC"], LINE["BOOTSTATIC"], f"REUSED-UNIT run=13 job=131 sha={S} tree={T} source=batch-boot.yml:base / unit"]), True),
    ("must-fail (contract 1): the same line twice is two of a kind", bad(list(LINE.values()) + [LINE["UNIT"]]), True),
    ("as_success: a proved skip reads as success; BOOTSTATIC flips no job (boot is already success)",
     rl.as_success(SKIPPED, go()[2]), [(n, "success" if c == "skipped" else c) for n, c in SKIPPED]),
    # 1. the echo line / malformed
    ("must-fail 1: the echo line run=$RUN (nothing skipped, so only this rule refuses)",
     bad([L("STATIC", **{"run=11": "run=$RUN"})], RAN, b=RAN_BOOT), True),
    ("must-fail 1: a non-digit job id, a short sha, an upper-case tree",
     [bad([L("STATIC", **{"job=111": "job=1x1"}), LINE["BOOTSTATIC"], LINE["UNIT"]]),
      bad([L("STATIC", **{S: S[:39]}), LINE["BOOTSTATIC"], LINE["UNIT"]]),
      bad([L("STATIC", **{T: T.upper()}), LINE["BOOTSTATIC"], LINE["UNIT"]])], [True] * 3),
    # 1. whole lines: GitHub's stamp off, nothing else
    ("whole lines: a stamped line counts (the stamp is cut)", ok([STAMP + x for x in LINE.values()]), True),
    ("must-fail (whole lines): an indented REUSED line is no line, so the skipped base / static has none",
     bad(["  " + LINE["STATIC"], LINE["BOOTSTATIC"], LINE["UNIT"]]), True),
    ("whole lines: the env-block line `  TWINS: REUSED-...` and the coloured echo never count",
     ok([f"  TWINS: {'|'.join(LINE.values())}", f"\x1b[36;1m{SCRIPT}\x1b[0m"], RAN, b=RAN_BOOT), True),
    # 2. another job
    ("must-fail 2: a REUSED line from job boot (nothing skipped, so only this rule refuses)",
     bad([LINE["UNIT"]], RAN, job="boot", b=RAN_BOOT), True),
    ("must-fail 2: the right three from reused, plus a copy of one from job boot", bad(list(LINE.values()) + [("boot", LINE["UNIT"])]), True),
    ("must-fail 2: all three good lines, each printed by job boot, every check skipped and every twin green: only the "
     "job rule refuses", (bad(job="boot"), ok()), (True, True)),
    # 3. two runs for one kind
    ("must-fail 3: two REUSED-STATIC lines naming different runs",
     bad(list(LINE.values()) + [f"REUSED-STATIC run=13 job=132 sha={S} tree={T} source=batch-boot.yml:base / static"]), True),
    ("the second STATIC twin alone is good (so must-fail 3 refuses only the two lines)",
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
    ("must-fail 7: base / static or base / unit skipped with no line (each alone)",
     [bad([v for k, v in LINE.items() if k != gone]) for gone in ("STATIC", "UNIT")], [True] * 2),
    ("must-fail 7 (contract 2): job boot skipped every listed step with no REUSED-BOOTSTATIC line",
     bad([LINE["STATIC"], LINE["UNIT"]]), True),
    ("7 (contract 2): job boot ran its listed steps, no BOOTSTATIC line: pass", no_boot_twin()[0], True),
    ("must-fail 7: skipped with only a REUSE-TWIN none line", bad([LINE["STATIC"], LINE["BOOTSTATIC"], "REUSE-TWIN UNIT none: no twin"]), True),
    # 8. the line and its own job
    ("must-fail 8: a REUSED-UNIT line while base / unit also ran",
     bad(jobs=[x if x[0] != "base / unit" else ("base / unit", "success") for x in SKIPPED]), True),
    ("must-fail: Real-Run: in R's message and any REUSED line", bad(real=True), True),
    ("Real-Run: with no lines and nothing skipped passes", ok([], RAN, real=True, b=RAN_BOOT), True),
    ("must-fail: a REUSE-TWIN line from another job, or without a reason",
     [bad(list(LINE.values()) + ["REUSE-TWIN UNIT none: x"], job="boot"), bad(list(LINE.values()) + ["REUSE-TWIN UNIT none:"])],
     [True, True]),
    ("every problem is listed, not only the first", len(go([L("STATIC", **{"run=11": "run=$RUN"})], tree="c" * 40)[1]) >= 3, True),
    # contract 2: BOOTSTATIC as the steps of job boot
    ("must-fail (contract 2): job boot not success, not finished, or missing (boot not given)",
     [bad(b=boot(conclusion="failure")), bad(b=boot(status="in_progress", conclusion=None)), bad(b=None)], [True] * 3),
    ("must-fail (contract 2): job boot not given says so, not only that the lists can't be read",
     any(p == "REUSED-BOOTSTATIC: job boot and its steps are not given" for p in go(b=None)[1]), True),
    ("must-fail (contract 2): a listed step missing from boot's steps, ran green, failed, listed twice",
     [bad(b=boot(steps=OWN_STEPS + [(n, "skipped") for n in LISTED[1:]])),
      bad(b=boot(steps=OWN_STEPS + [(LISTED[0], "success")] + [(n, "skipped") for n in LISTED[1:]])),
      bad(b=boot(steps=OWN_STEPS + [(LISTED[0], "failure")] + [(n, "skipped") for n in LISTED[1:]])),
      bad(b=boot(steps=OWN_STEPS + [(n, "skipped") for n in LISTED] + [(LISTED[0], "skipped")]))], [True] * 4),
    ("must-fail (contract 2): the head's boot_checks.txt unreadable or empty", bad(b=boot(listed=[])), True),
    ("contract 2: boot's own steps (install, set-up) may run; only the listed ones must be skipped", ok(), True),
    # 2b: the reader asks the union again, on the source's own log
    ("must-fail (2b): a step main still lists has no LOCAL-CHECK ok line in the source",
     bad(lookup=static_log(oks(UNION[1:]) + STAMP + f"FOCUSED-BOOT-STATIC {len(UNION)}/{len(UNION)} green")), True),
    ("must-fail (2b): a step R adds that the source never ran",
     bad(b=boot(union=UNION + ["Brand new step"]), lookup=static_log(STATIC_OK.replace(f"{len(UNION)}/{len(UNION)}", f"{len(UNION) + 1}/{len(UNION) + 1}"))), True),
    ("must-fail (2b): main's or the head's list unreadable (empty union), and union_of gives [] when either is empty",
     [bad(b=boot(union=[])), rl.union_of([], LISTED), rl.union_of(MAIN, [])], [True, [], []]),
    ("must-fail (2b): a source line that is not ok, an echoed ok line, an indented one",
     [bad(lookup=static_log(STATIC_OK.replace(f"LOCAL-CHECK ok rc=0 1.2s {UNION[0]}", f"LOCAL-CHECK fail rc=1 1.2s {UNION[0]}"))),
      bad(lookup=static_log(STATIC_OK.replace(f"{STAMP}LOCAL-CHECK ok rc=0 1.2s {UNION[0]}",
                                              f'{STAMP}\x1b[36;1mecho "LOCAL-CHECK ok rc=0 1.2s {UNION[0]}"\x1b[0m'))),
      bad(lookup=static_log(STATIC_OK.replace(f"{STAMP}LOCAL-CHECK ok rc=0", f"{STAMP}  LOCAL-CHECK ok rc=0", 1)))], [True] * 3),
    ("must-fail (2b): FOCUSED-BOOT-STATIC ran fewer steps than main and the head list",
     bad(lookup=static_log(oks(UNION) + STAMP + "FOCUSED-BOOT-STATIC 2/2 green")), True),
    ("2b: union_of is main's names, then the head's new ones, each once (the same set as tree_reuse's)",
     (rl.union_of(MAIN, LISTED), set(rl.union_of(MAIN, LISTED)) == set(dict.fromkeys(MAIN + LISTED))),
     (MAIN + ["Rail rows fixtures"], True)),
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
     go(lookup=look())[0] and not rl.check([("reused", x) for x in LINE.values()], SKIPPED, T, False, look(), 5000,
                                           boot=boot())[0], True),
    ("must-fail S3: a BOOTSTATIC twin whose FOCUSED-BOOT-STATIC line has steps not run, says RED, has no steps; no line, two lines, or only Batch boot's own BOOT-STATIC form",
     [bad(lookup=static_log(oks(UNION) + STAMP + t)) for t in
      (f"FOCUSED-BOOT-STATIC {len(UNION) - 1}/{len(UNION)} green", f"FOCUSED-BOOT-STATIC {len(UNION)}/{len(UNION)} RED",
       "FOCUSED-BOOT-STATIC 0/0 green", "", f"FOCUSED-BOOT-STATIC 3/3 green\n{STAMP}FOCUSED-BOOT-STATIC 3/3 green",
       "BOOT-STATIC steps=3 ran=3 red=0")], [True] * 6),
    ("must-fail S2: base / static listed twice, skipped", bad(jobs=SKIPPED + [("base / static", "skipped")]), True),
    ("must-fail S6: STATIC from batch-boot.yml:base / unit, UNIT from batch-boot.yml:base / static, BOOTSTATIC from "
     "focused-integ.yml:static (each with a real job of that name, so only the source list refuses)",
     [bad([f"REUSED-STATIC run=13 job=131 sha={S} tree={T} source=batch-boot.yml:base / unit", LINE["BOOTSTATIC"], LINE["UNIT"]]),
      bad([LINE["STATIC"], LINE["BOOTSTATIC"], f"REUSED-UNIT run=13 job=132 sha={S} tree={T} source=batch-boot.yml:base / static"],
          lookup=look(logs=dict(LOGS) | {132: UNITS})),
      bad([LINE["STATIC"], f"REUSED-BOOTSTATIC run=11 job=111 sha={S} tree={T} source=focused-integ.yml:static", LINE["UNIT"]],
          lookup=look(logs=dict(LOGS) | {111: STATIC_OK}))],
     [True] * 3),
    ("real lines (fixtures/reuse_proof_lines.txt, shared with tree_reuse): each UNIT line proves or is refused as listed",
     [(k, w, not rl.proof(k, txt)) for k, _, _, w, txt in REAL if k == "UNIT"],
     [(k, w, w == "proves") for k, _, _, w, _ in REAL if k == "UNIT"]),
    ("real BOOTSTATIC (fixtures/bootstatic_ok_159203501303.txt, focused boot-static of 8525de5e2): it proves its own "
     "commit's boot_checks.txt (65 steps); the union with W1's 3.4 list is refused, naming the two steps it never ran",
     (len(REAL_LIST), rl.proof("BOOTSTATIC", REAL_BOOT, union=REAL_LIST),
      [x.split(": ", 1)[-1] for x in rl.proof("BOOTSTATIC", REAL_BOOT, union=rl.union_of(REAL_LIST, LIST_34))]),
     (65, [], ["Judge files fixtures, Signals fixtures"])),
    ("as_success never flips a job that wasn't skipped", rl.as_success([("base / unit", "failure")], {"UNIT": {}}),
     [("base / unit", "failure")]),
    # writer to reader: tree_reuse.twin_lines -> job `reused`'s log as GitHub prints it -> reuse_lines.check
    ("writer to reader: tree_reuse.twin_lines' three lines, printed by job `reused` (echo, env block, output): pass",
     (w_go()[0], sorted(w_go()[2])), (True, ["BOOTSTATIC", "STATIC", "UNIT"])),
    ("writer to reader: the env block holds the lines too (twice in the log: env block + output) and counts for nothing",
     sum(1 for j, t in reused_job_log(W_TWINS) if W_TWINS.split("|")[0] in t) == 2 and not w_go()[1], True),
    ("writer to reader: scope's TWIN-LOOKUP lines are the writer's, never read as twins",
     (all(x.startswith("TWIN-LOOKUP ") for x in W_LOOKUP), len(W_LOOKUP)), (True, 3)),
    ("must-fail writer to reader: twins printed but job boot ran its steps (the writer said BOOTSTATIC, the run did not stand down)",
     not w_go(b=RAN_BOOT)[0], True),
    ("writer to reader: no twin found -> no REUSED line, nothing skipped: pass",
     rl.check([("scope", "SCOPE code=true")] + [("scope", x) for x in tr.twin_lines(
         {k: (None, "no twin") for k in FOUND}, T)[0]], RAN, T, False, look(), boot=RAN_BOOT)[0], True),
    # boot_of: from GitHub's job list (latest attempt, steps included)
    ("boot_of: the one job boot, its steps as (name, conclusion), the lists as given",
     rl.boot_of([raw_job("scope", "success", []), raw_job("boot", "success", [("Install", "success"), (LISTED[0], "skipped")])],
                LISTED, UNION),
     {"status": "completed", "conclusion": "success", "steps": [("Install", "success"), (LISTED[0], "skipped")],
      "listed": LISTED, "union": UNION}),
    ("boot_of: no job boot, or two of them -> None (then a BOOTSTATIC line is red)",
     [rl.boot_of([raw_job("scope", "success", [])], LISTED, UNION),
      rl.boot_of([raw_job("boot", "success", []), raw_job("boot", "success", [])], LISTED, UNION)], [None, None]),
    ("step_names: blank lines and # comments out, CRLF read as LF", rl.step_names("# head\r\nA step\r\n\r\n  B step  \n"),
     ["A step", "B step"]),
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
