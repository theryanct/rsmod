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
Every problem is listed (never only the first). Anything missing or unreadable is a problem: the count fails closed.
"""
import json
import re
import sys

TICKET_CHECKS = ("op_new", "content_steps")
BOOT_RX = re.compile(r"BOOT OK after (\d+)s")
STATIC_RX = re.compile(r"BOOT-STATIC steps=(\d+) ran=(\d+) red=(\d+)")
UNITS_RX = re.compile(r"BASE-EVIDENCE (?:unit )?testcases=(\d+)")
OPCOV_RX = re.compile(r"op_coverage: \d+ gaps.*\bNEW (\d+)")
SHORT_RX = re.compile(r"SHORT-RELEASE (yes|no)")
MODE_RX = re.compile(r"RAIL-GATE scope=\S+ .*\bmode=(\S+)")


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


def count(ev):
    """-> (ok, verdict line, [problems])."""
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

    focused = ev.get("focused") or []
    if not focused:
        p.append("focused: no run")
    for run in focused:
        p += run_problems("focused", run, tree)
    ran = ran_classes(focused)
    missing = sorted(want - set(ran) - set(exceptions))
    empty = sorted(c for c in want if c in ran and ran[c][0] == 0 and c not in exceptions)
    red = sorted(c for c in ran if ran[c][1])
    if missing:
        p.append(f"focused: {len(missing)} selected class(es) never ran: {missing}")
    if empty:
        p.append(f"focused: {len(empty)} class(es) ran no test: {empty}")
    if red:
        p.append(f"focused: {len(red)} class(es) red: {red}")  # an exception never covers red

    strict = ev.get("strict") or []
    if not strict:
        p.append("strict: no run")
    jobs_ok = jobs_all = 0
    for run in strict:
        p += run_problems("strict", run, tree)
        jobs = run.get("jobs") or []
        if not jobs:
            p.append(f"strict {run.get('run', '?')}: no jobs")
        jobs_all += len(jobs)
        jobs_ok += sum(j.get("conclusion") == "success" for j in jobs)
        bad = [j.get("name") for j in jobs if j.get("conclusion") != "success"]
        if bad:
            p.append(f"strict {run.get('run', '?')}: jobs not green: {bad}")

    boot = ev.get("boot") or {}
    p += run_problems("boot", boot, tree)
    text = "\n".join(boot.get("lines") or [])
    limits = ev.get("limits") or {}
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
    if not m:
        p.append("boot: no 'BOOT-STATIC steps=' line")
    else:
        steps, done, sred = map(int, m.groups())
        static = f"{done}/{steps}"
        if done != steps or sred:
            p.append(f"boot: static steps {done} of {steps} ran, {sred} red")
    m = MODE_RX.search(text)
    mode = m.group(1) if m else None
    units = [int(x) for x in UNITS_RX.findall(text)]
    if mode == "main":
        pass  # main's own run has no base job: its units were counted on the release run of the same tree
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

    recs = {r.get("check"): r for r in ev.get("ticket") or []}
    for c in TICKET_CHECKS:
        r = recs.get(c)
        if not r:
            p.append(f"ticket: no {c} record")
        elif r.get("sha") != ev.get("sha"):
            p.append(f"ticket: {c} record is for {str(r.get('sha'))[:9]}, not {str(ev.get('sha'))[:9]}")
        elif r.get("ok") is not True:
            p.append(f"ticket: {c} red: {str(r.get('line'))[:200]}")

    tests = sum(t for t, _ in ran.values())
    counted = len(want & set(ran))
    stats = (f"sha={str(ev.get('sha'))[:9]} classes={counted}/{len(want)} exceptions={len(exceptions)} tests={tests} "
             f"strict={jobs_ok}/{jobs_all} boot={boot_s}s static={static} units={max(units) if units else None} "
             f"op_new={op_new} mode={mode}")
    line = f"RELEASE-COUNT {'ok' if not p else 'red'} {stats}" + (f" problems={len(p)}" if p else "")
    return not p, line, p


def main(argv):
    if len(argv) != 1:
        print(__doc__)
        return 2
    with open(argv[0], encoding="utf-8") as f:
        ev = json.load(f)
    ok, line, problems = count(ev)
    print(line)
    for x in problems:
        print("  - " + x)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
