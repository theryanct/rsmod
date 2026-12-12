#!/usr/bin/env python3
"""Check record for one commit (trust pyramid #8, 2026-12-10; R1 gate evidence, 2026-12-11).

    python3 tools/ci/verify.py [sha]          (default HEAD; base origin/main)

Run it from a clean checkout OF that sha (affected_tests.py reads the working tree).

Maps the diff to feature rows (tools/ci/features.toml + generated rows) and decides each row from CI
evidence for THIS sha, never from exit codes alone. One source for every worker head: the sha's
Batch boot push run (a dispatched run does not attach to the PR, so it never counts).
  test-mode   the mode Batch boot computed (boot log `mode=...`) equals the one recomputed here
  ci-run      the run concluded success, the row's jobs succeeded, every signal line is in their log
  junit       every test class of the row ran (>= 1 testcase) with 0 failures, in this run's XML
Per mode (worker branches):
  full        integration + quest-spawns read the run's `full / *` jobs, both signals from their log,
              and the run's junit-xml-<sha>-<run id> artifact (every integration test file ran).
  affected    selected-tests (+ quest-spawns if touched) read boot's junit-affected-<sha>-<run id>;
              no integration row (the full suite did not run, so its signals are not claimed).
  none        no test rows; the record carries mode=none and the file list.
Bundles (integ/**) and main: integration still reads the sha's nightly-ci push run until R0b moves
the shards into Batch boot.
Writes evidence files (~/.claude/checks/evidence/theryanct_rsmod/<sha12>/<row>.log) plus the `checks`
section of ~/.claude/checks/theryanct_rsmod/<sha>.json (check_record.write_section), which the merge
gate reads. Exit 1 when any row fails. Read-only on the repo; downloads CI artifacts only.
"""
import fnmatch
import glob
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import tomllib
import xml.etree.ElementTree as ET
from contextlib import redirect_stdout

REPO = "theryanct/rsmod"
BB = "batch-boot.yml"
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(os.path.expanduser("~"), ".claude", "hooks"))
import affected_tests as at  # noqa: E402
import check_record  # noqa: E402
import integ_evidence  # noqa: E402

MODE_RX = re.compile(r"^mode=(full|affected|none)\b")
FULL_JOB = "full / "


