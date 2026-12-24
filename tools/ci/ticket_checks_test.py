#!/usr/bin/env python3
"""Cases for ticket_checks.py, no game cache or network: python3 -I tools/ci/ticket_checks_test.py"""
import contextlib
import io
import json
import os
import subprocess
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ticket_checks as t  # noqa: E402

bad = []
cases = []


def want(name, cond):
    print(("ok   " if cond else "FAIL ") + name)
    cases.append(name)
    if not cond:
        bad.append(name)


def git(cwd, *a):
    return subprocess.run(["git", *a], cwd=cwd, capture_output=True, text=True, check=True).stdout.strip()


with tempfile.TemporaryDirectory() as d:
    repo = os.path.join(d, "r")
    os.makedirs(repo)
    git(repo, "init", "-q")
    git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "x")
    sha = git(repo, "rev-parse", "HEAD")
    out = os.path.join(d, "out")
    real = dict(t.CHECKS)

    t.CHECKS["op_new"] = lambda root: {"op_new": (True, "fine")}
    rc = t.main(["op_new", "--out", out], root=repo)
    rec = json.load(open(os.path.join(out, "op_new.json"), encoding="utf-8"))
    want("green check: exit 0, one record with this sha", rc == 0 and rec["sha"] == sha and rec["ok"] is True
         and rec["check"] == "op_new" and rec["line"] == "fine" and isinstance(rec["seconds"], float))

    t.CHECKS["content_steps"] = lambda root: {"content_steps": (True, "40 steps"), "cache_lints": (False, "RED varbit_width")}
    rc = t.main(["content_steps", "--out", out], root=repo)
    cl = json.load(open(os.path.join(out, "cache_lints.json"), encoding="utf-8"))
    cs = json.load(open(os.path.join(out, "content_steps.json"), encoding="utf-8"))
    want("content_steps writes both rows; a red one gives exit 1", rc == 1 and cs["ok"] is True and cl["ok"] is False
         and "varbit_width" in cl["line"])

    # Two failures (one red row, one crash) in one call: both are recorded and both are in the closing list.
    def crash(root):
        raise RuntimeError("git archive: no such commit")
    t.CHECKS["op_new"] = crash
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        rc = t.main(["op_new", "content_steps", "--out", out], root=repo)
    text = buf.getvalue()
    tail = text[text.find("TICKET-CHECKS RED"):]
    on = json.load(open(os.path.join(out, "op_new.json"), encoding="utf-8"))
    want("two failures: exit 1, the crash is a red record, and the closing list names both",
         rc == 1 and on["ok"] is False and "crashed: RuntimeError" in on["line"]
         and "TICKET-CHECKS RED 2 of the rows:" in tail and "RED op_new: crashed" in tail
         and "RED cache_lints: RED varbit_width" in tail
         and json.load(open(os.path.join(out, "content_steps.json"), encoding="utf-8"))["ok"] is True)
    t.CHECKS["op_new"] = lambda root: {"op_new": (True, "fine")}

    git(repo, "update-ref", "refs/remotes/origin/main", sha)
    os.environ.update(GITHUB_RUN_ID="7", GITHUB_RUN_ATTEMPT="2")
    t.main(["op_new", "--out", out], root=repo)
    rec0 = json.load(open(os.path.join(out, "op_new.json"), encoding="utf-8"))
    want("a record carries the run id and attempt", rec0["run"] == 7 and rec0["attempt"] == 2)
    del os.environ["GITHUB_RUN_ID"], os.environ["GITHUB_RUN_ATTEMPT"]
    t.main(["op_new", "--out", out], root=repo)
    want("outside a run, run and attempt are empty (the laptop then takes nothing)",
         json.load(open(os.path.join(out, "op_new.json"), encoding="utf-8"))["run"] is None)
    rec = json.load(open(os.path.join(out, "op_new.json"), encoding="utf-8"))
    here = os.path.dirname(os.path.abspath(__file__))
    blob = git(repo, "hash-object", os.path.join(here, "op_new.py"))
    want("a record carries the base, main and each checker's blob", rec["base"] == sha and rec["main"] == sha
         and rec["checkers"]["tools/ci/op_new.py"] == blob and set(rec["checkers"]) ==
         {"tools/ci/ticket_checks.py", "tools/ci/op_new.py", "tools/ci/content_steps.py", "tools/ci/file_trace.py"})
    git(repo, "update-ref", "-d", "refs/remotes/origin/main")

    want("an unknown check is refused (exit 2), nothing run", t.main(["nonsense", "--out", out], root=repo) == 2)
    want("no check named is refused", t.main(["--out", out], root=repo) == 2)
    want("outside a git checkout is refused", t.main(["op_new", "--out", out], root=d) == 2)

    t.CHECKS.clear()
    t.CHECKS.update(real)
    res = t.check_op_new(repo)
    want("op_new without origin/main is RED, not skipped", res["op_new"][0] is False and "did not run" in res["op_new"][1])
    git(repo, "update-ref", "refs/remotes/origin/main", sha)
    res = t.check_op_new(repo)
    want("op_new without the enriched cache is RED, not skipped",
         res["op_new"][0] is False and "no enriched game cache" in res["op_new"][1])

    calls = []
    t._run, orig = (lambda *a, **k: (calls.append(a), (_ for _ in ()).throw(subprocess.TimeoutExpired("x", 1800)))[1]), t._run
    res = t.check_content_steps(repo)
    t._run = orig
    want("content_steps timing out is RED in both rows",
         all(res[n][0] is False and "timed out after 1800" in res[n][1] for n in ("content_steps", "cache_lints")))

    t._run = lambda *a, **k: subprocess.CompletedProcess(a, 1, "no json here\n", "boom")
    res = t.check_content_steps(repo)
    t._run = orig
    want("content_steps printing no verdict is RED in both rows",
         all(res[n][0] is False and "did not run" in res[n][1] for n in ("content_steps", "cache_lints")))

    long = "x" * 5000
    rec = t.write(out, sha, "op_new", False, long, 1.23)
    want("a long line is cut to 1500 characters", len(rec["line"]) == 1500 and rec["seconds"] == 1.2)

    ex = os.path.join(d, "ex")
    os.makedirs(ex)
    with open(os.path.join(repo, "f.txt"), "w") as f:
        f.write("one\n")
    git(repo, "add", "f.txt")
    git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "y")
    src = t.export(git(repo, "rev-parse", "HEAD"), ex, repo)
    want("export gives exactly the sha's files", open(os.path.join(src, "f.txt")).read() == "one\n")

here = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "ticket_checks.py"), encoding="utf-8").read()
want("no laptop paths in ticket_checks.py", "C:/" not in here and "Users" not in here and ".claude" not in here)

print(f"{len(bad)} failed")
print(f"TICKET-CHECKS-FIXTURES cases={len(cases)} passed={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
