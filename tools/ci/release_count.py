#!/usr/bin/env python3
"""The release count as a check (release-events design, item 4): the count the manager does by hand after a release's
runs (bootcount.sh, short_count.sh, count_no_sweeps.sh + classlist.py), as one pure function over the runs' data.

    python3 -I tools/ci/release_count.py <evidence.json>      prints one verdict line, then every problem; exit 1 if any

Evidence (collected from the API and the runs' artifacts by the caller; this file reads nothing else):
  sha, tree            the release commit R and its tree
  selection            [classes] the release's own test selection (affected-tests.txt, whole modules expanded)
  exceptions           {class: why} classes the focused run may leave out (e.g. StrictQuestReportTest, switched off)
  focused              [{run, conclusion, tree, suites: [{name, tests, skipped, failures, errors, timestamp}]}]
                       one entry per run (a split focused run is several); suites from the JUnit XML
  strict               [{run, conclusion, tree, jobs: [{name, conclusion}]}]
  boot                 {run, conclusion, tree, lines: [log lines]} the integ Batch boot, or the reused early run
  ticket               [{check, ok, sha, line}] ticket-checks records (op_new, content_steps)
  short                true: the release goes short, so "SHORT-RELEASE yes" must be in the boot log
  limits               {min_units, boot_max_s}
  files                [paths] the release's changed files (main...R); None = can't be read (red)
  integ                {jobs: [{name, conclusion}], suites: [...]} the Batch boot's `integ / *` jobs and its junit-xml
                       (a full run); its RAN-ONCE line is in boot.lines
  affected             {run, conclusion, tree, suites} mode=affected only: the counted Batch boot run's own
                       junit-affected-<sha>-<run id>. Its classes count with the focused run's (12-28): it must be that
                       run, on the tree, green, with suites, else red and none of its classes count
  ticket rows also carry `source`: "ci" (a ticket-checks run) or "laptop" (the ticket hook's record on R)
Every problem is listed (never only the first). Anything missing or unreadable is a problem: the count fails closed.

The form (12-23, after the tooling-one dry run went red on evidence that release did not need): what the release changed
(files) and the plan its rail-gate printed (mode) decide which evidence is needed. Every kind is printed as NEED or
NOT NEEDED with its reason; nothing is left out without a line. An unknown form is red.
  kind   content: no file under tools/ or .github/ | tooling: only tools/ and .github/ | mixed: both (MIXED-BATCH line)
  mode   short, affected, full (integ/**) or main; anything else is red
  focused, boot          always
  strict                 when a file under content/quests/ changed, or 300 files or more (the ticket hook's rule)
  integ (whole suite)    when mode=full: shards 1-N and report green, N read from the run's shard jobs (exactly 1..N,
                         each once, N 6 or 10: full_count.shard_count), RAN-ONCE parts=N classes=n in the source=n
                         problems=0, a junit-xml with every class once and nothing red
  ticket (op_new, content_steps)  no file under tools/ or .github/ changed: from the ticket-checks run on R.
                         A tooling or mixed release (12-24 A1, ONE rule; it replaces #396's tools-only list): per check,
                         from the ticket-checks run on R when its record is TRACED and main's (traced_problem: R's
                         ticket-checks.yml and every checker are main's blobs, the record's checkers are main's, the run
                         was dispatched on the release's own branch with that workflow, this sha and tree, the run's
                         newest attempt, the check's pinned closure, and a whole trace with nothing outside the release).
                         The checkers run the release's own tools in the release's checkout, as the laptop's do, so that
                         record is the laptop's judge. The trace is a difference detector for HONEST code (a check that
                         depends on something only the laptop has), not a containment of a hostile release: what it
                         does not bound is written in file_trace.py. A trusted record that is red is red. Otherwise the
                         laptop ticket's record on R, as before.
                         content_steps runs without the Wiki cache (one answer on a runner and the laptop). What that
                         leaves out (the speclint Wiki rules, the six Wiki tests; the Wiki grade never ran anywhere,
                         speclint_wiki_paths.txt says why) is NOT counted here:
                         it is the laptop ticket's Wiki row (tools/quest-check/wiki_row.py), required by the hook for a
                         release that changes a path in main's tools/ci/speclint_wiki_paths.txt. Such a release is
                         green here from CI alone and still needs that laptop row before it ships.
"""
import json
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import full_count  # noqa: E402  (the number of parts: read from the run, one of full_count.PARTS_ALLOWED)
import reuse_lines as rl  # noqa: E402
import ticket_checks as tc  # noqa: E402  (the copy beside this script: main's in CI: its closures and trusted files)

