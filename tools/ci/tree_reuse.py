#!/usr/bin/env python3
"""Main's Batch boot reuses the release run of the very same tree (12-23, release-reuse).

After a squash on main whose tree is exactly the tree of a release commit R that Batch boot already ran on integ/**, main's
push run takes that run's boot and base instead of building and booting the same files again. Batch boot's scope asks:

  find <main sha>                 prints reuse=<run id> and reuse_sha=<R>, or reuse= when there is none, and why (stderr).
                                  Never fails the push: without a reuse main boots for itself.
  check <main sha> <run id>       rail-gate, at the end: the same answer again, now. Exit 1 when it is not <run id>.

Reused only when, among Batch boot push runs on integ/** of the last ARTIFACT_DAYS days whose commit has main's tree, the
NEWEST is finished and green (a newer red or unfinished one wins over an older green one), its rail-gate succeeded, its
boot succeeded or it reused an early run itself (job `reused` green, which rail-gate then checked), and it holds
server-install-<R> (the install main's run copies under its own name for the deploy). A tree that differs by one file is
no reuse: both trees are printed. A main commit whose message has a `Real-Run:` line always boots for itself, and so does
any run that is not a push (a dispatch) and every scheduled run. Any GitHub answer that can't be read: no reuse (find) or
red (check).
"""
import datetime
import json
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gh_logs  # noqa: E402

REPO = "theryanct/rsmod"
WORKFLOW = "batch-boot.yml"
ARTIFACT_DAYS = 3  # server-install-* keeps 3 days
PAGES = 3
REAL_RUN = "Real-Run:"
LINE = "REUSED-TREE"