def sh(*a, check=True):
    r = subprocess.run(a, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode != 0:
        raise RuntimeError(f"{' '.join(a[:4])}: {r.stderr.strip()[:300]}")
    return r.stdout


def latest_run(sha, workflow, event=None):
    args = ["gh", "run", "list", "-R", REPO, "--commit", sha, "--workflow", workflow, "-L", "1",
            "--json", "databaseId,conclusion,status,event,headBranch"]
    if event:
        args += ["--event", event]
    runs = json.loads(sh(*args) or "[]")
    return runs[0] if runs else None


class Run:
    """One workflow run: its jobs and its log, parsed as (job, text) with the timestamp cut."""

    def __init__(self, info):
        self.info, self.id = info, info["databaseId"]
        self._jobs = self._log = None

    @property
    def done(self):
        return self.info["status"] == "completed"

    def jobs(self):
        if self._jobs is None:
            out = sh("gh", "run", "view", str(self.id), "-R", REPO, "--json", "jobs")
            self._jobs = [(j["name"], j["conclusion"]) for j in json.loads(out)["jobs"]]
        return self._jobs

    def log(self):
        # Per job (latest attempt's job list): `gh run view --log` fails outright on a rerun run
        # ("log not found" for a job carried over from attempt 1), and rerun is the remedy for a bump.
        if self._log is None:
            self._log = []
            out = sh("gh", "run", "view", str(self.id), "-R", REPO, "--json", "jobs")
            for j in json.loads(out)["jobs"]:
                if j["conclusion"] == "skipped":
                    continue
                text = sh("gh", "api", f"repos/{REPO}/actions/jobs/{j['databaseId']}/logs", check=False)
                for line in text.splitlines():
                    line = line.lstrip("﻿")
                    self._log.append((j["name"], line.split("Z ", 1)[1] if "Z " in line[:40] else line))
        return self._log

    def mode(self):
        hits = [m.group(1) for j, t in self.log() if j == "boot" for m in [MODE_RX.match(t)] if m]
        return hits[-1] if hits else None

    def signals(self, signals, job=None):
        def match(s, t):
            return any(x in t for x in s.split("|")) and "echo" not in t
        return {s: next((t for j, t in self.log() if (job is None or j.startswith(job)) and match(s, t)), None)
                for s in signals}

    def xml(self, names, tmp):
        """First artifact of `names` that downloads with >= 1 TEST-*.xml -> (dir, name)."""
        for n in names:
            # Short dir names: module-path XML under a long one passes Windows' 260-char limit.
            d = os.path.join(tmp, f"x{abs(hash((self.id, n))) % 10**6}")
            if not os.path.isdir(d):
                sh("gh", "run", "download", str(self.id), "-R", REPO, "-n", n, "-D", d, check=False)
            if glob.glob(os.path.join(d, "**", "TEST-*.xml"), recursive=True):
                return d, n
        return None, None


def xml_counts(d):
    counts = {}
    for p in glob.glob(os.path.join(d, "**", "TEST-*.xml"), recursive=True):
        try:
            s = ET.parse(p).getroot()
        except ET.ParseError:
            continue
        cls = s.get("name", "").split(".")[-1]
        t, f = counts.get(cls, (0, 0))
        counts[cls] = (t + int(s.get("tests", 0)), f + int(s.get("failures", 0)) + int(s.get("errors", 0)))
    return counts


def junit_row(classes, d, name):
    counts = xml_counts(d)
    # A selected helper class (a test file's non-test class, e.g. CompletionVarsDeps) has no testcases
    # of its own; every *Test class must have run.
    bad = [c for c in classes if (c.endswith("Test") and counts.get(c, (0, 0))[0] < 1) or counts.get(c, (0, 0))[1] > 0]
    lines = [f"artifact {name}"] + [f"{c}: tests={counts.get(c, (0, 0))[0]} failures={counts.get(c, (0, 0))[1]}" for c in classes]
    return (not bad), lines, f"{len(classes)} class(es) from {name}" + (f"; not run/red: {bad}" if bad else "")


def full_suite(run, sha, signals, tmp):
    """Full mode: the run's `full / *` jobs, their signals, and the whole suite's XML."""
    jobs = [(n, c) for n, c in run.jobs() if n.startswith(FULL_JOB)]
    lines = [f"run {run.id} {BB} event={run.info['event']} conclusion={run.info['conclusion']}"]
    lines += [f"job {n}: {c}" for n, c in jobs]
    problems = []
    if run.info["conclusion"] != "success":
        problems.append(f"run {run.info['conclusion']}")
    if not any(n == FULL_JOB + "report" for n, _ in jobs) or len(jobs) < 2:
        problems.append(f"no `{FULL_JOB}*` shards + report jobs ({len(jobs)} found)")
    problems += [f"{n}={c}" for n, c in jobs if c != "success"]
    found = run.signals(signals, FULL_JOB)
    lines += [f"{s!r}: {v}" for s, v in found.items()]
    missing = [s for s, v in found.items() if v is None]
    if missing:
        problems.append(f"missing signal(s) {missing}")
    d, name = run.xml([f"junit-xml-{sha}-{run.id}", f"junit-xml-{sha}"], tmp)
    if not d:
        problems.append("no junit-xml artifact")
    else:
        counts = xml_counts(d)
        red = sorted(c for c, (_, f) in counts.items() if f)
        buf = io.StringIO()
        with redirect_stdout(buf):
            ev_rc = integ_evidence.main([d, "--out", os.path.join(tmp, "evidence.tsv")])
        summary = [l for l in buf.getvalue().splitlines() if l.startswith("integ-evidence:") or "MISSING" in l or "EMPTY" in l]
        lines += [f"artifact {name}: {len(counts)} classes, {sum(t for t, _ in counts.values())} testcases, red={red}"] + summary
        if red:
            problems.append(f"red classes {red[:5]}")
        if ev_rc:
            problems.append("integration test files without results (integ_evidence)")
    return (not problems), lines, (f"run {run.id} full suite" + (f": {'; '.join(problems)}" if problems else " green")), d, name


def main(argv):
    root = sh("git", "rev-parse", "--show-toplevel").strip()
    os.chdir(root)
    sha = sh("git", "rev-parse", argv[0] if argv else "HEAD").strip()
    if sha != sh("git", "rev-parse", "HEAD").strip() or sh("git", "status", "--porcelain", "--untracked-files=no").strip():
        print(f"verify.py: check out {sha[:9]} cleanly first (the mode is recomputed from the working tree)")
        return 2
    base = sh("git", "merge-base", "origin/main", sha).strip()
    paths = sorted(p for p in sh("git", "diff", "--name-only", base, sha).splitlines() if p)
    fmap = tomllib.load(open(os.path.join(HERE, "features.toml"), "rb"))["feature"]
    rows = {n: dict(f) for n, f in fmap.items() if any(fnmatch.fnmatch(p, g) for p in paths for g in f["paths"])}
    # Same selection Batch boot runs (one map): narrowed QuestList/spawn changes, closure and name-hit
    # classes. mode=full selects nothing here: the integration row (the whole suite) covers it.
    sel = subprocess.run([sys.executable, "-I", os.path.join(HERE, "affected_tests.py"), base],
                         capture_output=True, text=True).stdout.splitlines()[:1]
    m = MODE_RX.match(sel[0]) if sel else None
    local_mode = m.group(1) if m else "unknown"
    tests = set()
    if local_mode == "affected" and os.path.exists(at.OUT):
        for line in open(at.OUT, encoding="utf-8"):
            parts = line.split()
            tests.update(parts[k + 1].strip("*").split(".")[-1] for k, w in enumerate(parts[:-1]) if w == "--tests")
    if tests:
        rows["selected-tests"] = {"check": "junit", "tests": sorted(tests)}

    info = latest_run(sha, BB, "push")
    run = Run(info) if info else None
    branch = info["headBranch"] if info else ""
    bundle = branch == "main" or branch.startswith("integ/")
    ci_mode = run.mode() if run and run.done else None
    mode = "bundle" if bundle else (ci_mode or local_mode)
    if not bundle:
        rows["test-mode"] = {"check": "test-mode"}
        if mode != "full":
            rows.pop("integration", None)

    evdir = os.path.join(os.path.expanduser("~"), ".claude", "checks", "evidence", REPO.replace("/", "_"), sha[:12])
    os.makedirs(evdir, exist_ok=True)
    tmp = tempfile.mkdtemp(prefix="v-")
    results, full_cache, nightly = [], None, None
    try:
        for name, f in rows.items():
            t0, ev = time.time(), os.path.join(evdir, f"{name.replace(':', '_')}.log")
            lines, ok, detail = [], False, ""
            if not run:
                detail = f"no {BB} push run on {sha[:9]}"
            elif not run.done:
                detail = f"{BB} run {run.id} still {run.info['status']}"
            elif f["check"] == "test-mode":
                ok = ci_mode == local_mode
                lines = [f"run {run.id} branch={branch}", f"ci mode={ci_mode}", f"recomputed mode={local_mode}",
                         f"files ({len(paths)}):"] + [f"  {p}" for p in paths]
                detail = f"mode={local_mode}" if ok else f"CI mode {ci_mode} != recomputed {local_mode}"
            elif name == "integration" and mode == "full":
                full_cache = full_cache or full_suite(run, sha, f["signals"], tmp)
                ok, lines, detail = full_cache[:3]
            elif f["check"] == "ci-run" and name != "integration":
                found = run.signals(f["signals"], f.get("job"))
                lines = [f"run {run.id} {BB} event={run.info['event']} conclusion={run.info['conclusion']}"]
                lines += [f"{s!r}: {v}" for s, v in found.items()]
                missing = [s for s, v in found.items() if v is None]
                ok = run.info["conclusion"] == "success" and not missing
                detail = f"run {run.id} {run.info['conclusion']}" + (f"; missing signal(s) {missing}" if missing else "")
            elif f["check"] == "ci-run" or (f["check"] == "junit" and mode == "bundle"):
                # Bundles/main until R0b: the sha's separate nightly-ci push run.
                if nightly is None:
                    ni = latest_run(sha, "nightly-ci.yml")
                    nightly = Run(ni) if ni else False
                if not nightly or not nightly.done or nightly.info["conclusion"] != "success":
                    detail = f"Integration on {sha[:9]}: {nightly and (nightly.info['conclusion'] or nightly.info['status']) or 'no run'}"
                elif f["check"] == "ci-run":
                    found = nightly.signals(f["signals"])
                    lines = [f"run {nightly.id} nightly-ci.yml event={nightly.info['event']} conclusion=success"]
                    lines += [f"{s!r}: {v}" for s, v in found.items()]
                    missing = [s for s, v in found.items() if v is None]
                    ok = not missing
                    detail = f"run {nightly.id} success" + (f"; missing signal(s) {missing}" if missing else "")
                else:
                    d, an = nightly.xml([f"junit-xml-{sha}-{nightly.id}", f"junit-xml-{sha}"], tmp)
                    if d:
                        ok, lines, detail = junit_row(f["tests"], d, an)
                    else:
                        detail = f"no junit-xml artifact on nightly run {nightly.id}"
            elif f["check"] == "junit":
                if run.info["conclusion"] != "success":
                    detail = f"run {run.id} {run.info['conclusion']}"
                elif mode == "full":
                    full_cache = full_cache or full_suite(run, sha, fmap["integration"]["signals"], tmp)
                    d, an = full_cache[3:]
                    if d:
                        ok, lines, detail = junit_row(f["tests"], d, an)
                    else:
                        detail = f"no junit-xml artifact on run {run.id}"
                elif mode == "affected":
                    d, an = run.xml([f"junit-affected-{sha}-{run.id}"], tmp)
                    if not d:
                        # Interim (manager 12-11): until the first affected-mode head is proven green
                        # on boot's artifact, a hand-dispatched nightly-ci run on the sha still counts.
                        if nightly is None:
                            ni = latest_run(sha, "nightly-ci.yml")
                            nightly = Run(ni) if ni else False
                        if nightly and nightly.done and nightly.info["conclusion"] == "success":
                            d, an = nightly.xml([f"junit-xml-{sha}-{nightly.id}", f"junit-xml-{sha}"], tmp)
                            an = an and f"{an} (nightly-ci fallback, run {nightly.id})"
                    if d:
                        ok, lines, detail = junit_row(f["tests"], d, an)
                    else:
                        detail = f"no junit-affected artifact on run {run.id} (and no green nightly-ci fallback)"
                else:
                    detail = f"mode={mode}: no integration tests ran for this row"
            status = "pass" if ok else "fail"
            open(ev, "w", encoding="utf-8").write("\n".join(lines + [f"status={status} {detail}"]) + "\n")
            results.append({"feature": name, "status": status, "detail": detail,
                            "evidence": [ev], "seconds": round(time.time() - t0, 1)})
            print(f"{status.upper():4} {name}: {detail}")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    rec = check_record.write_section(REPO, sha, "checks", {
        "touched": sorted(rows), "results": results, "mode": "diff", "test_mode": mode,
        "ci_mode": ci_mode, "local_mode": local_mode, "run": run and run.id, "branch": branch,
        "base": base, "paths": paths})
    print(f"mode={mode} run={run and run.id} record: {rec}")
    return 0 if all(r["status"] == "pass" for r in results) else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
