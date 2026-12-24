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
import re
import subprocess
import sys

REPO = "theryanct/rsmod"
WORKFLOW = "batch-boot.yml"
ARTIFACT_DAYS = 3  # server-install-* keeps 3 days
PAGES = 3
REAL_RUN = "Real-Run:"
LINE = "REUSED-TREE"


def gh_json(path, run=subprocess.run, raw=False):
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


# No check twice on one tree (owner 12-23: "Stop the duplicate tests"). A release run's base / static, base / unit and the
# boot job's build-free steps stand down when a GREEN run of the SAME check on the SAME tree is named: the item's focused
# run (static, boot-static) or the PR's CI build (unit). `twins <sha>` finds them; the `reused` job prints one line each.
TWIN_LINE = "REUSED-{check} run={run} job={job} sha={sha} tree={tree} source={wf}:{name}"
TWIN_NONE = "REUSE-TWIN {check} none: {why}"
# check -> [(workflow file, job name, steps that must be green in it, a log line the job must print (regex) or None)]
TWINS = {
    # The same two steps in both (focused-integ.yml's static job copies base.yml's).
    "STATIC": [("focused-integ.yml", "static", ("Base fixtures (must-pass and must-fail)", "Static checks"),
                r"(?m)^\S* ?BASE static: green\s*$"),
               ("batch-boot.yml", "base / static", ("Base fixtures (must-pass and must-fail)", "Static checks"),
                r"(?m)^\S* ?BASE static: green\s*$")],
    # Every build-free step of the boot job (local_check.py reads them from batch-boot.yml), all planned ones ran.
    "BOOTSTATIC": [("focused-integ.yml", "boot-static", ("Boot static steps",), r"(?m)^\S* ?FOCUSED-BOOT-STATIC (\d+)/\1 green\s*$")],
    # core-ci's build is `./gradlew build` (compile + test) and `./gradlew test`; base / unit is `test assemble`.
    "UNIT": [("core-ci.yml", "build", ("Build with Gradle Wrapper", "Run Unit Tests"), None),
             ("batch-boot.yml", "base / unit", ("Unit tests",), re.escape(UNIT_CMD))],
}
TWIN_DAYS = 3


def wf_runs(wf, api, now):
    """Every run of workflow file [wf] of the last TWIN_DAYS days, any event and branch."""
    since = (now - datetime.timedelta(days=TWIN_DAYS)).strftime("%Y-%m-%dT%H:%M:%SZ")
    out = []
    for page in range(1, PAGES + 1):
        got = api(f"repos/{REPO}/actions/workflows/{wf}/runs?created=%3E%3D{since}&per_page=100&page={page}")
        out += got.get("workflow_runs", [])
        if page * 100 >= got.get("total_count", 0):
            # GitHub's filter, and ours: an older run is stale (its logs may be gone, and main has moved on since).
            return [w for w in out if w.get("created_at", "") >= since]
    raise RuntimeError(f"over {PAGES * 100} {wf} runs in {TWIN_DAYS} days")


def stood_down(job, steps):
    """A job that did not run its check: skipped, or (once finished) every one of the check's steps skipped. An unfinished
    job has not stood down: it is the newest, and not green."""
    if job.get("conclusion") == "skipped":
        return True
    got = {s.get("name"): s.get("conclusion") for s in job.get("steps") or []}
    return job.get("status") == "completed" and all(got.get(s) == "skipped" for s in steps)


def twin(check, tree, api, now, trees, skip_run=None):
    """((run, job, sha, wf, name) or None, why) for one check: among the runs of its sources whose commit has [tree], the
    NEWEST one whose job for that check ran decides (a newer red, cancelled or unfinished one wins over an older green
    one); it counts only when the run is completed and green, the job and its named steps green, and its log has the
    line. A job that stood down (skipped, or every named step skipped: it reused a twin itself) did not run the check."""
    cands = []
    for wf, name, steps, line in TWINS[check]:
        for w in wf_runs(wf, api, now):
            if w["id"] == skip_run:
                continue
            if w["head_sha"] not in trees:
                trees[w["head_sha"]] = commit(w["head_sha"], api)[0]
            if trees[w["head_sha"]] == tree:
                cands.append((w, wf, name, steps, line))
    have = []
    for w, wf, name, steps, line in cands:
        js = api(f"repos/{REPO}/actions/runs/{w['id']}/jobs?per_page=100").get("jobs", [])
        job = [j for j in js if j.get("name") == name and not stood_down(j, steps)]
        if job:
            have.append((w, wf, name, steps, line, job))
    if not have:
        return None, f"no run of tree {tree[:12]} has {' or '.join(f'{wf}:{n}' for wf, n, _s, _l in TWINS[check])}"
    w, wf, name, steps, line, job = max(have, key=lambda h: (h[0]["created_at"], h[0]["id"]))
    who = f"{wf} run {w['id']} on {w['head_sha'][:9]} (the newest of tree {tree[:12]} with {name})"
    if len(job) != 1:
        return None, f"{who}: {len(job)} jobs named {name}"
    job = job[0]
    if w["status"] != "completed" or w["conclusion"] != "success":
        return None, f"{who} is {w['conclusion'] or w['status']}"
    if job.get("conclusion") != "success":
        return None, f"{who}: {name} is {job.get('conclusion')}"
    by_step = {s.get("name"): s.get("conclusion") for s in job.get("steps", [])}
    bad = [f"{s} {by_step.get(s, 'missing')}" for s in steps if by_step.get(s) != "success"]
    if bad:
        return None, f"{who}: " + ", ".join(bad)
    if line and not re.search(line, api(f"repos/{REPO}/actions/jobs/{job['id']}/logs", raw=True)):
        return None, f"{who}: its log has no line {line}"
    return (w["id"], job["id"], w["head_sha"], wf, name), f"{who}: green"


