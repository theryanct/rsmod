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
import subprocess
import sys

REPO = "theryanct/rsmod"
WORKFLOW = "batch-boot.yml"
ARTIFACT_DAYS = 3  # server-install-* keeps 3 days
PAGES = 3
REAL_RUN = "Real-Run:"
LINE = "REUSED-TREE"


def gh_json(path, run=subprocess.run):
    r = run(["gh", "api", path], capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError(f"GitHub said: {path}: {r.stderr.strip()[:200]}")
    return json.loads(r.stdout)


def commit(sha, api):
    """(tree, message) of a commit."""
    c = api(f"repos/{REPO}/git/commits/{sha}")
    return c["tree"]["sha"], c.get("message", "")


def real_run_asked(message):
    return any(line.strip().startswith(REAL_RUN) for line in message.splitlines())


def integ_runs(api, now):
    since = (now - datetime.timedelta(days=ARTIFACT_DAYS)).strftime("%Y-%m-%dT%H:%M:%SZ")
    out = []
    for page in range(1, PAGES + 1):
        got = api(f"repos/{REPO}/actions/workflows/{WORKFLOW}/runs?event=push&created=%3E%3D{since}&per_page=100&page={page}")
        ws = got.get("workflow_runs", [])
        out += [w for w in ws if str(w.get("head_branch", "")).startswith("integ/")]
        if page * 100 >= got.get("total_count", 0):
            return out
    raise RuntimeError(f"over {PAGES * 100} Batch boot push runs in {ARTIFACT_DAYS} days")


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
