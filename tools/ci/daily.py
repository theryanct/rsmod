#!/usr/bin/env python3
"""The daily full run on main, as the safety net of releases that run only the tests they touch (Ryan 2026-12-19).

rule(...), used by release_plan.py for a release (integ/**):
  - the newest finished daily run with test results is green: nothing to add
  - it is red: its failed tests run in every release until a daily run is green, so only a release with the fix gets through
  - it is red although every test passed (a report check): everything runs
  - no finished daily run with results in the last 48 hours: everything runs
A daily run that broke without test results (download, runner) says nothing about the game, so the one before it counts.
Any full run on main counts, also one started by hand.
A red daily also stops counting once a green FULL RELEASE RUN proves main's tree (12-25, owner's "fix those"): a Batch
boot run of this repo, created after the red daily, on a commit whose tree is main's current tree, judged by
full_count.judge (the release count's own reading: mode=full, every part once and green, RAN-ONCE problems=0,
rail-gate pass, no error annotation) and with FAILURES 0 in its report. full_proof() is that one rule; rule() here and
short_release's rule 4 both use it, and say which proof stood ("daily" or "full release run <id> on main's tree").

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
sys.path.insert(0, HERE)
import full_count  # noqa: E402  (judge: the one reading of a green full run)

REPO = "theryanct/rsmod"
MAX_AGE_H = 48
MERGES = 12  # how many merges back `missed` looks
FAILURES_0 = re.compile(r"FAILURES 0(?::.*)?")


def utc(t):
    return datetime.datetime.fromisoformat(t.replace("Z", "+00:00")) if t else None


def full_proof(main_tree, red, candidates, runs_of_sha, jobs_of, log_of, annotations_of, now):
    """Is main's tree proved green by a full release run newer than the red daily `red` ({databaseId, createdAt})?
    candidates: Batch boot run objects (REST). runs_of_sha(sha) -> every Batch boot run on that sha (full_count.judge
    takes the newest, so a newer red run on the same sha wins). -> (run id, text) | (None, why). Anything unreadable:
    None (fails closed)."""
    after = utc(red.get("createdAt"))
    if after is None or not main_tree:
        return None, "the red daily's start or main's tree can't be read"
    tried = []
    for c in sorted(candidates, key=lambda x: (x.get("created_at") or "", x.get("id") or 0), reverse=True):
        if c.get("path") != full_count.WORKFLOW or (c.get("head_repository") or {}).get("full_name") != REPO:
            continue
        if (c.get("head_commit") or {}).get("tree_id") != main_tree:
            continue
        # Post-merge review F2 (12-25): a re-run attempt is no proof; only a first attempt that went green by itself.
        if type(c.get("run_attempt")) is not int or c.get("run_attempt") != 1:
            tried.append(f"{c.get('id')}: attempt {c.get('run_attempt')!r}, not a first attempt")
            continue
        made = utc(c.get("created_at"))
        if made is None or made <= after:
            continue
        try:
            state, why = full_count.judge(c.get("head_sha"), main_tree, runs_of_sha(c.get("head_sha")), jobs_of, log_of,
                                          annotations_of, now)
            if state == "success":
                rid = int(re.search(r"Batch boot (\d+)", why).group(1))
                report = [j for j in jobs_of(rid) if j.get("name") == "integ / report"]
                if len(report) != 1 or not any(FAILURES_0.fullmatch(x.strip()) for x in full_count.lines(log_of(report[0]["id"]))):
                    state, why = "failure", f"run {rid}: its report has no `FAILURES 0` line"
                else:
                    return rid, (f"full release run {rid} on main's tree {main_tree[:9]}, newer than red daily run"
                                 f" {red.get('databaseId')}: {why}")
        except Exception as e:  # noqa: BLE001 - unreadable is no proof
            state, why = "failure", f"run {c.get('id')} could not be read: {str(e)[:100]}"
        tried.append(f"{c.get('id')}: {why}")
    return None, ("no green full release run on main's tree newer than the red daily"
                  + (f" ({'; '.join(tried[:3])})" if tried else ""))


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


def rule(runs, now, failed, proof=None):
    """-> ("ok", text, []) | ("add", text, [(module, class)]) | ("full", text, []).
    runs: newest first, {databaseId, status, conclusion, updatedAt, createdAt}; failed(run) -> (failed_classes of its
    results, how many test files left no result at all). proof(red run) -> full_proof's (run id | None, text): a green
    full release run on main's tree newer than that red daily makes it "ok" (the text names the proof)."""
    for r in runs:
        if r["status"] != "completed":
            continue
        age = (now - datetime.datetime.fromisoformat(r["updatedAt"].replace("Z", "+00:00"))).total_seconds() / 3600
        if age > MAX_AGE_H:
            break
        name = f"daily run {r['databaseId']}, {age:.0f} h ago"
        if r["conclusion"] == "success":
            return "ok", f"{name}, was green (proof: daily)", []
        if proof is not None:
            pid, text = proof(r)
            if pid is not None:
                return "ok", f"{name}, was red; proof: {text}", []
            print(f"  {name}, was red: {text}")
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
           "--json", "databaseId,status,conclusion,updatedAt,createdAt,headSha")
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
    return rule(json.loads(r.stdout), datetime.datetime.now(datetime.timezone.utc), failed, live_proof)


def live_proof(red):
    """full_proof on GitHub's own runs: main's tree now, the Batch boot runs created after the red daily."""
    try:
        now = datetime.datetime.now(datetime.timezone.utc)
        tree = full_count.gh(f"repos/{REPO}/commits/main")["commit"]["tree"]["sha"]
        base = f"repos/{REPO}/actions/workflows/batch-boot.yml/runs"
        cands = full_count.paged(f"{base}?status=success&created=%3E{red['createdAt']}", "workflow_runs")
        return full_proof(tree, red, cands, lambda sha: full_count.paged(f"{base}?head_sha={sha}", "workflow_runs"),
                          lambda rid: full_count.paged(f"repos/{REPO}/actions/runs/{rid}/jobs", "jobs"),
                          lambda jid: full_count.gh_logs.job_log(REPO, jid), full_count.annotations, now)
    except Exception as e:  # noqa: BLE001 - unreadable is no proof
        return None, f"the full release runs could not be read: {str(e)[:120]}"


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
