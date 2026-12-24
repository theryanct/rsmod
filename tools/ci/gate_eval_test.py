#!/usr/bin/env python3
"""Fixtures for tools/ci/gate_eval.py (must-fail and must-pass), run in Batch boot.
Prints GATE-EVAL-FIXTURES cases=N ok=K; exit 1 when any case decides wrongly.
Usage: python3 -I tools/ci/gate_eval_test.py
"""
import os
import shutil
import subprocess
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gate_eval as ge  # noqa: E402

SHA = "a" * 40
REQ = ["checks", "review"]
PATHS = ["tools/ci/x.py"]
GREEN_CHECKS = [{"name": "rail-gate", "state": "SUCCESS"}, {"name": "build", "state": "SKIPPED"}]
REC = {
    "checks": {"paths": PATHS, "touched": ["boot"],
               "results": [{"feature": "boot", "status": "pass", "detail": "ok", "evidence": ["ev/boot.log"]}]},
    "review": {"verdict": "SHIP"},
}


def head(rec=REC, **over):
    kw = dict(sha=SHA, pinned=SHA, pr_paths=PATHS, pr_checks=GREEN_CHECKS,
              evidence_ok=lambda p: p == "ev/boot.log", require=REQ)
    kw.update(over)
    return ge.eval_head(rec, **kw)


def has(res, text):
    return (not res["ok"]) and any(text in p for p in res["problems"])


def rec_with(**checks):
    return {"checks": dict(REC["checks"], **checks), "review": REC["review"]}


GOOD = head()
STEP = {"commit": "c1", "commit_tree": "t1", "pr": 1, "head": "h1", "head_tree": "t1", "head_eval": GOOD}


def step(**over):
    return dict(STEP, **over)


def ancestry_cases():
    """ancestry_error on a scratch repo: forward ok, same ok, rollback and divergence refused."""
    d = tempfile.mkdtemp(prefix="ge-")
    try:
        def git(*a):
            return subprocess.run(["git", *a], cwd=d, capture_output=True, text=True, check=True).stdout.strip()
        git("init", "-q")
        git("config", "user.email", "t@t")
        git("config", "user.name", "t")
        git("commit", "-q", "--allow-empty", "-m", "a")
        a = git("rev-parse", "HEAD")
        git("commit", "-q", "--allow-empty", "-m", "b")
        b = git("rev-parse", "HEAD")
        git("checkout", "-q", a)
        git("commit", "-q", "--allow-empty", "-m", "side")
        side = git("rev-parse", "HEAD")
        return [
            ("ancestry: forward target ok", ge.ancestry_error(d, a, b), None),
            ("ancestry: target == live ok (empty range)", ge.ancestry_error(d, b, b), None),
            ("ancestry: rolled-back target refused", ge.ancestry_error(d, b, a) is not None, True),
            ("ancestry: diverged target refused", ge.ancestry_error(d, b, side) is not None, True),
        ]
    finally:
        shutil.rmtree(d, ignore_errors=True)


MAIN, BLOBS = "m" * 40, {"tools/ci/verify.py": "1" * 64, "tools/ci/judge_files.py": "2" * 64}
EARLY = {"sha": SHA, "main": MAIN, "early_run": 7, "early_main": MAIN, "ticket": {"sha": SHA, "age_h": 1.5, "integ_shape": "ok"},
         "short": "SHORT-RELEASE yes", "judge_blobs": dict(BLOBS)}


def early(main_blobs=BLOBS, **over):
    return head(rec=rec_with(route="early", early=dict(EARLY, **over)), main_blobs=main_blobs)


def early_cases():
    """Release 3 F4: the early route passes only with every field, for this commit, on verify's main, judged by main's copy."""
    out = [("early: every field right, judged by main's copy -> pass", early()["ok"], True),
           ("early: the version verify reads is 1, an int", (type(ge.EARLY_ROUTE), ge.EARLY_ROUTE), (int, 1)),
           ("early must-fail: no main blobs given (an old merge_gate)", has(early(main_blobs=None), "were not given here"), True),
           ("early must-fail: R's edited verify.py (blobs differ)", has(early(judge_blobs=dict(BLOBS, **{"tools/ci/verify.py": "9" * 64})),
                                                                       "another copy than origin/main's: tools/ci/verify.py"), True),
           ("early must-fail: a judge file left out of the record", has(early(judge_blobs={"tools/ci/verify.py": "1" * 64}),
                                                                       "tools/ci/judge_files.py"), True),
           ("early must-fail: missing at both ends is no match", has(early(main_blobs={"tools/ci/verify.py": "missing"},
                                                                          judge_blobs={"tools/ci/verify.py": "missing"}), "another copy"), True),
           ("early must-fail: empty blobs at both ends", has(early(main_blobs={}, judge_blobs={}), "another copy"), True),
           ("early must-fail: judge_blobs not a map", has(early(judge_blobs="x"), "another copy"), True),
           ("early must-fail: record for another commit", has(early(sha="b" * 40), "another commit"), True),
           ("early must-fail: early run judged on another main", has(early(early_main="n" * 40), "another main"), True),
           ("early must-fail: no main named", has(early(main="", early_main=""), "another main"), True),
           ("early must-fail: ticket for R's parent", has(early(ticket=dict(EARLY["ticket"], sha="p" * 40)), "no ticket"), True),
           ("early must-fail: ticket integ_shape not ok", has(early(ticket=dict(EARLY["ticket"], integ_shape="no")), "no ticket"), True),
           ("early must-fail: ticket not a map", has(early(ticket="ok"), "no ticket"), True),
           ("early must-fail: unknown route", has(head(rec=rec_with(route="late")), "unknown route 'late'"), True),
           ("early: a record with no route is judged as before (main_blobs unused)", head(main_blobs=None)["ok"], True)]
    for k in ge.EARLY_FIELDS:
        e = {x: v for x, v in EARLY.items() if x != k}
        out.append((f"early must-fail: field {k} missing", has(head(rec=rec_with(route="early", early=e), main_blobs=BLOBS),
                                                                f"lacks {k}"), True))
    out.append(("early must-fail: no early part at all", has(head(rec=rec_with(route="early"), main_blobs=BLOBS), "lacks sha"), True))
    return out


