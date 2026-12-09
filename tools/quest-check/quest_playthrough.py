#!/usr/bin/env python3
"""Spec playthrough wrapper (stream C): runs one quest's spec playthrough test in CI.

    python quest_playthrough.py <spec.toml | key> [--ref BRANCH] [--run-id N] [--repo DIR] [--no-wait]

Finds the integration test that calls runSpecPlaythrough("<key>", ...), dispatches
focused-integ.yml for it on --ref (default: the current branch, which must be pushed), polls the
run at most every 120 s (gh quota rule) and prints ONE JSON object:
    {"tool":"playthrough","quest":"<key>","pass":bool,"score":null,"findings":[...],
     "run":"<url>","test":"<class>"}
Exit 0 = the run concluded success. --run-id polls an existing run instead of dispatching.
No local gradle (rsmod rule): this only drives CI.
"""
import argparse
import json
import os
import re
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import quest_speclint as SL  # noqa: E402

GH_REPO = "theryanct/rsmod"
WORKFLOW = "focused-integ.yml"
MODULE = ":content:quests:integration"
INTEG = "content/quests/src/integration/kotlin"
POLL = 120


def gh(*args):
    r = subprocess.run(["gh", *args, "-R", GH_REPO], capture_output=True, text=True, encoding="utf-8", errors="replace")
    return r.returncode, r.stdout, r.stderr


def result(key, ok, findings, **extra):
    out = {"tool": "playthrough", "quest": key, "pass": ok, "score": None, "findings": findings}
    out.update(extra)
    print(json.dumps(out, ensure_ascii=False))
    sys.exit(0 if ok else 1)


def find_test(repo, key):
    """Simple class name of the integration test calling runSpecPlaythrough("<key>"...)."""
    pat = re.compile(r"runSpecPlaythrough\(\s*\"" + re.escape(key) + r"\"")
    for root, _dirs, files in os.walk(os.path.join(repo, INTEG)):
        for f in files:
            if f.endswith("Test.kt") and pat.search(open(os.path.join(root, f), encoding="utf-8", errors="replace").read()):
                return f[:-3]
    return None


def failures(run_id):
    """Failing test lines from a finished run's failed-job logs (best effort)."""
    _c, log, _e = gh("run", "view", str(run_id), "--log-failed")
    out = []
    for line in log.splitlines():
        m = re.search(r"(\S+ > .+ FAILED)$|((?:PlaythroughFailure|AssertionError|AssertionFailedError|IllegalStateException|QuestSpecException)[^\r\n]*)", line)
        if m:
            msg = (m.group(1) or m.group(2)).strip()
            if msg not in out:
                out.append(msg)
        elif re.search(r"\be: file:.*\.kt:\d+", line):
            out.append(line.split("e: ", 1)[1].strip())
    return out[:12]


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("spec", help="spec path or key")
    ap.add_argument("--ref")
    ap.add_argument("--run-id")
    ap.add_argument("--repo")
    ap.add_argument("--no-wait", action="store_true", help="dispatch and print the run url, don't poll")
    a = ap.parse_args()
    key = os.path.splitext(os.path.basename(a.spec))[0]
    repo = a.repo or SL.repo_root(a.spec if os.path.exists(a.spec) else os.getcwd())
    test = find_test(repo, key)
    if not test:
        result(key, False, [{"severity": "error", "rule": "no_test", "where": INTEG,
                             "msg": f"no integration test calls runSpecPlaythrough(\"{key}\", ...)"}])
    run_id = a.run_id
    if not run_id:
        ref = a.ref or subprocess.run(["git", "-C", repo, "rev-parse", "--abbrev-ref", "HEAD"], capture_output=True, text=True).stdout.strip()
        since = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() - 5))
        c, out, err = gh("workflow", "run", WORKFLOW, "--ref", ref, "-f", f"module={MODULE}", "-f", f"tests=*{test}*")
        if c != 0:
            result(key, False, [{"severity": "error", "rule": "dispatch", "where": WORKFLOW, "msg": (err or out).strip()[:300]}], test=test)
        m = re.search(r"/actions/runs/(\d+)", out)
        run_id = m.group(1) if m else None
        for _ in range(6):
            if run_id:
                break
            time.sleep(10)
            _c, js, _e = gh("run", "list", "--workflow", WORKFLOW, "--branch", ref, "--limit", "5",
                            "--json", "databaseId,createdAt,event")
            runs = [r for r in json.loads(js or "[]") if r["event"] == "workflow_dispatch" and r["createdAt"] >= since]
            run_id = str(runs[0]["databaseId"]) if runs else None
        if not run_id:
            result(key, False, [{"severity": "error", "rule": "dispatch", "where": WORKFLOW, "msg": "dispatched but no run found"}], test=test)
    url = f"https://github.com/{GH_REPO}/actions/runs/{run_id}"
    if a.no_wait:
        result(key, False, [{"severity": "warn", "rule": "pending", "where": url, "msg": "not waited for (--no-wait)"}], run=url, test=test)
    while True:
        _c, js, _e = gh("run", "view", str(run_id), "--json", "status,conclusion")
        st = json.loads(js or "{}")
        if st.get("status") == "completed":
            break
        time.sleep(POLL)
    if st.get("conclusion") == "success":
        result(key, True, [], run=url, test=test)
    fails = failures(run_id) or [f"run concluded {st.get('conclusion')}"]
    result(key, False, [{"severity": "error", "rule": "playthrough", "where": test, "msg": m} for m in fails], run=url, test=test)


if __name__ == "__main__":
    main()