REPO = "theryanct/rsmod"
TICKET_WORKFLOW = ".github/workflows/ticket-checks.yml"
CHECK_OF = {"op_new": "op_new", "content_steps": "content_steps", "cache_lints": "content_steps"}

TICKET_CHECKS = ("op_new", "content_steps")
BOOT_RX = re.compile(r"BOOT OK after (\d+)s")
STATIC_RX = re.compile(r"BOOT-STATIC steps=(\d+) ran=(\d+) red=(\d+)")
UNITS_RX = re.compile(r"BASE-EVIDENCE (?:unit )?testcases=(\d+)")
OPCOV_RX = re.compile(r"op_coverage: \d+ gaps.*\bNEW (\d+)")
SHORT_RX = re.compile(r"SHORT-RELEASE (yes|no)")
MODE_RX = re.compile(r"RAIL-GATE scope=\S+ .*\bmode=(\S+)")
RAN_ONCE_RX = re.compile(r"RAN-ONCE parts=(\d+) classes=(\d+) in the source=(\d+) problems=(\d+)")
TOOLING = ("tools/", ".github/")
MODES = ("short", "affected", "full", "main")
def annotation_problems(kind, run):
    """3.2 (a) 12-24: a failure-level check-run annotation on a counted run is red, even in a green job (the hand
    count read them). Warnings and notices (the Node / setup-java deprecations) don't count. None or no key: the
    annotations were not read, so red."""
    ann = run.get("annotations")
    if ann is None:
        return [f"{kind} {run.get('run', '?')}: its annotations were not read"]
    bad = [a for a in ann if a.get("level") == "failure"]
    return [f"{kind} {run.get('run', '?')}: {len(bad)} error annotation(s): "
            + "; ".join(f"{a.get('job')}: {str(a.get('message'))[:100]}" for a in bad[:3])] if bad else []


def ticket_run_problem(r, sha):
    """Why a ticket-checks record's run can't stand for R (None = it can), as the ticket hook's from_ci reads it (12-23
    review): a dispatched run, on exactly R, finished, and the record written by that very run and attempt."""
    if r.get("run_event") != "workflow_dispatch":
        return f"comes from a {r.get('run_event')} run {r.get('run')}, not a dispatched one"
    if r.get("run_sha") != sha:
        return f"comes from run {r.get('run')} on {str(r.get('run_sha'))[:9]}, not on R itself"
    if r.get("run_status") != "completed":
        return f"run {r.get('run')} has not finished"
    if r.get("rec_run") != r.get("run") or r.get("rec_attempt") != r.get("attempt"):
        return f"record names run {r.get('rec_run')} attempt {r.get('rec_attempt')}, not run {r.get('run')} attempt {r.get('attempt')}"
    return None


MANY_FILES = 300  # the ticket hook: 300 files or more need strict


def form(ev, mode):
    """-> (form dict or None, [problems]). What the release is, from its files and its plan."""
    files = ev.get("files")
    if files is None:
        return None, ["form: the release's changed files can't be read (unknown form)"]
    if not files:
        return None, ["form: the release changes no file (unknown form)"]
    tool = [f for f in files if f.startswith(TOOLING)]
    content = [f for f in files if not f.startswith(TOOLING)]
    kind = "mixed" if tool and content else "tooling" if tool else "content"
    if mode not in MODES:
        return None, [f"form: mode {mode!r} is not a known plan ({', '.join(MODES)}): unknown form"]
    quests = [f for f in files if f.startswith("content/quests/")]
    return {"kind": kind, "mode": mode, "tool": len(tool), "content": len(content), "files": len(files),
            "quests": len(quests), "many": len(files) >= MANY_FILES}, []


