#!/usr/bin/env python3
"""Must-pass and must-fail cases for tools/ci/judge_files.py, in a made-up git repo."""
import io
import os
import re
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
import judge_files as jf  # noqa: E402

cases = []


def want(name, cond):
    cases.append((name, bool(cond)))


def git(d, *a, autocrlf="false"):
    return subprocess.run(["git", "-c", f"core.autocrlf={autocrlf}", "-C", d, *a], check=True, capture_output=True,
                          text=True).stdout


def put(d, p, text, nl="\n"):
    os.makedirs(os.path.dirname(os.path.join(d, p)), exist_ok=True)
    with open(os.path.join(d, p), "w", encoding="utf-8", newline=nl) as f:
        f.write(text)


def same(d, ref):
    out = io.StringIO()
    return jf.main(["same", d, ref], out), out.getvalue()


def repo(d):
    git(d, "init", "-q")
    git(d, "config", "user.email", "t@t")
    git(d, "config", "user.name", "t")
    for p in jf.JUDGE_FILES:
        put(d, p, f"# {p}\nline two\n")
    git(d, "add", "-A")
    git(d, "commit", "-q", "-m", "main")
    git(d, "branch", "main-ref")


with tempfile.TemporaryDirectory() as d:
    repo(d)
    b = jf.blobs(d)
    ids = {p: git(d, "rev-parse", f"HEAD:{p}").strip() for p in jf.JUDGE_FILES}
    want("blobs (D7): every judge file, its git blob id (what GitHub reports for main's copy)", b == ids)
    want("blobs at a ref equal HEAD's when nothing changed", jf.blobs_at(d, "main-ref") == b)
    want("same: green when the checkout is main's and clean", same(d, "main-ref")[0] == 0)
    # must-fail: R edits verify.py to say yes (committed)
    put(d, "tools/ci/verify.py", "# verify that says yes\n")
    git(d, "commit", "-q", "-am", "yes")
    rc, out = same(d, "main-ref")
    want("same must-fail: a committed edit of verify.py differs, and is named", rc == 1 and "tools/ci/verify.py" in out)
    want("differ: names only the edited file", jf.differ(jf.blobs(d), jf.blobs_at(d, "main-ref")) == ["tools/ci/verify.py"])
    git(d, "reset", "-q", "--hard", "main-ref")
    # must-fail: an edit left in the working tree (the code that runs is not the commit's)
    put(d, "tools/ci/rail_rows.py", "# rail rows that say yes\n")
    rc, out = same(d, "main-ref")
    want("same must-fail: an uncommitted edit of a judge file is not clean, and is named",
         rc == 1 and "not clean" in out and "tools/ci/rail_rows.py" in out)
    git(d, "checkout", "-q", "--", "tools/ci/rail_rows.py")
    put(d, "tools/ci/features.toml", "# signals that say yes\n")
    want("same must-fail: an edited data file (features.toml) is not clean either", same(d, "main-ref")[0] == 1)
    git(d, "checkout", "-q", "--", "tools/ci/features.toml")
    want("same: back to the commit is green again", same(d, "main-ref")[0] == 0)
    # must-fail: a judge file the commit lacks but the checkout has (untracked): the code that runs is not the commit's
    git(d, "rm", "-q", "--cached", "tools/ci/uses.py")
    git(d, "commit", "-q", "-m", "uses.py untracked")
    rc, out = same(d, "main-ref")
    want("same must-fail: an untracked judge file is not clean, and is named",
         rc == 1 and "not clean" in out and "tools/ci/uses.py" in out)
    git(d, "reset", "-q", "--hard", "main-ref")
    want("same: green again after the untracked case", same(d, "main-ref")[0] == 0)
    # D7: a CRLF checkout of the same commit (autocrlf) has the same blob ids, so the route is not dead on this laptop.
    crlf = os.path.join(d, "crlf")
    subprocess.run(["git", "-c", "core.autocrlf=true", "clone", "-q", d, crlf], check=True, capture_output=True)
    git(crlf, "config", "core.autocrlf", "true")
    with open(os.path.join(crlf, "tools/ci/verify.py"), "rb") as f:
        crlf_bytes = f.read()
    want("D7: the clone really has CRLF bytes", b"\r\n" in crlf_bytes)
    want("D7: a CRLF checkout of main's commit has main's blob ids", jf.blobs(crlf) == jf.blobs_at(d, "main-ref"))
    want("D7: ... and `same` is green there", same(crlf, "origin/main-ref")[0] == 0)
    # must-fail: the judge list itself edited (judge_files.py is one of its own files)
    put(d, "tools/ci/judge_files.py", "JUDGE_FILES = ()\n")
    git(d, "commit", "-q", "-am", "short list")
    want("same must-fail: judge_files.py edited (a shorter list) differs", same(d, "main-ref")[0] == 1)
    # must-fail: missing on both sides is never "same"
    git(d, "rm", "-q", "tools/ci/early_boot.py")
    git(d, "commit", "-q", "-m", "gone")
    rc, out = same(d, "HEAD")
    want("same must-fail: a judge file missing at both ends is not a match", rc == 1 and "tools/ci/early_boot.py" in out)
    want("blobs: a missing file is marked, never skipped", jf.blobs(d)["tools/ci/early_boot.py"] == jf.MISSING)
    rc, out = same(d, "no-such-ref")
    want("same must-fail: a ref git can't read is unreadable, exit 1", rc == 1 and "unreadable" in out)


