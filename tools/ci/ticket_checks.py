#!/usr/bin/env python3
"""The ticket's checks on GitHub (the owner, 12-23: "its own github action ... runs first, then the regular action runs").

Runs checks of the laptop ticket (full_run_gate.py v27) unchanged, in a checkout of the commit (cwd), and writes one
result per check, with the commit sha, for the laptop to read:
  ticket-checks/<check>.json  {"check", "sha", "ok", "line", "seconds"}
The checkers are the same files as the ticket's (op_new.py, content_steps.py, copied unchanged); only the place they
run moved. ticket-checks.yml runs THIS file and the checkers from a separate checkout of main, pointed at the commit's
tree (cwd), with no build code of the commit before them. Each record carries the git blob of every checker that ran,
the merge base op_new judged against, origin/main's sha, and the run id and attempt; the laptop takes a record only
when all of them match its own, for exactly the release commit.
What stays on the laptop is reading these results on exactly the release sha. Exit 1 if any check is red.

  python3 -I tools/ci/ticket_checks.py <check>... [--out DIR]     checks: op_new, content_steps (also writes cache_lints)
"""
import json
import os
import subprocess
import sys
import tarfile
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
CACHE_ENRICHED = os.path.join(".data", "cache", "enriched")
CONTENT_TIMEOUT = 1800


def _run(args, cwd=None, timeout=120, extra=None):
    """subprocess.run, with a timeout that kills the process group (as the ticket's own _run kills the tree)."""
    env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
    env.update(extra or {})
    pr = subprocess.Popen(args, cwd=cwd, env=env, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, text=True, encoding="utf-8", errors="replace",
                          start_new_session=os.name != "nt")
    try:
        out, err = pr.communicate(timeout=timeout)
    except subprocess.TimeoutExpired:
        if os.name != "nt":
            os.killpg(pr.pid, 9)
        pr.kill()
        raise
    return subprocess.CompletedProcess(args, pr.returncode, out, err)


def head_sha(root="."):
    r = _run(["git", "rev-parse", "HEAD"], cwd=root)
    return r.stdout.strip() if r.returncode == 0 else ""


def export(sha, dest, root="."):
    """The sources of exactly this sha, from git (git archive): nothing local, no links."""
    tar = os.path.join(dest, "src.tar")
    r = _run(["git", "archive", "--format=tar", "-o", tar, sha], cwd=root, timeout=180)
    if r.returncode:
        raise RuntimeError("git archive: " + r.stderr.strip()[:200])
    src = os.path.join(dest, "src")
    os.makedirs(src)
    with tarfile.open(tar) as tf:
        tf.extractall(src, filter="data")
    os.remove(tar)
    return src


def check_op_new(root="."):
    """As the ticket's check_op_new: the static scan of origin/main's merge base and of this commit; what it adds is RED."""
    import op_new
    b = _run(["git", "merge-base", "origin/main", "HEAD"], cwd=root)
    if b.returncode:
        return {"op_new": (False, "did not run: " + (b.stderr.strip() or "no common commit with main")[-200:])}
    cache = os.path.abspath(os.path.join(root, CACHE_ENRICHED))
    if not os.path.isdir(cache):
        return {"op_new": (False, f"did not run: no enriched game cache at {CACHE_ENRICHED}")}
    work = tempfile.mkdtemp(prefix="op-new-")
    try:
        return {"op_new": op_new.run(export(b.stdout.strip(), work, root), os.path.abspath(root), cache, work, _run)}
    except subprocess.TimeoutExpired as e:
        return {"op_new": (False, f"op_new timed out after {int(e.timeout or 0)} s, nothing was judged")}


def check_content_steps(root="."):
    """As the ticket's content_run: content_steps.py once in this checkout; it answers content_steps and cache_lints.
    The cache is the runner's own .data/cache/vanilla (content_steps refuses a link or an incomplete one)."""
    here = os.path.join(HERE, "content_steps.py")
    try:
        r = _run([sys.executable, "-I", here], cwd=root, timeout=CONTENT_TIMEOUT)
        last = (r.stdout.strip().splitlines() or [""])[-1]
        d = json.loads(last) if last.startswith("{") else None
    except subprocess.TimeoutExpired:
        d, r = None, None
    if not d:
        why = ("timed out after %d s" % CONTENT_TIMEOUT) if r is None else \
            "did not run: " + (r.stderr or r.stdout).strip()[-200:]
        return {"content_steps": (False, why), "cache_lints": (False, why)}
    return {"content_steps": tuple(d["content_steps"]), "cache_lints": tuple(d["cache_lints"])}


CHECKS = {"op_new": check_op_new, "content_steps": check_content_steps}


CHECKERS = ("ticket_checks.py", "op_new.py", "content_steps.py")  # the files that judge, run from HERE


def provenance(root="."):
    """What the laptop compares before it takes a result: the merge base op_new judged against, origin/main's sha
    (content_steps reads its local_check_inputs.tsv), and the git blob of each checker file that actually ran."""
    b = _run(["git", "merge-base", "origin/main", "HEAD"], cwd=root)
    m = _run(["git", "rev-parse", "origin/main"], cwd=root)
    blobs = {}
    for n in CHECKERS:
        r = _run(["git", "hash-object", os.path.join(HERE, n)], cwd=root)
        blobs["tools/ci/" + n] = r.stdout.strip() if r.returncode == 0 else ""
    def num(k):
        v = os.environ.get(k, "")
        return int(v) if v.isdigit() else None
    return {"base": b.stdout.strip() if b.returncode == 0 else "", "main": m.stdout.strip() if m.returncode == 0 else "",
            "checkers": blobs, "run": num("GITHUB_RUN_ID"), "attempt": num("GITHUB_RUN_ATTEMPT")}


def write(out, sha, name, ok, line, secs, prov=None):
    os.makedirs(out, exist_ok=True)
    rec = {"check": name, "sha": sha, "ok": bool(ok), "line": str(line)[:1500], "seconds": round(secs, 1),
           **(prov or {})}
    with open(os.path.join(out, name + ".json"), "w", encoding="utf-8", newline="\n") as f:
        json.dump(rec, f)
    return rec


def main(argv, root="."):
    out = "ticket-checks"
    if "--out" in argv:
        i = argv.index("--out")
        out, argv = argv[i + 1], argv[:i] + argv[i + 2:]
    if not argv or any(a not in CHECKS for a in argv):
        print(__doc__)
        return 2
    sha = head_sha(root)
    if len(sha) != 40:
        print("TICKET-CHECKS: not in a git checkout")
        return 2
    # Every check runs, also after a red one or one that crashed; all red rows are listed together at the end.
    red, prov = [], provenance(root)
    for name in argv:
        t0 = time.time()
        try:
            res = CHECKS[name](root)
        except Exception as e:  # a crash is a red row of its own, never the end of the list
            res = {name: (False, f"crashed: {type(e).__name__}: {str(e)[:300]}")}
        secs = time.time() - t0
        for n, (ok, line) in res.items():
            rec = write(out, sha, n, ok, line, secs, prov)
            print(f"TICKET-CHECK {n} {'ok' if ok else 'RED'} {rec['seconds']} s {sha[:9]}: {line}")
            if not ok:
                red.append(f"{n}: {str(line)[:300]}")
    if red:
        print(f"TICKET-CHECKS RED {len(red)} of the rows:")
        for r in red:
            print("  RED " + r)
    return 1 if red else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
