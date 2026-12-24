#!/usr/bin/env python3
"""Must-pass and must-fail cases for tools/ci/judge_files.py, in a made-up git repo."""
import io
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import judge_files as jf  # noqa: E402

cases = []


def want(name, cond):
    cases.append((name, bool(cond)))


def git(d, *a):
    subprocess.run(["git", "-C", d, *a], check=True, capture_output=True)


def put(d, p, text):
    os.makedirs(os.path.dirname(os.path.join(d, p)), exist_ok=True)
    with open(os.path.join(d, p), "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


def same(d, ref):
    out = io.StringIO()
    return jf.main(["same", d, ref], out), out.getvalue()


with tempfile.TemporaryDirectory() as d:
    git(d, "init", "-q")
    git(d, "config", "user.email", "t@t")
    git(d, "config", "user.name", "t")
    for p in jf.JUDGE_FILES:
        put(d, p, f"# {p}\n")
    git(d, "add", "-A")
    git(d, "commit", "-q", "-m", "main")
    git(d, "branch", "main-ref")
    b = jf.blobs(d)
    want("blobs: every judge file, a sha256 each", set(b) == set(jf.JUDGE_FILES) and all(len(v) == 64 for v in b.values()))
    want("blobs at a ref equal the working tree's when nothing changed", jf.blobs_at(d, "main-ref") == b)
    want("same: green when the checkout is main's", same(d, "main-ref")[0] == 0)
    # must-fail: R edits verify.py to say yes
    put(d, "tools/ci/verify.py", "# verify that says yes\n")
    rc, out = same(d, "main-ref")
    want("same must-fail: an edited verify.py differs, and is named", rc == 1 and "tools/ci/verify.py" in out)
    want("differ: names only the edited file", jf.differ(jf.blobs(d), jf.blobs_at(d, "main-ref")) == ["tools/ci/verify.py"])
    put(d, "tools/ci/verify.py", "# tools/ci/verify.py\n")
    # must-fail: one byte, a line end
    with open(os.path.join(d, "tools/ci/rail_rows.py"), "w", encoding="utf-8", newline="\r\n") as f:
        f.write("# tools/ci/rail_rows.py\n")
    want("same must-fail: a line-end change is a change (bytes, not text)", same(d, "main-ref")[0] == 1)
    put(d, "tools/ci/rail_rows.py", "# tools/ci/rail_rows.py\n")
    # must-fail: the judge list itself edited (judge_files.py is one of its own files)
    put(d, "tools/ci/judge_files.py", "JUDGE_FILES = ()\n")
    want("same must-fail: judge_files.py edited (a shorter list) differs", same(d, "main-ref")[0] == 1)
    put(d, "tools/ci/judge_files.py", "# tools/ci/judge_files.py\n")
    want("same: back to main's bytes is green again", same(d, "main-ref")[0] == 0)
    # must-fail: missing on both sides is never "same"
    os.remove(os.path.join(d, "tools/ci/early_boot.py"))
    git(d, "rm", "-q", "--cached", "tools/ci/early_boot.py")
    git(d, "commit", "-q", "-m", "gone")
    rc, out = same(d, "HEAD")
    want("same must-fail: a judge file missing at both ends is not a match", rc == 1 and "tools/ci/early_boot.py" in out)
    want("blobs: a missing file is marked, never skipped", jf.blobs(d)["tools/ci/early_boot.py"] == jf.MISSING)
    # must-fail: an unknown ref
    rc, out = same(d, "no-such-ref")
    want("same must-fail: a ref git can't read is unreadable, exit 1", rc == 1 and "unreadable" in out)

want("differ must-fail: a map with another file list differs everywhere",
     jf.differ({"x": "1"}, {"x": "1"}) == sorted({"x"} | set(jf.JUDGE_FILES)))
want("differ must-fail: a map missing one judge file differs", len(jf.differ(
    {p: "a" for p in jf.JUDGE_FILES[1:]}, {p: "a" for p in jf.JUDGE_FILES})) >= 1)
want("the list is exactly the judges and every tools/ci module they import, at any depth (a new import is red here)",
     jf.closure(HERE) == jf.JUDGE_FILES and {"tools/ci/verify.py", "tools/ci/short_release.py", "tools/ci/reuse_lines.py",
                                              "tools/ci/judge_files.py"} <= set(jf.JUDGE_FILES))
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
    bare, work = os.path.join(d, "origin.git"), os.path.join(d, "work")
    subprocess.run(["git", "init", "-q", "--bare", bare], check=True)
    subprocess.run(["git", "clone", "-q", bare, work], check=True, capture_output=True)
    git(work, "config", "user.email", "t@t")
    git(work, "config", "user.name", "t")
    for p in jf.JUDGE_FILES:
        put(work, p, f"# {p}\n")
    git(work, "add", "-A")
    git(work, "commit", "-q", "-m", "main")
    git(work, "push", "-q", "origin", "HEAD:main")
    got = ge.main_judge_blobs(work)
    want("gate_eval hashes origin/main the way judge_files hashes a checkout", got == jf.blobs(work) == jf.blobs_at(work, "origin/main"))
    put(work, "tools/ci/verify.py", "# says yes\n")
    want("... and an edited checkout no longer matches main's", jf.blobs(work) != got)
    want("gate_eval: no origin to fetch -> None (the route is refused)", ge.main_judge_blobs(d) is None)

bad = [n for n, ok in cases if not ok]
for n in bad:
    print("FAIL " + n)
print(f"JUDGE-FILES-FIXTURES cases={len(cases)} ok={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