CASES = [
    # eval_head: parity with merge_gate.gate()
    ("pass: all green", GOOD["ok"], True),
    ("fail: not pinned", has(head(pinned=None), "add --match-head-commit"), True),
    ("fail: pinned too short", has(head(pinned="aaaaaa"), "add --match-head-commit"), True),
    ("fail: pinned another sha", has(head(pinned="b" * 40), "add --match-head-commit"), True),
    ("pass: short pin of 7+ chars, any case", head(pinned="AAAAAAA")["ok"], True),
    ("fail: no record", has(head(rec={}), "no check run recorded"), True),
    ("fail: unreadable PR file list", has(head(pr_paths=None), "could not read the PR file list"), True),
    ("parity: file list unread but no checks -> no file-list message",
     any("file list" in p for p in head(rec={"review": REC["review"]}, pr_paths=None)["problems"]), False),
    ("fail: paths differ", has(head(pr_paths=["other.py"]), "recorded changed paths differ"), True),
    ("pass: blank lines in the PR file list ignored", head(pr_paths=PATHS + [""])["ok"], True),
    ("fail: no touched rows", has(head(rec=rec_with(touched=[])), "lists no touched features"), True),
    ("fail: touched row not run", has(head(rec=rec_with(touched=["boot", "bundle"])), "bundle: not run"), True),
    ("fail: row failed", has(head(rec=rec_with(results=[dict(REC["checks"]["results"][0], status="fail")])), "boot: fail"), True),
    ("fail: evidence missing", has(head(evidence_ok=lambda p: False), "no evidence file"), True),
    ("fail: no review", has(head(rec={"checks": REC["checks"]}), "no independent review"), True),
    ("fail: review FIXES", has(head(rec=dict(REC, review={"verdict": "FIXES"})), "review verdict is FIXES"), True),
    ("pass: review not required", head(rec={"checks": REC["checks"]}, require=["checks"])["ok"], True),
    ("fail: CI unreadable", has(head(pr_checks=None), "could not read GitHub CI checks"), True),
    ("fail: CI red", has(head(pr_checks=[{"name": "rail-gate", "state": "FAILURE"}]), "rail-gate=FAILURE"), True),
    ("fail: CI pending", has(head(pr_checks=[{"name": "rail-gate", "state": "PENDING"}]), "not green"), True),
    # eval_range
    ("range: all pass -> last_good = target",
     ge.eval_range("L", [step(), step(commit="c2")])["last_good"], "c2"),
    ("range: all pass -> ok", ge.eval_range("L", [step(), step(commit="c2")])["ok"], True),
    ("range: middle fail -> prefix ends before it",
     ge.eval_range("L", [step(), step(commit="c2", pr=None, head=None, head_eval=None), step(commit="c3")])["last_good"], "c1"),
    ("range: middle fail -> stop names it",
     ge.eval_range("L", [step(), step(commit="c2", head_tree="tX")])["stop"]["commit"], "c2"),
    ("range (f): first step fails -> last_good = live head",
     ge.eval_range("L", [step(head_eval={"ok": False, "problems": ["x"]})])["last_good"], "L"),
    ("range (f): empty range -> ok, last_good = live head", ge.eval_range("L", []), {"ok": True, "last_good": "L", "stop": None, "steps": []}),
    ("range: direct push (no PR) fails", ge.eval_range("L", [step(pr=None, head=None, head_eval=None)])["ok"], False),
    ("range: stale head (tree mismatch) fails", ge.eval_range("L", [step(head_tree="t2")])["ok"], False),
    ("range (g): unknown head tree fails", ge.eval_range("L", [step(head_tree=None)])["ok"], False),
    ("range (g): unknown commit tree fails", ge.eval_range("L", [step(commit_tree=None)])["ok"], False),
    ("range: head not evaluated fails", ge.eval_range("L", [step(head_eval=None)])["ok"], False),
    ("range: an 'override' key is not honoured",
     ge.eval_range("L", [step(head_tree="t2", override="Ryan said so")])["ok"], False),
] + ancestry_cases() + early_cases()


def main():
    good_n = 0
    for name, got, want in CASES:
        good = got == want
        good_n += good
        print(f"{'ok  ' if good else 'BAD '} {name}" + ("" if good else f": got {got!r}, want {want!r}"))
    print(f"GATE-EVAL-FIXTURES cases={len(CASES)} ok={good_n}")
    return 0 if good_n == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
