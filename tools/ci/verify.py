#!/usr/bin/env python3
"""Check record for one commit (trust pyramid #8, 2026-12-10): run on the laptop for an integ head.

    python3 tools/ci/verify.py [sha]          (default HEAD; base origin/main)

Maps the diff to feature rows (tools/ci/features.toml + one generated row per touched quest package),
decides each row from CI evidence for THIS sha, never from exit codes alone:
  ci-run   the workflow's latest run on the sha concluded success AND every signal line is in its log
  junit    every test class of the row ran (>= 1 testcase) with 0 failures in the sha's Integration XML
and writes evidence files (~/.claude/checks/evidence/theryanct_rsmod/<sha12>/<row>.log) plus the
`checks` section of ~/.claude/checks/theryanct_rsmod/<sha>.json (check_record.write_section), which
the merge gate reads. Exit 1 when any row fails. Read-only on the repo; downloads CI artifacts only.
"""
import fnmatch
import glob
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import tomllib
import xml.etree.ElementTree as ET

REPO = "theryanct/rsmod"
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(os.path.expanduser("~"), ".claude", "hooks"))
import affected_tests as at  # noqa: E402
import check_record  # noqa: E402


def sh(*a, check=True):
    r = subprocess.run(a, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode != 0:
        raise RuntimeError(f"{' '.join(a[:4])}: {r.stderr.strip()[:300]}")
    return r.stdout


def latest_run(sha, workflow):
    out = sh("gh", "run", "list", "-R", REPO, "--commit", sha, "--workflow", workflow, "-L", "1",
             "--json", "databaseId,conclusion,status,event")
    runs = json.loads(out or "[]")
    return runs[0] if runs else None


def it_xml(sha, run_id, tmp):
    d = os.path.join(tmp, "xml")
    if not os.path.isdir(d):
        sh("gh", "run", "download", str(run_id), "-R", REPO, "-n", f"junit-xml-{sha}", "-D", d, check=False)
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


def main(argv):
    sha = sh("git", "rev-parse", argv[0] if argv else "HEAD").strip()
    base = sh("git", "merge-base", "origin/main", sha).strip()
    paths = sorted(p for p in sh("git", "diff", "--name-only", base, sha).splitlines() if p)
    fmap = tomllib.load(open(os.path.join(HERE, "features.toml"), "rb"))["feature"]
    rows = {n: f for n, f in fmap.items() if any(fnmatch.fnmatch(p, g) for p in paths for g in f["paths"])}
    # Generated row: the same selection Batch boot runs (tools/ci/affected_tests.py, one map), so a
    # narrowed QuestList/spawn change, closure and name-hit classes all get checked. mode=full selects
    # nothing here: the integration row (the whole suite) covers it.
    sel = subprocess.run([sys.executable, "-I", os.path.join(HERE, "affected_tests.py"), base],
                         capture_output=True, text=True).stdout.splitlines()[:1]
    tests = set()
    if os.path.exists(at.OUT) and sel and not sel[0].startswith("mode=full"):
        for line in open(at.OUT, encoding="utf-8"):
            parts = line.split()
            tests.update(parts[k + 1].strip("*").split(".")[-1] for k, w in enumerate(parts[:-1]) if w == "--tests")
    if tests:
        rows["selected-tests"] = {"check": "junit", "tests": sorted(tests)}
    evdir = os.path.join(os.path.expanduser("~"), ".claude", "checks", "evidence", REPO.replace("/", "_"), sha[:12])
    os.makedirs(evdir, exist_ok=True)
    tmp = tempfile.mkdtemp(prefix="verify-")
    logs, results = {}, []
    try:
        it = latest_run(sha, "nightly-ci.yml")
        for name, f in rows.items():
            t0, ev = time.time(), os.path.join(evdir, f"{name.replace(':', '_')}.log")
            lines, status, detail = [], "fail", ""
            if f["check"] == "ci-run":
                run = latest_run(sha, f["workflow"])
                if not run:
                    detail = f"no {f['workflow']} run on {sha[:9]}"
                else:
                    rid = run["databaseId"]
                    if rid not in logs:
                        logs[rid] = sh("gh", "run", "view", str(rid), "-R", REPO, "--log", check=False)
                    found = {s: next((l.split("Z ", 1)[-1] for l in logs[rid].splitlines()
                                      if any(x in l for x in s.split("|")) and "echo" not in l), None)
                             for s in f["signals"]}
                    lines = [f"run {rid} {f['workflow']} event={run['event']} conclusion={run['conclusion']}"]
                    lines += [f"{s!r}: {v}" for s, v in found.items()]
                    missing = [s for s, v in found.items() if v is None]
                    ok = run["conclusion"] == "success" and not missing
                    status = "pass" if ok else "fail"
                    detail = f"run {rid} {run['conclusion']}" + (f"; missing signal(s) {missing}" if missing else "")
            elif f["check"] == "junit":
                if not it or it["conclusion"] != "success":
                    detail = f"Integration on {sha[:9]}: {it and it['conclusion'] or 'no run'}"
                else:
                    counts = it_xml(sha, it["databaseId"], tmp)
                    # A selected helper class (a test file's non-test class, e.g. CompletionVarsDeps) has
                    # no testcases of its own; every *Test class must have run.
                    bad = [c for c in f["tests"] if (c.endswith("Test") and counts.get(c, (0, 0))[0] < 1)
                           or counts.get(c, (0, 0))[1] > 0]
                    lines = [f"{c}: tests={counts.get(c, (0, 0))[0]} failures={counts.get(c, (0, 0))[1]}" for c in f["tests"]]
                    status = "pass" if not bad else "fail"
                    detail = f"{len(f['tests'])} class(es)" + (f"; not run/red: {bad}" if bad else "")
            open(ev, "w", encoding="utf-8").write("\n".join(lines + [f"status={status} {detail}"]) + "\n")
            results.append({"feature": name, "status": status, "detail": detail,
                            "evidence": [ev], "seconds": round(time.time() - t0, 1)})
            print(f"{status.upper():4} {name}: {detail}")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    rec = check_record.write_section(REPO, sha, "checks", {"touched": sorted(rows), "results": results,
                                                         "mode": "diff", "base": base, "paths": paths})
    print("record:", rec)
    return 0 if all(r["status"] == "pass" for r in results) else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