def traced_problem(r, ev):
    """Why a tooling release's ticket-checks record can't stand for the laptop's (None = it can), 12-24 A1. Each test
    fails closed: a missing field is a problem."""
    check = CHECK_OF.get(r.get("check"))
    if check is None:
        return f"{r.get('check')} is no ticket check"
    blobs = ev.get("ticket_blobs")
    if not isinstance(blobs, dict) or set(blobs) != set(tc.TRUSTED):
        return "the checkers' blobs on main and R were not read"
    for p in tc.TRUSTED:
        b = blobs[p] if isinstance(blobs[p], dict) else {}
        if not b.get("main"):
            return f"{p} is not on main"
        if b.get("release") != b["main"]:
            return f"the release changes {p}: its ticket-checks run is not main's"
    ran = r.get("checkers") if isinstance(r.get("checkers"), dict) else {}
    for p in tc.TRUSTED:
        if p != TICKET_WORKFLOW and ran.get(p) != blobs[p]["main"]:
            return f"the record's {p} is {str(ran.get(p))[:9]}, not main's {blobs[p]['main'][:9]}"
    if r.get("closure") != list(tc.CLOSURE[check]):
        return f"the record's closure {r.get('closure')} is not main's pinned {list(tc.CLOSURE[check])}"
    heads = ev.get("pr_heads")
    if not isinstance(heads, list) or not heads:
        return "the release's pull request was not read"
    branch = r.get("run_branch")
    if branch not in heads:
        return f"the run was dispatched on {branch!r}, not on the release's branch ({', '.join(heads)})"
    if r.get("event") != "workflow_dispatch" or r.get("workflow_ref") != f"{REPO}/{TICKET_WORKFLOW}@refs/heads/{branch}":
        return f"the record was made by {r.get('workflow_ref')!r} ({r.get('event')}), not ticket-checks.yml dispatched on {branch}"
    if not ev.get("tree") or r.get("tree") != ev.get("tree") or r.get("run_tree") != ev.get("tree"):
        return f"the record's tree {str(r.get('tree'))[:9]} is not the release's {str(ev.get('tree'))[:9]}"
    if r.get("trace") != "whole":
        return f"no whole trace: {'; '.join(str(x) for x in (r.get('outside') or ['(none recorded)'])[:2])[:160]}"
    if r.get("outside") != []:
        return f"its run touched {len(r.get('outside') or [])} path(s) outside the release: {str((r.get('outside') or ['?'])[0])[:120]}"
    return None


def needs(f):
    """-> {evidence: (needed, reason)} for a known form."""
    if f["quests"] or f["many"]:
        strict = (True, f"{f['quests']} file(s) under content/quests/ changed" if f["quests"]
                  else f"{f['files']} files changed ({MANY_FILES} or more)")
    elif f["kind"] == "tooling":
        strict = (False, f"a tooling-only release ({f['tool']} file(s) under tools/ and .github/, no content)")
    else:
        strict = (False, f"no file under content/quests/ changed and {f['files']} < {MANY_FILES} files")
    integ = ((True, "mode=full: the whole suite is the plan") if f["mode"] == "full"
             else (False, f"mode={f['mode']}: the whole suite is not part of this plan"))
    if not f["tool"]:
        ticket = (True, "ci", "tools/ and .github/ are main's: the ticket-checks run on R's tree")
    else:
        ticket = (True, "traced", f"{f['tool']} file(s) under tools/ or .github/ changed: per check, the ticket-checks "
                                  "record on R when traced and main's, else the laptop ticket's record on R")
    return {"focused": (True, "always"), "boot": (True, "always"), "strict": strict, "integ": integ, "ticket": ticket}


