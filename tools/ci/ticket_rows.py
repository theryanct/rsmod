#!/usr/bin/env python3
"""Ticket rows on a runner (route A, 12-24): the laptop ticket's reading rows, run on GitHub the way the laptop runs
them, so the laptop no longer runs them itself. It still downloads the focused XML: its test and failure counts come
from there, and no record here carries them.

    python3 -I <main's copy>/tools/ci/ticket_rows.py run --release DIR --xml DIR --out DIR [--rows a,b,...]

WHO JUDGES: the release's OWN tools in the release's own checkout, the same commands the laptop hook runs
(full_run_gate.py check_qh / check_tool / check_part_tests / check_batch), from the same working directory. That is the
laptop's judge, byte for byte, so nothing changes in how a release is judged. Main's copy could not stand in: these
tools find the tree they judge from their own __file__, so run from main's checkout they would judge main.

WHO RECORDS: this driver, from MAIN's checkout. The hook takes a record only when the driver's blob in it is main's and
focused-integ.yml on the release is main's. Each row's verdict is the exit code and output this driver captured itself;
the records go to --out, outside the release checkout. The hook parses them with its own check functions.

WHAT A HOSTILE CHECKER COULD STILL DO (written down for the security reviewer, 12-24): a release's tool runs in the same
job, as the same user, before the records are uploaded. It could change files this driver reads later (the trace files,
the records already written) and the job's other files. That is the trust the laptop gives the same tools today, where
they run as the owner with more access. The job holds a read-only token and no secret (focused-integ.yml pins that).

THE TRACE: each row runs under strace with file_trace.STRACE_ARGS (-f -y --seccomp-bpf, the %file and %process calls
and fchdir), in its own session (ticket_checks._run): a row that
times out is killed with its whole process group, and every row after it says trace none (its processes may have lived on
beside them). A path the row touched
outside the release checkout, the XML, the out folder and the runner's system folders means the laptop's run could
differ (its home, its live checkout, its Wiki cache): the record lists it and the hook runs that row on the laptop. Fails
closed: no strace, no trace file, a cut trace, a process that never ended, a place it can't name = `trace: none`, laptop.
The rule is file_trace.py's (12-24: the ticket's checks and these rows have one reader, not two), and so is what it is:
a DIFFERENCE DETECTOR for honest tools (a tool that needs something only the laptop has), not a containment of a hostile
one; what it does not bound is written in file_trace.py.

TIME: each row gets the hook's own limit for it (LIMITS, the laptop's values before its SLOW factor), and all the rows
together at most BUDGET, inside focused-integ.yml's 20 minute job: a row that would start with less than MIN_ROW
seconds left is not run, and its record says so (trace none: the laptop runs it). Every record is written as its row
ends, so a job cut short still leaves the rows before it."""
import argparse
import hashlib
import json
import os
import platform
import shutil
import subprocess
import sys
import time

SELF = "tools/ci/ticket_rows.py"
XML = "XML"  # the placeholder the hook writes too: the folder of the focused run's JUnit XML

# The hook's commands, argument for argument (full_run_gate.py CHECKS, check_qh, check_part_tests, check_batch). The
# hook writes qh's --out into its copy of the release; here that is the release checkout, the same place.
ROWS = {
    "qh_static": ["tools/quest-check/qh_semantic.py", "--out", "qh-static.tsv"],
    "qh_semantic": ["tools/quest-check/qh_semantic.py", "--trace", XML, "--out", "qh.tsv"],
    "stage_invisible": ["tools/ci/stage_invisible.py", XML],
    "step_invisible": ["tools/ci/step_invisible.py", XML],
    "textshots": ["tools/ci/textshots.py", XML, "--out", "textshots-out"],
    "part_tests": ["tools/ci/part_tests.py", "origin/main"],
    "batch": ["tools/ci/affected_tests.py", "origin/main"],
}
NEEDS_XML = sorted(n for n, a in ROWS.items() if XML in a)
# The hook's limits (full_run_gate.py check_qh and check_tool 300 s, check_batch 120 s; the laptop multiplies them by
# SLOW = 3), in seconds, and the rows' budget inside the job's 20 minutes (its checkouts and download come first).
LIMITS = {"qh_static": 300, "qh_semantic": 300, "stage_invisible": 300, "step_invisible": 300, "textshots": 300,
          "part_tests": 300, "batch": 120}
