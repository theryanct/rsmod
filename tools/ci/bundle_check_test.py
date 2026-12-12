#!/usr/bin/env python3
"""Fixtures for tools/ci/bundle_check.py (must-fail and must-pass), run in Batch boot.

Builds a scratch git repo per case (main + feature branches + an integ bundle) and fake check
records. Prints BUNDLE-CHECK-FIXTURES cases=N ok=K; exit 1 when any case decides wrongly.
Usage: python3 -I tools/ci/bundle_check_test.py
"""
import os
import shutil
import subprocess
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bundle_check  # noqa: E402

ENV = dict(os.environ, GIT_AUTHOR_NAME="t", GIT_AUTHOR_EMAIL="t@t", GIT_COMMITTER_NAME="t",
           GIT_COMMITTER_EMAIL="t@t", GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")
GOOD = {"checks": {"results": [{"feature": "boot", "status": "pass"}], "run": 123, "branch": "feat/x"},
        "review": {"verdict": "SHIP"}}


def g(repo, *a):
    return subprocess.run(["git", "-C", repo, *a], capture_output=True, text=True, check=True, env=ENV).stdout.strip()


def commit(repo, name):
    with open(os.path.join(repo, name), "w") as f:
        f.write(name)
    g(repo, "add", name)
    g(repo, "commit", "-q", "-m", name)
    return g(repo, "rev-parse", "HEAD")


def feature(repo, name):
    g(repo, "checkout", "-q", "-b", name, "main")
    sha = commit(repo, name.replace("/", "_"))
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", f"Merge {name}", name)
    return sha


def scratch():
    repo = tempfile.mkdtemp(prefix="bct-")
    g(repo, "init", "-q", "-b", "main")
    commit(repo, "m0")
    g(repo, "branch", "integ/b1")
    return repo


def case_good(repo):
    s = feature(repo, "feat/a")
    return {s: GOOD}


def case_main_merged_in(repo):
    s = feature(repo, "feat/a")
    g(repo, "checkout", "-q", "main")
    commit(repo, "m1")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Merge main", "main")
    return {s: GOOD}


def case_non_merge(repo):
    s = feature(repo, "feat/a")
    commit(repo, "fixup")
    return {s: GOOD}


def case_no_ship(repo):
    s = feature(repo, "feat/a")
    return {s: dict(GOOD, review={"verdict": "FIXES"})}


def case_failed_row(repo):
    s = feature(repo, "feat/a")
    bad = {"checks": dict(GOOD["checks"], results=[{"feature": "boot", "status": "pass"},
                                                   {"feature": "selected-tests", "status": "fail"}]),
           "review": {"verdict": "SHIP"}}
    return {s: bad}


def case_no_run(repo):
    s = feature(repo, "feat/a")
    return {s: {"checks": dict(GOOD["checks"], run=None), "review": {"verdict": "SHIP"}}}


def case_one_bad_of_two(repo):
    a = feature(repo, "feat/a")
    feature(repo, "feat/b")  # no record at all
    return {a: GOOD}


def case_octopus(repo):
    g(repo, "checkout", "-q", "-b", "feat/a", "main"); a = commit(repo, "fa")
    g(repo, "checkout", "-q", "-b", "feat/b", "main"); commit(repo, "fb")
    g(repo, "checkout", "-q", "integ/b1")
    g(repo, "merge", "-q", "--no-ff", "-m", "Octopus", "feat/a", "feat/b")
    return {a: GOOD}  # feat/b has no record; only parents[1] would have been checked


def case_rename_subject(repo):
    s = feature(repo, "feat/a")
    g(repo, "commit", "-q", "--amend", "-m", "Merge feat/a \u2190 \u0081 bytes")
    return {s: GOOD}


def case_empty(repo):
    return {}


CASES = [  # (name, builder, expected ok)
    ("pass: one gated constituent", case_good, True),
    ("pass (b): main merged into the bundle", case_main_merged_in, True),
    ("fail (a): non-merge commit on the bundle line", case_non_merge, False),
    ("fail (c): constituent without SHIP", case_no_ship, False),
    ("fail (c): constituent with a FAIL row", case_failed_row, False),
    ("fail (c): constituent record without run id", case_no_run, False),
    ("fail (c): second constituent has no record", case_one_bad_of_two, False),
    ("fail (a): octopus merge hides a constituent", case_octopus, False),
    ("pass: non-ASCII merge subject decodes", case_rename_subject, True),
    ("fail: bundle with no constituents", case_empty, False),
]


def main():
    ok = 0
    for name, build, want in CASES:
        repo = scratch()
        try:
            g(repo, "checkout", "-q", "integ/b1")
            recs = build(repo)
            got, lines, detail = bundle_check.check(repo, g(repo, "rev-parse", "HEAD"), recs.get, main_ref="main")
        finally:
            shutil.rmtree(repo, ignore_errors=True)
        good = got == want
        ok += good
        print(f"{'ok  ' if good else 'BAD '} {name}: got {'pass' if got else 'fail'} ({detail})")
        if not good:
            print("\n".join("     " + l for l in lines))
    print(f"BUNDLE-CHECK-FIXTURES cases={len(CASES)} ok={ok}")
    return 0 if ok == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