def integ_problems(integ, lines):
    """-> ([problems], tests). The whole suite of a full run: every shard, the report, RAN-ONCE, the JUnit."""
    p = []
    listed = (integ or {}).get("jobs") or []
    jobs = {j.get("name"): j.get("conclusion") for j in listed}
    # Ten parts, step 1 (12-24): the number of parts is the run's own (full_count.shard_count: exactly 1..N, each once,
    # N one of 6 and 10), never a number pinned here.
    shards, why = full_count.shard_count([j.get("name") for j in listed])
    if why:
        p.append(f"integ: {why}")
        # The old lines too, for a part that is not there below the highest one (or part 1 when none is).
        seen = [int(m.group(1)) for n in jobs for m in [full_count.SHARD_RX.fullmatch(str(n))] if m]
        p += [f"integ: integ / shard ({k}) missing" for k in range(1, max(seen, default=1) + 1) if k not in seen]
    for k in range(1, (shards or 0) + 1):
        name = f"integ / shard ({k})"
        if jobs[name] != "success":
            p.append(f"integ: {name} {jobs[name]}")
    if jobs.get("integ / report") != "success":
        p.append(f"integ: integ / report {jobs.get('integ / report', 'missing')}")
    m = None
    for x in lines:
        m = RAN_ONCE_RX.search(x) or m
    if not m:
        p.append("integ: no 'RAN-ONCE parts=' line in the report")
    else:
        parts, classes, source, probs = map(int, m.groups())
        if shards is not None and parts != shards:
            p.append(f"integ: RAN-ONCE parts={parts}, but {shards} shard jobs ran")
        if classes != source:
            p.append(f"integ: RAN-ONCE classes={classes}, the source has {source}")
        if probs:
            p.append(f"integ: RAN-ONCE problems={probs}")
    suites = (integ or {}).get("suites") or []
    if not suites:
        p.append("integ: the junit-xml holds no suite")
    seen, twice, red, tests = {}, set(), [], 0
    for s in suites:
        n = s.get("name")
        if n in seen:
            twice.add(suite_class(n))
        seen[n] = 1
        tests += int(s.get("tests", 0)) - int(s.get("skipped", 0))
        if int(s.get("failures", 0)) + int(s.get("errors", 0)):
            red.append(suite_class(n))
    if twice:
        p.append(f"integ: {len(twice)} class(es) counted twice: {sorted(twice)}")
    if red:
        p.append(f"integ: {len(red)} class(es) red: {sorted(red)}")
    return p, tests


def suite_class(name):
    return (name or "").split(".")[-1]


def ran_classes(focused):
    """{class: (tests run, failures+errors)} over every focused run; a suite seen twice (same name and timestamp, e.g.
    in two artifacts of one run) counts once."""
    seen, ran = set(), {}
    for run in focused:
        for s in run.get("suites") or []:
            key = (s.get("name"), s.get("timestamp"), run.get("run"))
            if key in seen:
                continue
            seen.add(key)
            c = suite_class(s.get("name"))
            t = int(s.get("tests", 0)) - int(s.get("skipped", 0))
            bad = int(s.get("failures", 0)) + int(s.get("errors", 0))
            o = ran.get(c, (0, 0))
            ran[c] = (o[0] + t, o[1] + bad)
    return ran


def affected_runs(ev, mode, boot, tree):
    """-> ([the release run's junit-affected as a run, or none], [problems]). mode=affected only: the counted Batch boot
    run's own artifact (release_evidence collects it), that run exactly, on the release's tree, green. Anything else
    adds no class. Its annotations are the boot run's, judged there (annotation_problems("boot", ...))."""
    if mode != "affected":
        return [], []
    a = ev.get("affected")
    if not isinstance(a, dict):
        return [], ["affected: no junit-affected of the release run (its classes can't be counted)"]
    rid = a.get("run", "?")
    p = []
    if not boot.get("run") or rid != boot.get("run"):
        p.append(f"affected {rid}: not the counted release run {boot.get('run')}")
    p += run_problems("affected", a, tree)
    if not a.get("suites"):
        p.append(f"affected {rid}: the junit-affected holds no suite")
    return ([] if p else [a]), p


def run_problems(kind, run, tree):
    out = []
    if not run:
        return [f"{kind}: no run"]
    rid = run.get("run", "?")
    if run.get("conclusion") != "success":
        out.append(f"{kind} {rid}: conclusion {run.get('conclusion')}")
    if not run.get("tree"):
        out.append(f"{kind} {rid}: its tree can't be read")
    elif run["tree"] != tree:
        out.append(f"{kind} {rid}: tree {run['tree'][:9]} is not the release's {tree[:9]}")
    return out