def gh_json(path, run=subprocess.run, raw=False):
    m = re.fullmatch(r"repos/([\w.-]+/[\w.-]+)/actions/jobs/([0-9]+)/logs", path) if raw else None
    if m:  # a job log: the one reader (gh_logs, 12-24); its error is this function's error
        try:
            return gh_logs.job_log(m.group(1), m.group(2), run=run)
        except gh_logs.GhLogError as e:
            raise RuntimeError(f"GitHub said: {path}: {e}") from None
    r = run(["gh", "api", path], capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError(f"GitHub said: {path}: {r.stderr.strip()[:200]}")
    return r.stdout if raw else json.loads(r.stdout)


def commit(sha, api):
    """(tree, message) of a commit."""
    c = api(f"repos/{REPO}/git/commits/{sha}")
    return c["tree"]["sha"], c.get("message", "")


def real_run_asked(message):
    return any(line.strip().startswith(REAL_RUN) for line in message.splitlines())


def integ_runs(api, now, prefixes=("integ/",)):
    since = (now - datetime.timedelta(days=ARTIFACT_DAYS)).strftime("%Y-%m-%dT%H:%M:%SZ")
    out = []
    for page in range(1, PAGES + 1):
        got = api(f"repos/{REPO}/actions/workflows/{WORKFLOW}/runs?event=push&created=%3E%3D{since}&per_page=100&page={page}")
        ws = got.get("workflow_runs", [])
        out += [w for w in ws if str(w.get("head_branch", "")).startswith(prefixes)]
        if page * 100 >= got.get("total_count", 0):
            return out
    raise RuntimeError(f"over {PAGES * 100} Batch boot push runs in {ARTIFACT_DAYS} days")


# PR CI (core-ci.yml `build`, 12-23): the PR head's tree was built and unit-tested by base / unit of a Batch boot run.
CI_LINE = "CI-REUSED"
UNIT_CMD = "./gradlew test assemble --continue"  # base.yml's unit step: what CI's `build` would build and test
CI_NEEDED = ("base / unit", "base / static", "rail-gate")


def jobs_of(rid, api):
    js = api(f"repos/{REPO}/actions/runs/{rid}/jobs?per_page=100")
    return {j["name"]: (j["conclusion"], j["id"]) for j in js.get("jobs", [])}


def ci_answer(sha, api, now):
    """((run id, job id, run sha) or (None, None, None), tree, why) for a PR head."""
    tree, message = commit(sha, api)
    none = (None, None, None)
    if real_run_asked(message):
        return none, tree, f"{sha[:9]} asks for a real run ({REAL_RUN})"
    runs = integ_runs(api, now, ("integ/", "early/"))
    trees = {}
    for w in runs:
        if w["head_sha"] not in trees:
            trees[w["head_sha"]] = commit(w["head_sha"], api)[0]
    same = [w for w in runs if trees[w["head_sha"]] == tree]
    if not same:
        newest = max(runs, key=lambda w: (w["created_at"], w["id"]), default=None)
        other = f"; the newest is {newest['head_sha'][:9]} with tree {trees[newest['head_sha']][:12]}" if newest else ""
        return none, tree, f"no Batch boot run of the PR head's tree {tree[:12]}{other}"
    r = max(same, key=lambda w: (w["created_at"], w["id"]))
    who = f"the newest Batch boot of tree {tree[:12]}, {r['id']},"
    if r["status"] != "completed" or r["conclusion"] != "success":
        return none, tree, f"{who} is {r['conclusion'] or r['status']}"
    jobs = jobs_of(r["id"], api)
    if jobs.get("rail-gate", ("missing",))[0] != "success":
        return none, tree, f"{who} rail-gate {jobs.get('rail-gate', ('missing',))[0]}"
    held, holder = r, jobs
    if jobs.get("base / unit", ("missing",))[0] != "success" and jobs.get("reused", ("missing",))[0] == "success":
        # A short release run: its base is its early run's. Followed once; that run must have the same tree too.
        log = api(f"repos/{REPO}/actions/jobs/{jobs['reused'][1]}/logs", raw=True)
        # Digits only: the log also shows the script's own line, `echo "REUSED-BOOT run=$REUSE"`.
        ids = set(re.findall(r"REUSED-BOOT run=(\d+)", log))
        if len(ids) != 1:
            return none, tree, f"{who} reused {len(ids)} early runs"
        held = api(f"repos/{REPO}/actions/runs/{ids.pop()}")
        if commit(held["head_sha"], api)[0] != tree:
            return none, tree, f"{who} reused early run {held['id']}, whose tree is another"
        if held["status"] != "completed" or held["conclusion"] != "success":
            return none, tree, f"its early run {held['id']} is {held['conclusion'] or held['status']}"
        holder = jobs_of(held["id"], api)
    bad = [f"{j} {holder.get(j, ('missing',))[0]}" for j in CI_NEEDED if holder.get(j, ("missing",))[0] != "success"]
    if bad:
        return none, tree, f"run {held['id']}: " + ", ".join(bad)
    unit = holder["base / unit"][1]
    if UNIT_CMD not in api(f"repos/{REPO}/actions/jobs/{unit}/logs", raw=True):
        return none, tree, f"run {held['id']}'s base / unit did not run `{UNIT_CMD}`"
    return (held["id"], unit, held["head_sha"]), tree, f"run {held['id']} built and unit-tested tree {tree[:12]}"


def decide(tree, runs, newest_any):
    """runs: same-tree candidates [{id, head_sha, status, conclusion, created_at, jobs {name: c}, artifacts [names]}];
    newest_any: the newest integ run of any tree as (sha, tree) or None. -> (id, sha) or (None, None), why."""
    if not runs:
        other = f"; the newest release run is {newest_any[0][:9]} with tree {newest_any[1][:12]}" if newest_any else ""
        return (None, None), f"no release run with main's tree {tree[:12]}{other}"
    r = max(runs, key=lambda r: (r["created_at"], r["id"]))
    who = f"the newest release run of tree {tree[:12]}, {r['id']} on {r['head_sha'][:9]},"
    if r["status"] != "completed":
        return (None, None), f"{who} is {r['status']}"
    if r["conclusion"] != "success":
        return (None, None), f"{who} is {r['conclusion']}"
    j = r["jobs"]
    bad = [] if j.get("rail-gate") == "success" else [f"rail-gate {j.get('rail-gate', 'missing')}"]
    if j.get("boot") != "success" and j.get("reused") != "success":
        bad.append(f"boot {j.get('boot', 'missing')} and reused {j.get('reused', 'missing')}")
    if f"server-install-{r['head_sha']}" not in r["artifacts"]:
        bad.append(f"no server-install-{r['head_sha'][:9]} (expired or never uploaded)")
    if bad:
        return (None, None), f"{who} " + ", ".join(bad)
    return (r["id"], r["head_sha"]), f"run {r['id']} booted tree {tree[:12]} on {r['head_sha'][:9]} ({r['created_at']})"


def answer(sha, api, now):
    tree, message = commit(sha, api)
    if real_run_asked(message):
        return (None, None), f"{sha[:9]} asks for a real run ({REAL_RUN})"
    runs = integ_runs(api, now)
    trees, same = {}, []
    for w in runs:
        if w["head_sha"] not in trees:
            trees[w["head_sha"]] = commit(w["head_sha"], api)[0]
        if trees[w["head_sha"]] == tree:
            arts = api(f"repos/{REPO}/actions/runs/{w['id']}/artifacts?per_page=100")
            js = api(f"repos/{REPO}/actions/runs/{w['id']}/jobs?per_page=100")
            same.append({"id": w["id"], "head_sha": w["head_sha"], "status": w["status"], "conclusion": w["conclusion"],
                         "created_at": w["created_at"], "jobs": {x["name"]: x["conclusion"] for x in js.get("jobs", [])},
                         "artifacts": [a["name"] for a in arts.get("artifacts", [])]})
    newest = max(runs, key=lambda w: (w["created_at"], w["id"]), default=None)
    return decide(tree, same, (newest["head_sha"], trees[newest["head_sha"]]) if newest else None)


def main(argv, api=gh_json, now=None, out=sys.stdout, err=sys.stderr):
    now = now or datetime.datetime.now(datetime.timezone.utc)
    if len(argv) == 2 and argv[0] == "find":
        try:
            (rid, rsha), why = answer(argv[1], api, now)
        except (RuntimeError, ValueError, KeyError) as e:
            (rid, rsha), why = (None, None), f"no reuse: {e}"
        print(f"{LINE} reuse={rid or ''}: {why}", file=err)
        print(f"reuse={rid or ''}", file=out)
        print(f"reuse_sha={rsha or ''}", file=out)
        return 0
    if len(argv) in (2, 3) and argv[0] == "ci":
        # ci <PR head sha> [event]: anything but a pull_request event is a real build. Never fails the PR.
        tree = ""
        try:
            if len(argv) == 3 and argv[2] != "pull_request":
                (rid, job, rsha), why = (None, None, None), f"a {argv[2]} event builds for real"
            else:
                (rid, job, rsha), tree, why = ci_answer(argv[1], api, now)
        except (RuntimeError, ValueError, KeyError) as e:
            (rid, job, rsha), why = (None, None, None), f"no reuse: {e}"
        print(f"{CI_LINE} reuse={rid or ''}: {why}", file=err)
        print(f"reuse={rid or ''}", file=out)
        print(f"reuse_job={job or ''}", file=out)
        if rid:
            print(f"{CI_LINE} run={rid} job={job} tree={tree} sha={rsha}", file=err)
        return 0
    if len(argv) == 3 and argv[0] == "check":
        try:
            (rid, _), why = answer(argv[1], api, now)
        except (RuntimeError, ValueError, KeyError) as e:
            rid, why = None, str(e)
        print(f"{LINE} check reuse={rid or ''} (scope said {argv[2]}): {why}", file=out)
        return 0 if str(rid) == argv[2] else 1
    print(__doc__, file=err)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