BUDGET = 900
MIN_ROW = 10
KEEP = 20000  # characters of stdout and of stderr kept per row: the LAST ones (the hook reads the last line and named
#               counts); stdout_chars / stderr_chars and `cut` say when a row printed more, so a reader that needs the
#               first line (the batch row's mode=) can refuse a cut record instead of misreading it (12-24 review S1)

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import file_trace  # noqa: E402  main's one trace reader (12-24 A1), beside this driver
import ticket_checks  # noqa: E402  its record fields (every outside path, no cap, each with its first trace line)
READERS = ("file_trace.py", "ticket_checks.py")


def argv(name, xml):
    return [xml if a == XML else a for a in ROWS[name]]


def read_trace(text, cwd, roots, home, path_dirs, rc):
    """(whole, [what could differ]): file_trace's rule, the one the ticket's checks are judged by (12-24: one reader)."""
    return file_trace.read_trace(text, cwd, roots, home, path_dirs, rc)


def blob(path):
    with open(path, "rb") as f:
        data = f.read()
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()


def git(root, *a):
    r = subprocess.run(["git", *a], cwd=root, capture_output=True, text=True)
    return r.stdout.strip() if r.returncode == 0 else ""


def not_run(name, why):
    """The record of a row this driver did not start (the budget spent): trace none, so the laptop runs it."""
    return dict({"check": name, "cmd": ["python", "-I", *ROWS[name]], "rc": None, "stdout": "", "stderr": why,
                 "stdout_chars": 0, "stderr_chars": len(why), "cut": False, "seconds": 0.0},
                **ticket_checks.trace_fields("", False, [f"(not run: {why})"]))


def run_row(name, release, xml, out, strace, links, after=None, run=None, timeout=None):
    """The record of one row: what it printed, its exit code, and whether its run could differ on the laptop.
    after: the row before it that timed out, or None. A timed-out row's processes may have lived on beside the rows
    after it, whose traces cannot show another process's writes: those rows say trace none (A1's rule in ticket_checks).
    timeout: seconds, at most the row's LIMITS (default)."""
    limit = LIMITS[name] if timeout is None else min(timeout, LIMITS[name])
    cmd = [sys.executable, "-I", *argv(name, xml)]
    # The row's env is ticket_checks._run's: no GIT_ variable (as the hook's _run), plus traced_env (no home
    # site-packages; the job summary goes to a file of the row's own). Its PATH places the trace's program lookups.
    env = os.environ
    trace = os.path.join(out, f"{name}.trace")
    if os.path.lexists(trace):  # a trace already there is never read as this run's (12-24 review S2)
        os.remove(trace)
    t0 = time.time()
    try:
        # ticket_checks._run: its own session, and a timeout kills the whole process group (strace and what it traced),
        # as the laptop's _run kills the tree (12-24 A2 review B3).
        p = (run or ticket_checks._run)([strace, *file_trace.STRACE_ARGS, "-o", trace, *cmd] if strace else cmd,
                                        cwd=release, timeout=limit, extra=ticket_checks.traced_env())
        rc, so, se = p.returncode, p.stdout, p.stderr
    except subprocess.TimeoutExpired:
        rc, so, se = None, "", f"timed out after {limit} s"
    secs = round(time.time() - t0, 1)
    text = ""
    if after:
        whole, outside = False, [f"(the {after} row before it timed out)"]
    elif links:
        whole, outside = False, ["(the release holds a symbolic link: what it points at can differ)"]
    elif not strace:
        whole, outside = False, ["(no strace on this runner)"]
    elif rc is None or not os.path.isfile(trace):
        whole, outside = False, ["(no trace)"]
    else:
        with open(trace, encoding="utf-8", errors="replace") as f:
            text = f.read()
        path_dirs = {os.path.normpath(d) for d in env.get("PATH", "").split(os.pathsep) if d}
        whole, outside = read_trace(text, release, [release, xml, out], os.path.expanduser("~"), path_dirs, rc)
    so, se = so or "", se or ""
    return dict({"check": name, "cmd": ["python", "-I", *ROWS[name]], "rc": rc, "stdout": so[-KEEP:], "stderr": se[-KEEP:],
                 "stdout_chars": len(so), "stderr_chars": len(se), "cut": len(so) > KEEP or len(se) > KEEP,
                 "seconds": secs}, **ticket_checks.trace_fields(text, whole, outside))