def twice_in_run(focused):
    """Classes that ran twice in ONE focused run: the same suite name with another timestamp (a split that gave one class
    to two parts). The same name and timestamp is one suite in two artifacts, and counts once."""
    out = set()
    for run in focused:
        stamps = {}
        for s in run.get("suites") or []:
            stamps.setdefault(s.get("name"), set()).add(s.get("timestamp"))
        out |= {suite_class(n) for n, ts in stamps.items() if len(ts) > 1}
    return sorted(out)


def reuse_problems(boot, min_units=None):
    """(E) 12-24: the boot run's REUSED-* lines, judged by reuse_lines.check (the same reader verify uses).
    boot.reuse = {lines: [[job, text]], jobs: [[name, conclusion]], tree, real_run,
    lookup: {"<run>/<job>": {run, job, log}}, boot: {status, conclusion, steps, listed, union} (job boot's steps and the
    boot_checks lists, twins contract 2, 2b; missing: a BOOTSTATIC line is red)}, collected from GitHub by the caller
    (release_evidence.reuse_evidence). A REUSED line in the boot log without
    that block is red: it can't be judged. min_units: the limit a UNIT twin's own count must meet (3.2 review S3).
    -> ([problems], {kind: twin} when every line passed, else {})."""
    lines = boot.get("own_lines") or boot.get("lines") or []
    reuse = boot.get("reuse")
    if reuse is None:
        if any(rl.START_RX.match(t.strip()) for t in lines):
            return ["boot: REUSED lines in the log, but no reuse evidence to judge them"], {}
        return [], {}
    looked = reuse.get("lookup") or {}
    ok, problems, twins, _ = rl.check([tuple(x) for x in reuse.get("lines") or []],
                                      [tuple(x) for x in reuse.get("jobs") or []], reuse.get("tree"),
                                      bool(reuse.get("real_run")), lambda r, j: looked.get(f"{r}/{j}"),
                                      rl.MIN_UNITS if min_units is None else min_units, boot=reuse.get("boot"))
    return [f"reused: {x}" for x in problems], (twins if ok else {})


def count(ev):
    """-> (ok, verdict line, [problems]). Use count_all for the NEED / NOT NEEDED lines too."""
    ok, line, p, _ = count_all(ev)
    return ok, line, p


