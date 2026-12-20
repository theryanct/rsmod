#!/usr/bin/env python3
"""The daily full run on main, as the safety net of releases that run only the tests they touch (Ryan 2026-12-19).

rule(...), used by release_plan.py for a release (integ/**):
  - the newest finished daily run with test results is green: nothing to add
  - it is red: its failed tests run in every release until a daily run is green, so only a release with the fix gets through
  - it is red although every test passed (a report check): everything runs
  - no finished daily run with results in the last 48 hours: everything runs
A daily run that broke without test results (download, runner) says nothing about the game, so the one before it counts.
Any full run on main counts, also one started by hand.

  daily.py missed <failures.tsv> <results root>   after a red daily run: for each failed class, which of the last merges had
       not picked it, the files they changed, and the row for must_pick.tsv. Checks out those merges: CI only.
"""
import datetime
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = "theryanct/rsmod"
MAX_AGE_H = 48
MERGES = 12  # how many merges back `missed` looks


def failed_classes(root):
    """{(module, class)} with a failure or error in the JUnit XML below root, or None when there are no results at all."""
    bad, seen = set(), 0
    for dp, _, fns in os.walk(root):
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml"):
                seen += 1
                module = os.path.relpath(dp, root).replace(os.sep, "/").split("/build/")[0]
                cls = fn[len("TEST-"):-len(".xml")]
                try:
                    suite = ET.parse(os.path.join(dp, fn)).getroot()
                    cls = suite.get("name") or cls
                    if not int(suite.get("failures", 0)) + int(suite.get("errors", 0)):
                        continue
                except ET.ParseError:
                    pass  # a result file cut off in the middle: that class did not finish
                bad.add((module, cls.split("$")[0]))
    return bad if seen else None


def rule(runs, now, failed):
    """-> ("ok", text, []) | ("add", text, [(module, class)]) | ("full", text, []).
    runs: newest first, {databaseId, status, conclusion, updatedAt}; failed(run) -> (failed_classes of its results, how many
    test files left no result at all)."""
    for r in runs:
        if r["status"] != "completed":
            continue
        age = (now - datetime.datetime.fromisoformat(r["updatedAt"].replace("Z", "+00:00"))).total_seconds() / 3600
        if age > MAX_AGE_H:
            break
        name = f"daily run {r['databaseId']}, {age:.0f} h ago"
        if r["conclusion"] == "success":
            return "ok", f"{name}, was green", []
        bad, lost = failed(r)
        if bad is not None and lost:
            return "full", f"{name}, was red and {lost} test file(s) left no result, so nobody knows what they would say", []
        if bad is None:
            print(f"  {name}, broke without test results: the one before it counts")
            continue
        if not bad:
            return "full", f"{name}, was red though every test passed: a report check failed", []
        return "add", f"{name}, was red: its {len(bad)} failed class(es) run until a daily run is green", sorted(bad)
    return "full", f"no finished daily run on main with test results in the last {MAX_AGE_H} hours", []


def gh(*args):
    return subprocess.run(["gh", *args], capture_output=True, text=True, encoding="utf-8", errors="replace")


def fetch():
    """rule() on GitHub's own runs. If GitHub can't be asked, everything runs."""
    r = gh("run", "list", "-R", REPO, "--workflow", "nightly-ci.yml", "--branch", "main", "-L", "20",
           "--json", "databaseId,status,conclusion,updatedAt,headSha")
    if r.returncode:
        return "full", "the daily runs could not be read from GitHub: " + r.stderr.strip()[:150], []

    def failed(run):
        tmp = tempfile.mkdtemp(prefix="daily-")
        try:
            gh("run", "download", str(run["databaseId"]), "-R", REPO, "-n", f"junit-xml-{run['headSha']}-{run['databaseId']}", "-D", tmp)
            gh("run", "download", str(run["databaseId"]), "-R", REPO, "-n", f"integ-report-{run['headSha']}-{run['databaseId']}", "-D", tmp)
            lost = 1  # no evidence table = nobody checked
            if os.path.exists(os.path.join(tmp, "evidence.tsv")):
                with open(os.path.join(tmp, "evidence.tsv"), encoding="utf-8") as f:
                    lost = sum(x.split("\t")[2] in ("MISSING", "EMPTY") for x in list(f)[1:])
            return failed_classes(tmp), lost
        finally:
            shutil.rmtree(tmp, ignore_errors=True)
    return rule(json.loads(r.stdout), datetime.datetime.now(datetime.timezone.utc), failed)


def missed_lines(classes, merges):
    """merges: [(title, mode, picked classes, changed files)], newest first. -> report lines."""
    out = []
    for module, cls in sorted(classes):
        not_picked = [m for m in merges if m[1] != "full" and cls not in m[2]]
        out.append(f"{cls} ({module})")
        if not not_picked:
            out.append(f"  every one of the last {len(merges)} merges ran it: no gap in the choice of tests")
        for title, _, _, files in not_picked:
            out.append(f"  not picked for {title}, which changed:")
            out += [f"    {f}" for f in files[:40]] + ([f"    and {len(files) - 40} more"] if len(files) > 40 else [])
        if not_picked:
            out.append("  add the file that broke it to tools/ci/must_pick.tsv:")
            out.append(f"    <path>\t{cls}\t<this run: what broke>")
    return out


def missed(root):
    classes = failed_classes(root) or set()
    if not classes:
        print("DAILY-MISSED no failed test")
        return 0

    def git(*a):
        return subprocess.run(["git", *a], capture_output=True, text=True, check=True, encoding="utf-8", errors="replace").stdout
    tools, head, merges = tempfile.mkdtemp(prefix="choice-"), git("rev-parse", "HEAD").strip(), []
    shutil.copytree(HERE, os.path.join(tools, "ci"))
    try:
        for line in git("log", "--first-parent", f"-{MERGES}", "--format=%H %s", head).splitlines():
            sha, title = line.split(" ", 1)
            git("checkout", "-q", "--detach", sha)
            r = subprocess.run([sys.executable, "-I", os.path.join(tools, "ci", "affected_tests.py"), sha + "^"], capture_output=True, text=True)
            mode = re.match(r"mode=(\w+)", r.stdout)
            with open(".data/ci/selection.tsv", encoding="utf-8") as f:
                picked = {x.split("\t")[1] for x in f if x.count("\t") == 2}
            merges.append((title, mode.group(1) if mode else "?", picked, git("diff", "--name-only", sha + "^", sha).splitlines()))
    finally:
        git("checkout", "-q", "--detach", head)
        shutil.rmtree(tools, ignore_errors=True)
    print("DAILY-MISSED which merge had not picked the failed tests")
    print("\n".join(missed_lines(classes, merges)))
    return 0


if __name__ == "__main__":
    if sys.argv[1:2] == ["missed"] and len(sys.argv) == 3:
        sys.exit(missed(sys.argv[2]))
    print(__doc__)
    sys.exit(2)