def hung(*a, **kw):
    raise subprocess.TimeoutExpired("git", jf.GIT_TIMEOUT)


try:
    jf.blobs_at(".", "HEAD", run=hung)
    timed = False
except RuntimeError:
    timed = True
want("git calls are bounded: a hung git is a RuntimeError (unreadable), never a wait", timed)
want("parse_ls_tree: a tree or commit entry under a judge path is no blob (missing)", jf.parse_ls_tree(
    f"040000 tree {'1' * 40}\ttools/ci/verify.py\n160000 commit {'2' * 40}\ttools/ci/uses.py\n")["tools/ci/verify.py"] == jf.MISSING)
want("differ must-fail: a map with another file list differs everywhere",
     jf.differ({"x": "1"}, {"x": "1"}) == sorted({"x"} | set(jf.JUDGE_FILES)))
want("differ must-fail: a map missing one judge file differs", len(jf.differ(
    {p: "a" for p in jf.JUDGE_FILES[1:]}, {p: "a" for p in jf.JUDGE_FILES})) >= 1)
want("the code list is exactly the judges and every tools/ci module they import, at any depth (a new import is red here)",
     jf.closure(HERE) == jf.JUDGE_CODE and {"tools/ci/verify.py", "tools/ci/short_release.py", "tools/ci/reuse_lines.py",
                                             "tools/ci/judge_files.py"} <= set(jf.JUDGE_CODE))

# D5: every tools/ci or tools/quest-check data file a judge module names is in JUDGE_DATA, and each one exists.
NAME_RX = re.compile(r"[\"']([A-Za-z0-9_./-]*?([A-Za-z0-9_-]+\.(?:tsv|toml|txt)))[\"']")
named = set()
for p in jf.JUDGE_CODE:
    with open(os.path.join(ROOT, p), encoding="utf-8") as f:
        for full, base in NAME_RX.findall(f.read()):
            for cand in ([full] if "/" in full else []) + [f"tools/ci/{base}", f"tools/quest-check/{base}"]:
                if cand.startswith(("tools/ci/", "tools/quest-check/")) and os.path.isfile(os.path.join(ROOT, cand)):
                    named.add(cand)
                    break
want(f"D5: every data file a judge names is judged too (left out: {sorted(named - set(jf.JUDGE_DATA))})",
     named <= set(jf.JUDGE_DATA))
want(f"D5: every listed data file exists (gone: {[p for p in jf.JUDGE_DATA if not os.path.isfile(os.path.join(ROOT, p))]})",
     all(os.path.isfile(os.path.join(ROOT, p)) for p in jf.JUDGE_DATA))
want("D5: features.toml and sweeps.tsv are judge files", {"tools/ci/features.toml", "tools/ci/sweeps.tsv"} <= set(jf.JUDGE_FILES))
want("D5: the list has no duplicate and is code then data", len(set(jf.JUDGE_FILES)) == len(jf.JUDGE_FILES)
     and jf.JUDGE_FILES == jf.JUDGE_CODE + jf.JUDGE_DATA)
with tempfile.TemporaryDirectory() as d:
    for name, text in (("verify.py", "import os\nimport a_helper\n"), ("a_helper.py", "from b_deep import x\n"),
                       ("b_deep.py", "x = 1\n"), ("not_used.py", "")):
        with open(os.path.join(d, name), "w", encoding="utf-8") as f:
            f.write(text)
    want("closure: follows imports at any depth, leaves out modules nobody imports and the standard library",
         jf.closure(d, ("verify",)) == ("tools/ci/a_helper.py", "tools/ci/b_deep.py", "tools/ci/verify.py"))
want("usage", jf.main([], io.StringIO()) == 2)
import gate_eval as ge  # noqa: E402
want("gate_eval's copy of the list is this list (it is installed alone)", ge.JUDGE_FILES == jf.JUDGE_FILES)
with tempfile.TemporaryDirectory() as d:
    repo(d)
    ids = jf.blobs(d)
    listing = {}
    for p, blob in ids.items():
        listing.setdefault(os.path.dirname(p), []).append({"type": "file", "path": p, "sha": blob})

    def api(path, budget):
        if path.endswith("/branches/main"):
            return {"commit": {"sha": "m" * 40}}
        if "/contents/" in path:
            return listing[path.split("/contents/")[1].split("?")[0]]
        if "/runs?head_sha=" in path:
            return {"total_count": 0, "workflow_runs": []}
        if "/compare/" in path:  # 3.6 review (3): R is compared with main
            return {"behind_by": 0}
        raise RuntimeError(path)
    got = ge.early_facts("o/r", "a" * 40, api=api, ticket=lambda s: None, age=lambda: 12)
    want("gate_eval reads main's judge files as blob ids, the way judge_files names a checkout's", got and got["blobs"] == ids)

bad = [n for n, ok in cases if not ok]
for n in bad:
    print("FAIL " + n)
print(f"JUDGE-FILES-FIXTURES cases={len(cases)} ok={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