def twins(sha, api, now, skip_run=None):
    """{check: ((run, job, sha, wf, name) or None, why)} and the commit's tree."""
    tree, message = commit(sha, api)
    if real_run_asked(message):
        return {c: (None, f"{sha[:9]} asks for a real run ({REAL_RUN})") for c in TWINS}, tree
    trees, out = {sha: tree}, {}
    for c in TWINS:
        try:
            out[c] = twin(c, tree, api, now, trees, skip_run)
        except (RuntimeError, ValueError, KeyError) as e:
            out[c] = (None, f"no reuse: {e}")
    return out, tree


def twin_lines(found, tree):
    """The `reused` job's lines and the scope's outputs (static=, bootstatic=, unit=: the source run id or empty)."""
    lines, outs = [], []
    for c, (t, why) in found.items():
        if t:
            run, job, sha, wf, name = t
            lines.append(TWIN_LINE.format(check=c, run=run, job=job, sha=sha, tree=tree, wf=wf, name=name))
        else:
            lines.append(TWIN_NONE.format(check=c, why=why))
        outs.append(f"{c.lower()}={t[0] if t else ''}")
    # The named lines once more, for the `reused` job to print (one output line: joined by "|", which no line holds).
    outs.append("twin_lines=" + "|".join(x for x in lines if x.startswith("REUSED-")))
    return lines, outs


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
    # Release 3 F4: a short release may have no integ run, only its early/** run. The integ runs of the tree decide when
    # there is one; the early runs only when there is none. Within each, the newest decides, by the same rules.
    runs = integ_runs(api, now, ("integ/", "early/"))
    trees, same = {}, {"integ/": [], "early/": []}
    for w in runs:
        if w["head_sha"] not in trees:
            trees[w["head_sha"]] = commit(w["head_sha"], api)[0]
        if trees[w["head_sha"]] == tree:
            arts = api(f"repos/{REPO}/actions/runs/{w['id']}/artifacts?per_page=100")
            js = api(f"repos/{REPO}/actions/runs/{w['id']}/jobs?per_page=100")
            kind = "integ/" if str(w.get("head_branch", "")).startswith("integ/") else "early/"
            same[kind].append({"id": w["id"], "head_sha": w["head_sha"], "status": w["status"], "conclusion": w["conclusion"],
                               "created_at": w["created_at"], "jobs": {x["name"]: x["conclusion"] for x in js.get("jobs", [])},
                               "artifacts": [a["name"] for a in arts.get("artifacts", [])]})
    integ = [w for w in runs if str(w.get("head_branch", "")).startswith("integ/")]
    newest = max(integ, key=lambda w: (w["created_at"], w["id"]), default=None)
    return decide(tree, same["integ/"] or same["early/"], (newest["head_sha"], trees[newest["head_sha"]]) if newest else None)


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
    if len(argv) in (2, 3) and argv[0] == "twins":
        # twins <sha> [this run's id]: never fails the push; without a twin a check runs for itself.
        try:
            found, tree = twins(argv[1], api, now, int(argv[2]) if len(argv) == 3 else None)
        except (RuntimeError, ValueError, KeyError) as e:
            found, tree = {c: (None, f"no reuse: {e}") for c in TWINS}, ""
        lines, outs = twin_lines(found, tree)
        for x in lines:
            print(x, file=err)
        for x in outs:
            print(x, file=out)
        return 0
    if len(argv) == 4 and argv[0] == "twins-check":
        # twins-check <sha> <check>=<run>,... <this run's id>: rail-gate, at the end: the same twins again, now (this run's
        # own jobs left out, as in scope); exit 1 on any change.
        try:
            want = dict(x.split("=", 1) for x in argv[2].split(",") if x)
            found, _tree = twins(argv[1], api, now, int(argv[3]))
        except (RuntimeError, ValueError, KeyError) as e:
            print(f"REUSE-TWIN check: {e}", file=out)
            return 1
        bad = []
        for c in TWINS:
            got = str(found[c][0][0]) if found[c][0] else ""
            if want.get(c.lower(), "") != got:
                bad.append(f"{c}: scope said {want.get(c.lower(), '') or 'none'}, now {got or 'none'} ({found[c][1]})")
        print("REUSE-TWIN check " + ("; ".join(bad) if bad else "same as scope"), file=out)
        return 1 if bad else 0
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
