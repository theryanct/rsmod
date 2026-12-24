#!/usr/bin/env python3
"""A release commit's boot and base, started early and reused by its release run (12-23, release-10min part 3).

The release commit R is pushed to early/<name> beside its focused and strict runs (a push: the laptop refuses a
Batch boot started by hand, which would never count for a merge):
    git push origin <R>:refs/heads/early/<name>
That push's Batch boot run (mode `early`) builds and boot-tests R and runs base's static checks and unit tests; its scope uploads an
artifact early-<R>-<origin/main> saying on which main it was judged. When R is then pushed to integ/** and its plan is
`short`, Batch boot's scope asks this script whether that run can stand for the release run's own boot and base:

  find <sha> <main sha>          prints reuse=<run id>, or reuse= when there is none, and why (stderr). Never fails
                                 the push: without a reuse the release run boots for itself.
  check <sha> <main sha> <id>    rail-gate, at the end: the same answer again, now. Exit 1 when it is not <id>.
  short-answer                   stdin: main's short_release.py output; prints definite, now or wait (the early
                                 wait's next step, verify_logic.early_short_answer, with affected_tests' core
                                 list). Never says yes.

Reused only when, among R's Batch boot push runs on early/** (with an early artifact or not yet), the NEWEST is finished,
green and carries the artifact (a newer red, unfinished or unmarked one wins over an older green one), was judged on the
same origin/main as now, and its
boot, base / static, base / unit, base / verdict and rail-gate jobs each succeeded. Any GitHub answer that can't be
read: no reuse (find) or red (check).
"""
import json
import subprocess
import sys

REPO = "theryanct/rsmod"
WORKFLOW = "batch-boot.yml"
NEEDED = ("boot", "base / static", "base / unit", "base / verdict", "rail-gate")


def artifact_name(sha, main):
    return f"early-{sha}-{main}"


def early_main(names, sha):
    """The origin/main an early run was judged on, from its artifact names; None for a run that wasn't early."""
    pre = f"early-{sha}-"
    hits = sorted(n[len(pre):] for n in names if n.startswith(pre) and len(n) == len(pre) + 40)
    return hits[-1] if len(hits) == 1 else (None if not hits else "two")


def decide(runs, main):
    """runs: [{id, status, conclusion, created_at, main (None: not early), jobs {name: conclusion}}] -> (id or None, why)."""
    if not runs:
        return None, "no early run of this commit"
    # Every push run on early/** counts, a mark or not: a newer one whose scope has not uploaded it yet (queued, or red
    # before the upload) still wins over an older green one (12-23 review M4).
    r = max(runs, key=lambda r: (r["created_at"], r["id"]))
    if r["status"] != "completed":
        return None, f"the newest early run {r['id']} is {r['status']}"
    if r["conclusion"] != "success":
        return None, f"the newest early run {r['id']} is {r['conclusion']}"
    if r.get("main") is None:
        return None, f"the newest early run {r['id']} has no early mark"
    if r["main"] != main:
        return None, f"the newest early run {r['id']} was judged on main {str(r['main'])[:9]}, main is {main[:9]} now"
    bad = [f"{j} {r['jobs'].get(j, 'missing')}" for j in NEEDED if r["jobs"].get(j) != "success"]
    if bad:
        return None, f"the newest early run {r['id']}: " + ", ".join(bad)
    return r["id"], f"run {r['id']} booted this commit on this main"


def gh_json(path, run=subprocess.run):
    r = run(["gh", "api", path], capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError(f"GitHub said: {path}: {r.stderr.strip()[:200]}")
    return json.loads(r.stdout)


def runs_of(sha, api=gh_json):
    got = api(f"repos/{REPO}/actions/workflows/{WORKFLOW}/runs?head_sha={sha}&event=push&per_page=100")
    if got.get("total_count", 0) > len(got.get("workflow_runs", [])):
        raise RuntimeError(f"over {len(got['workflow_runs'])} push runs of {sha[:9]}")
    out = []
    for w in got.get("workflow_runs", []):
        if w.get("head_sha") != sha or not str(w.get("head_branch", "")).startswith("early/"):
            continue
        arts = api(f"repos/{REPO}/actions/runs/{w['id']}/artifacts?per_page=100")
        m = early_main([a["name"] for a in arts.get("artifacts", [])], sha)
        jobs = {}
        if m is not None:
            js = api(f"repos/{REPO}/actions/runs/{w['id']}/jobs?per_page=100")
            jobs = {j["name"]: j["conclusion"] for j in js.get("jobs", [])}
        out.append({"id": w["id"], "status": w["status"], "conclusion": w["conclusion"], "created_at": w["created_at"],
                    "main": m, "jobs": jobs})
    return out


def main(argv, api=gh_json, out=sys.stdout, err=sys.stderr):
    if len(argv) == 3 and argv[0] == "find":
        try:
            rid, why = decide(runs_of(argv[1], api), argv[2])
        except (RuntimeError, ValueError, KeyError) as e:
            rid, why = None, f"no reuse: {e}"
        print(f"EARLY-BOOT reuse={rid or ''}: {why}", file=err)
        print(f"reuse={rid or ''}", file=out)
        return 0
    if len(argv) == 4 and argv[0] == "check":
        try:
            rid, why = decide(runs_of(argv[1], api), argv[2])
        except (RuntimeError, ValueError, KeyError) as e:
            rid, why = None, str(e)
        print(f"EARLY-BOOT check reuse={rid or ''} (scope said {argv[3]}): {why}", file=out)
        return 0 if str(rid) == argv[3] else 1
    if argv == ["short-answer"]:  # batch-boot.yml's early wait: main's short_release output on stdin
        import os  # noqa: PLC0415
        sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
        import verify_logic  # noqa: PLC0415
        try:  # affected_tests' core list: its reason lines are definite (3.6 review); unread, they are only not definite
            import affected_tests  # noqa: PLC0415
            core = affected_tests.core_paths()
        except (OSError, ValueError, AssertionError, ImportError) as e:
            print(f"early_boot: the core list could not be read ({type(e).__name__}: {e})", file=err)
            core = ()
        print(verify_logic.early_short_answer(sys.stdin.read(), core), file=out)
        return 0
    print(__doc__, file=err)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