def main(args):
    ap = argparse.ArgumentParser()
    ap.add_argument("what", choices=["run"])
    ap.add_argument("--release", required=True)
    ap.add_argument("--xml", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--rows", default=",".join(ROWS))
    a = ap.parse_args(args)
    rows = [r for r in a.rows.split(",") if r]
    if not rows or any(r not in ROWS for r in rows) or len(set(rows)) != len(rows):
        print(f"TICKET-ROWS refused: rows {rows} (known: {', '.join(ROWS)})")
        return 2
    release, xml, out = (os.path.normpath(os.path.abspath(x)) for x in (a.release, a.xml, a.out))
    for d in (xml, out):
        if d == release or d.startswith(release + os.sep) or release.startswith(d + os.sep):
            print(f"TICKET-ROWS refused: {d} and the release checkout overlap")
            return 2
    if any(n in NEEDS_XML for n in rows) and not any(f.startswith("TEST-") and f.endswith(".xml")
                                                    for _, _, fs in os.walk(xml) for f in fs):
        print("TICKET-ROWS refused: no TEST-*.xml under --xml")
        return 2
    os.makedirs(out, exist_ok=True)
    tree = subprocess.run(["git", "ls-tree", "-r", "HEAD"], cwd=release, capture_output=True, text=True)
    links = tree.returncode != 0 or any(x.startswith("120000 ") for x in tree.stdout.splitlines())
    common = {"sha": git(release, "rev-parse", "HEAD"), "tree": git(release, "rev-parse", "HEAD^{tree}"),
              "main": git(release, "rev-parse", "origin/main"), "base": git(release, "merge-base", "origin/main", "HEAD"),
              "run": int(os.environ.get("GITHUB_RUN_ID") or 0), "attempt": int(os.environ.get("GITHUB_RUN_ATTEMPT") or 0),
              "driver": blob(os.path.abspath(__file__)), "python": platform.python_version(), "platform": sys.platform,
              # what judged beside the driver: the hook takes a record only when each blob is main's too (12-24)
              "readers": {f"tools/ci/{n}": blob(os.path.join(HERE, n)) for n in READERS}}
    common["xml_folders"] = sorted(d for d in os.listdir(xml) if os.path.isdir(os.path.join(xml, d)))
    # The interruption row is the hook's own Python over the XML (check_interruption): its input, read here by this
    # driver before any tool of the release runs, so the hook judges it without downloading the XML itself.
    reports = []
    for dp, _, fns in sorted(os.walk(xml)):
        for fn in sorted(fns):
            if fn.startswith("TEST-") and fn.endswith(".InterruptionTest.xml"):
                with open(os.path.join(dp, fn), encoding="utf-8", errors="replace") as f:
                    reports.append(f.read())
    with open(os.path.join(out, "interruption.json"), "w", encoding="utf-8", newline="\n") as f:
        json.dump(dict(common, check="interruption", reports=reports, trace="driver", outside=[]), f, indent=1, sort_keys=True)
    strace = shutil.which("strace")
    recs, timed_out, t0 = {}, None, time.time()
    for n in rows:
        left = BUDGET - (time.time() - t0)
        if left < MIN_ROW:
            recs[n] = dict(common, **not_run(n, f"the rows' time budget ({BUDGET} s) is spent"))
        else:
            recs[n] = dict(common, **run_row(n, release, xml, out, strace, links, after=timed_out, timeout=left))
        if recs[n]["rc"] is None and timed_out is None:
            timed_out = n
        with open(os.path.join(out, f"{n}.json"), "w", encoding="utf-8", newline="\n") as f:
            json.dump(recs[n], f, indent=1, sort_keys=True)
    for n, r in recs.items():
        last = (r["stdout"].strip().splitlines() or [""])[-1][:160]
        print(f"TICKET-ROW {n} rc={r['rc']} {r['seconds']}s trace={r['trace']} outside={len(r['outside'])} {last}")
        for x in r["outside"][:5]:
            print(f"  outside: {x[:200]}")
    ok = sum(r["trace"] == "whole" and not r["outside"] for r in recs.values())
    print(f"TICKET-ROWS rows={len(recs)} same_as_laptop={ok} sha={common['sha'][:9]}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