def count_all(ev):
    """-> (ok, verdict line, [problems], [NEED / NOT NEEDED lines])."""
    p = [f"collect: {x}" for x in ev.get("collect_problems") or []]  # what the collector could not find
    tree = ev.get("tree") or ""
    if not re.fullmatch(r"[0-9a-f]{40}", tree):
        p.append("the release's tree is not given")
    want = set(ev.get("selection") or [])
    if not want:
        p.append("the selection is empty: nothing would be counted")
    exceptions = ev.get("exceptions") or {}
    unexplained = [c for c, why in exceptions.items() if not str(why).strip()]
    if unexplained:
        p.append(f"exceptions without a reason: {sorted(unexplained)}")

    boot = ev.get("boot") or {}
    m = MODE_RX.search("\n".join(boot.get("own_lines") or boot.get("lines") or []))  # the release run's own plan
    mode = m.group(1) if m else None
    f, fp = form(ev, mode)
    p += fp
    need = needs(f) if f else {}
    said = []
    if f:
        said.append(f"FORM kind={f['kind']} mode={f['mode']} files={f['files']} (tools/.github {f['tool']}, "
                    f"other {f['content']}, quests {f['quests']})")
        if f["kind"] == "mixed":
            said.append(f"MIXED-BATCH tooling={f['tool']} content={f['content']}")
        for k in ("focused", "boot", "strict", "integ", "ticket"):
            n = need[k]
            said.append(f"{'NEED' if n[0] else 'NOT NEEDED'} {k}" + (f" from {n[1]}" if k == "ticket" else "")
                        + (f": {n[-1]}" if n[0] else f", because {n[-1]}"))

    focused = ev.get("focused") or []
    if not focused:
        p.append("focused: no run")
    for run in focused:
        p += run_problems("focused", run, tree)
        p += annotation_problems("focused", run)
    # 12-28 (small-game): an affected release run's own picked classes count with the focused run's. Only the counted
    # release run's junit-affected (affected_runs); with any other plan nothing is read and nothing changes.
    affected, ap = affected_runs(ev, mode, boot, tree)
    p += ap
    ran = ran_classes(focused + affected)
    missing = sorted(want - set(ran) - set(exceptions))
    empty = sorted(c for c in want if c in ran and ran[c][0] == 0 and c not in exceptions)
    red = sorted(c for c in ran if ran[c][1])
    who = "focused + affected" if mode == "affected" else "focused"  # what was judged; other plans' lines as before
    if missing:
        p.append(f"{who}: {len(missing)} selected class(es) never ran: {missing}")
    if empty:
        p.append(f"{who}: {len(empty)} class(es) ran no test: {empty}")
    if red:
        p.append(f"{who}: {len(red)} class(es) red: {red}")  # an exception never covers red
    twice = twice_in_run(focused)
    if twice:
        p.append(f"focused: {len(twice)} class(es) ran twice in one run: {twice}")
    twice = twice_in_run(affected)  # per run: a class in focused AND in the release run is two runs, not twice
    if twice:
        p.append(f"affected: {len(twice)} class(es) ran twice in one run: {twice}")

    strict = ev.get("strict") or []
    if not strict and need.get("strict", (True,))[0]:
        p.append("strict: no run")  # a strict run that is there is read even when not needed: a red one still counts
    jobs_ok = jobs_all = 0
    for run in strict:
        p += run_problems("strict", run, tree)
        p += annotation_problems("strict", run)
        jobs = run.get("jobs") or []
        if not jobs:
            p.append(f"strict {run.get('run', '?')}: no jobs")
        jobs_all += len(jobs)
        jobs_ok += sum(j.get("conclusion") == "success" for j in jobs)
        bad = [j.get("name") for j in jobs if j.get("conclusion") != "success"]
        if bad:
            p.append(f"strict {run.get('run', '?')}: jobs not green: {bad}")

    p += run_problems("boot", boot, tree)
    p += annotation_problems("boot", boot)
    limits = ev.get("limits") or {}
    rp, twins = reuse_problems(boot, limits.get("min_units"))  # S3: a twin's own unit count meets the same limit
    p += rp
    text = "\n".join(boot.get("lines") or [])
    if "BUILD FAILED" in text:
        p.append("boot: BUILD FAILED in the log")
    m = BOOT_RX.search(text)
    boot_s = int(m.group(1)) if m else None
    if boot_s is None:
        p.append("boot: no 'BOOT OK after' line")
    elif limits.get("boot_max_s") is not None and boot_s > limits["boot_max_s"]:
        p.append(f"boot: {boot_s}s, more than {limits['boot_max_s']}s")
    m = STATIC_RX.search(text)
    static = None
    if not m and "BOOTSTATIC" in twins:
        static = f"reused run {twins['BOOTSTATIC']['run']}"  # proved by its twin on this tree (reuse_lines passed)
    elif not m:
        p.append("boot: no 'BOOT-STATIC steps=' line")
    else:
        steps, done, sred = map(int, m.groups())
        static = f"{done}/{steps}"
        if done != steps or sred:
            p.append(f"boot: static steps {done} of {steps} ran, {sred} red")
    units = [int(x) for x in UNITS_RX.findall(text)]
    if mode == "main":
        pass  # main's own run has no base job: its units were counted on the release run of the same tree
    elif not units and "UNIT" in twins:
        pass  # the unit tests ran on a twin of this tree (reuse_lines passed): its count is that run's
    elif not units:
        p.append("boot: no 'BASE-EVIDENCE testcases=' line")
    elif limits.get("min_units") is not None and max(units) < limits["min_units"]:
        p.append(f"boot: {max(units)} unit testcases, fewer than {limits['min_units']}")
    m = OPCOV_RX.search(text)
    op_new = int(m.group(1)) if m else None
    if op_new is None:
        p.append("boot: no 'op_coverage: ... NEW n' line")
    elif op_new:
        p.append(f"boot: op_coverage NEW {op_new}, not 0")
    m = SHORT_RX.search(text)
    if ev.get("short"):
        if not m:
            p.append("boot: no 'SHORT-RELEASE' line for a short release")
        elif m.group(1) != "yes":
            p.append("boot: SHORT-RELEASE no, but the release goes short")

    integ_tests = None
    if need.get("integ", (False,))[0]:
        ip, integ_tests = integ_problems(ev.get("integ"), boot.get("own_lines") or boot.get("lines") or [])
        p += ip

    source = need.get("ticket", (True, None))[1]  # None: unknown form, any record is read (and the form is red anyway)
    rows = ev.get("ticket") or []
    if source == "traced":  # 12-24 A1: per check, the traced ci record when it stands, else the laptop's
        recs, where_of = {}, {}
        for c in TICKET_CHECKS:
            ci_rows = [r for r in rows if r.get("check") == c and r.get("source", "ci") == "ci"]
            why = ("no ticket-checks record" if not ci_rows else f"{len(ci_rows)} ticket-checks records" if len(ci_rows) > 1
                   else ticket_run_problem(ci_rows[0], ev.get("sha")) or traced_problem(ci_rows[0], ev))
            if why is None:
                recs[c] = ci_rows[0]
                said.append(f"TICKET {c} from ci (traced): run {ci_rows[0].get('run')} attempt {ci_rows[0].get('attempt')}")
            else:
                lap = [r for r in rows if r.get("check") == c and r.get("source") == "laptop"]
                if lap:
                    recs[c] = lap[-1] if len(lap) == 1 else None
                where_of[c] = f" from the laptop ticket (no CI source: {why})"
                said.append(f"TICKET {c} from the laptop: no CI source: {why}")
                if len(lap) > 1:
                    p.append(f"ticket: {len(lap)} laptop records of {c}")
    else:
        recs = {r.get("check"): r for r in rows if source is None or r.get("source", "ci") == source}
        where_of = {}
    where = {"laptop": " from the laptop ticket", "ci": " from a ticket-checks run"}.get(source, "")
    for c in TICKET_CHECKS:
        r = recs.get(c)
        if not r:
            p.append(f"ticket: no {c} record{where_of.get(c, where)}")
        elif r.get("sha") != ev.get("sha"):
            p.append(f"ticket: {c} record is for {str(r.get('sha'))[:9]}, not {str(ev.get('sha'))[:9]}")
        elif r.get("source", "ci") == "ci" and ticket_run_problem(r, ev.get("sha")):
            p.append(f"ticket: {c} {ticket_run_problem(r, ev.get('sha'))}")
        elif r.get("ok") is not True:
            p.append(f"ticket: {c} red: {str(r.get('line'))[:200]}")
    # The run's ending must agree with its records (the hook's from_ci): success = every record ok, failure = a red one.
    ci = [recs[c] for c in TICKET_CHECKS if c in recs and recs[c].get("source", "ci") == "ci"]
    if ci and (ci[0].get("run_conclusion") == "success") != all(r.get("ok") is True for r in ci):
        p.append(f"ticket: run {ci[0].get('run')} ended {ci[0].get('run_conclusion')}, which does not match its records")

    tests = sum(t for t, _ in ran.values())
    counted = len(want & set(ran))
    stats = (f"sha={str(ev.get('sha'))[:9]} classes={counted}/{len(want)} exceptions={len(exceptions)} tests={tests} "
             f"strict={jobs_ok}/{jobs_all} boot={boot_s}s static={static} units={max(units) if units else None} "
             f"op_new={op_new} mode={mode} form={f['kind'] if f else None} integ_tests={integ_tests}")
    if mode == "affected":  # where the classes came from; every other plan's line is as before
        stats += f" affected={len(want & set(ran_classes(affected)))}/{affected[0]['run'] if affected else None}"
    line = f"RELEASE-COUNT {'ok' if not p else 'red'} {stats}" + (f" problems={len(p)}" if p else "")
    return not p, line, p, said


def main(argv):
    if len(argv) != 1:
        print(__doc__)
        return 2
    with open(argv[0], encoding="utf-8") as f:
        ev = json.load(f)
    ok, line, problems, said = count_all(ev)
    print(line)  # first: the release-count status takes its description from it
    for x in said:
        print("  " + x)
    for x in problems:
        print("  - " + x)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
