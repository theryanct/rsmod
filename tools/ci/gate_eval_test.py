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


MAIN, NOW = "m" * 40, 1_800_000_000.0
EPATHS = ["content/quests/src/main/kotlin/X.kt"]
BLOBS = {p: f"{i:040x}" for i, p in enumerate(ge.JUDGE_FILES, 1)}
EARLY = {"sha": SHA, "main": MAIN, "early_run": 7, "early_main": MAIN, "ticket": {"sha": SHA, "age_h": 1.5, "integ_shape": "ok"},
         "judge_blobs": dict(BLOBS), "version": 1}
GOOD_JOBS = dict.fromkeys(ge.EARLY_JOBS, "success")


def erun(rid=7, at="2026-12-24T01:00:00Z", status="completed", conclusion="success", main=MAIN, jobs=None, short=True):
    return {"id": rid, "status": status, "conclusion": conclusion, "created_at": at, "main": main, "short": short,
            "jobs": dict(GOOD_JOBS) if jobs is None else jobs}


TICKET = {"sha": SHA, "ok": True, "integ_shape": "ok", "at": NOW - 3600}
FACTS = {"main": MAIN, "blobs": dict(BLOBS), "runs": [erun()], "behind": 0, "ticket": dict(TICKET), "max_age_h": 12, "now": NOW}


def early(facts="good", paths=EPATHS, **over):
    f = FACTS if facts == "good" else facts
    rec = {"checks": dict(REC["checks"], paths=paths, route="early", early=dict(EARLY, **over)), "review": REC["review"]}
    return head(rec=rec, pr_paths=paths, early=f)


def fact(**over):
    return dict(FACTS, **over)


def early_cases():
    """Release 3 F4 + 3.6 D5-D7: the early route passes only when every value matches what the gate read itself."""
    out = [("early: every field right, every value the gate read -> pass", early()["ok"], True),
           ("early: the version verify reads is 1, an int", (type(ge.EARLY_ROUTE), ge.EARLY_ROUTE), (int, 1)),
           ("early must-fail: the facts could not be read in time (None)", has(early(facts=None), "could not be read here in time"), True)]
    # B1 (install review): every route value verify really writes is judged exactly as with no route at all.
    for route in ("normal", "docs", "mismatch", "empty", "early-shut", None):
        rec = rec_with(route=route) if route else REC
        out.append((f"B1: route {route!r} on a real-shaped record is judged as before (pass, early facts unused)",
                    head(rec=rec, early=None)["ok"], True))
        out.append((f"B1: route {route!r} keeps every old refusal (CI red still red)",
                    has(head(rec=rec, pr_checks=[{"name": "rail-gate", "state": "FAILURE"}]), "rail-gate=FAILURE"), True))
    out.append(("B1 must-fail: 'early' in another case is not the early route, and not a pass of it either",
                head(rec=rec_with(route="Early"))["ok"], True))
    # D5: never early when the release touches tools/ or .github/, read from the PR's own list.
    for p in ("tools/ci/verify.py", "tools/ci/features.toml", ".github/workflows/batch-boot.yml", "tools/quest-check/qh_steps.tsv"):
        out.append((f"D5 must-fail: the release changes {p}", has(early(paths=EPATHS + [p]), "never early"), True))
    out.append(("D5: a path that only starts like tools (toolsx/) is no tools/ path", early(paths=EPATHS + ["toolsx/a"])["ok"], True))
    out.append(("D5 must-fail: the PR file list unread", has(head(rec={"checks": dict(REC["checks"], paths=EPATHS, route="early",
               early=EARLY), "review": REC["review"]}, pr_paths=None, early=FACTS), "PR's file list could not be read"), True))
    # D6: each value against the gate's own reading.
    for v in (2, 1.0, True, "1", None):
        out.append((f"D6 must-fail: record version {v!r}", has(early(version=v), "record version"), True))
    # 3.6 review (2): main's short_release answer is the early run's mark, read by the gate; the record's word is not read.
    for name, runs in (("no short mark", [erun(short=False)]), ("a short mark of no answer", [erun(short=None)])):
        out.append((f"review (2) must-fail: the picked early run left {name}", has(early(facts=fact(runs=runs)), "no mark of main's short_release yes"), True))
    out.append(("review (2): a record that still says short 'no' is not read (the mark decides)", early(short="SHORT-RELEASE no")["ok"], True))
    out.append(("review (2) must-fail: the short mark on an older run, not the picked one", has(early(facts=fact(runs=[
        erun(6, at="2026-12-24T00:00:00Z"), erun(7, short=False)])), "no mark of main's short_release yes"), True))
    names = [f"early-short-{SHA}-{MAIN}-a1", f"early-{SHA}-{MAIN}"]
    out += [("review (2): short_mark: exactly this commit on exactly this main", ge.short_mark(names, SHA, MAIN, 1), True),
            ("review (2) must-fail: short_mark of another main", ge.short_mark(names, SHA, "n" * 40, 1), False),
            ("review (2) must-fail: short_mark of another commit", ge.short_mark(names, "b" * 40, MAIN, 1), False),
            ("review (2) must-fail: the early mark alone is no short mark", ge.short_mark([f"early-{SHA}-{MAIN}"], SHA, MAIN, 1), False),
            ("review (2): the record format has no short field", "short" in ge.EARLY_FIELDS, False)]
    # 3.6 writer review (4): only rail-gate's newest attempt's mark counts; the attempt is in the mark's name, no clock.
    out += [("writer review (4) must-fail: after a rerun, only attempt 1's mark is listed",
             ge.short_mark(names, SHA, MAIN, 2), False),
            ("writer review (4): attempt 2's mark beside attempt 1's", ge.short_mark(names + [f"early-short-{SHA}-{MAIN}-a2"], SHA, MAIN, 2), True),
            ("writer review (4) must-fail: the old unnumbered mark is no mark", ge.short_mark([f"early-short-{SHA}-{MAIN}"], SHA, MAIN, 1), False),
            ("writer review (4) must-fail: no attempt, a bool, a string, 0, a negative: no mark",
             [ge.short_mark(names, SHA, MAIN, a) for a in (None, True, "1", 0, -1)], [False] * 5),
            ("writer review (4): rail_attempt reads the one rail-gate job's run_attempt",
             ge.rail_attempt([{"name": "boot", "run_attempt": 1}, {"name": "rail-gate", "run_attempt": 3}]), 3),
            ("writer review (4) must-fail: rail_attempt with no rail-gate, two, no attempt, a bool or a string -> None",
             [ge.rail_attempt(j) for j in ([], [{"name": "rail-gate", "run_attempt": 1}] * 2, [{"name": "rail-gate"}],
                                           [{"name": "rail-gate", "run_attempt": True}], [{"name": "rail-gate", "run_attempt": "2"}])],
             [None] * 5)]
    # 3.6 review (3): R holds main, by GitHub's compare main...R.
    for b in (1, 7, None, "0", 0.0, True):
        out.append((f"review (3) must-fail: R behind main by {b!r}", has(early(facts=fact(behind=b)), "R is not built on main"), True))
    out += [("D6 must-fail: record for another commit", has(early(sha="b" * 40), "another commit"), True),
            ("D6 must-fail: the record's main is not main as the gate read it (main moved)",
             has(early(facts=fact(main="n" * 40, runs=[erun(main="n" * 40)])), "is not main"), True),
            ("D6 must-fail: main and early_main agree with each other but not with the gate's main",
             has(early(main="n" * 40, early_main="n" * 40), "is not main"), True),
            ("D6 must-fail: early_main differs", has(early(early_main="n" * 40), "judged on main"), True),
            ("D6 must-fail: the gate could not read main", has(early(facts=fact(main=None)), "is not main"), True)]
    for name, runs in (("an older run than the newest", [erun(7, at="2026-12-24T01:00:00Z"), erun(8, at="2026-12-24T02:00:00Z")]),
                       ("a newer red run", [erun(), erun(8, at="2026-12-24T02:00:00Z", conclusion="failure")]),
                       ("a newer unfinished run", [erun(), erun(8, at="2026-12-24T02:00:00Z", status="in_progress", conclusion=None)]),
                       ("a newer run without its mark", [erun(), erun(8, at="2026-12-24T02:00:00Z", main=None)]),
                       ("the run judged on another main", [erun(main="n" * 40)]),
                       ("its rail-gate skipped", [erun(jobs=dict(GOOD_JOBS, **{"rail-gate": "skipped"}))]),
                       ("its base / unit missing", [erun(jobs={k: v for k, v in GOOD_JOBS.items() if k != "base / unit"})]),
                       ("no early run at all", [])):
        out.append((f"D6 must-fail: early_run 7 with {name}", has(early(facts=fact(runs=runs)), "the gate's pick is"), True))
    out.append(("D6: the newest green run is the record's -> pass, older red ones don't matter",
                early(facts=fact(runs=[erun(5, at="2026-12-24T00:00:00Z", conclusion="failure"), erun()]))["ok"], True))
    for name, t in (("no ticket file", None), ("not passed", dict(TICKET, ok=False)), ("ok as text", dict(TICKET, ok="true")),
                    ("integ_shape not ok", dict(TICKET, integ_shape="no")), ("13 h old", dict(TICKET, at=NOW - 13 * 3600)),
                    ("from the future", dict(TICKET, at=NOW + 3600)), ("no time", {k: v for k, v in TICKET.items() if k != "at"}),
                    ("time as text", dict(TICKET, at=str(NOW)))):
        out.append((f"D6 must-fail: the real ticket {name}", early(facts=fact(ticket=t))["ok"], False))
    out += [("D6: the record's own age_h is never read (999 h, real ticket 1 h old: pass)",
             early(ticket=dict(EARLY["ticket"], age_h=999))["ok"], True),
            ("D6 must-fail: the full-run gate's MAX_AGE_H unreadable", has(early(facts=fact(max_age_h=None)), "age can't be told"), True),
            ("D6 must-fail: the record's ticket for R's parent", has(early(ticket=dict(EARLY["ticket"], sha="p" * 40)), "not for this commit"), True),
            ("D6 must-fail: the record's ticket not a map", has(early(ticket="ok"), "not for this commit"), True),
            ("D6: a ticket 11.9 h old passes", early(facts=fact(ticket=dict(TICKET, at=NOW - 11.9 * 3600)))["ok"], True),
            # 3.6 review: the ticket file's own sha is compared, not only its name; a NaN or infinite age is no age.
            ("ticket must-fail: the file under this commit's name names another commit, or none",
             [has(early(facts=fact(ticket=t)), "names another commit") for t in (dict(TICKET, sha="p" * 40),
                                                                                 {k: v for k, v in TICKET.items() if k != "sha"})],
             [True, True]),
            ("ticket must-fail: a NaN or infinite time, now or MAX_AGE_H, or MAX_AGE_H 0 or less: age can't be told",
             [has(early(facts=fact(**f)), "age can't be told") for f in (
                 {"ticket": dict(TICKET, at=float("nan"))}, {"now": float("nan")}, {"max_age_h": float("nan")},
                 {"max_age_h": float("inf")}, {"ticket": dict(TICKET, at=float("-inf"))}, {"max_age_h": 0},
                 {"max_age_h": -5})], [True] * 7)]
    # D7: blob ids, every judge file, main's read by the gate.
    one = ge.JUDGE_FILES[0]
    out += [("D7 must-fail: R's edited verify.py (blob ids differ)",
             has(early(judge_blobs=dict(BLOBS, **{"tools/ci/verify.py": "9" * 40})), "another copy"), True),
            ("D7 must-fail: R's edited features.toml (data counts too)",
             has(early(judge_blobs=dict(BLOBS, **{"tools/ci/features.toml": "9" * 40})), "another copy"), True),
            ("D7 must-fail: a judge file left out of the record", has(early(judge_blobs={one: BLOBS[one]}), "another copy"), True),
            ("D7 must-fail: a file main lacks", has(early(facts=fact(blobs=dict(BLOBS, **{one: "missing"}))), "could not all be read"), True),
            ("D7 must-fail: main's list short of a file", has(early(facts=fact(blobs={one: BLOBS[one]})), "could not all be read"), True),
            ("D7 must-fail: judge_blobs not a map", has(early(judge_blobs="x"), "another copy"), True)]
    for k in ge.EARLY_FIELDS:
        e = {x: v for x, v in EARLY.items() if x != k}
        rec = {"checks": dict(REC["checks"], paths=EPATHS, route="early", early=e), "review": REC["review"]}
        out.append((f"early must-fail: field {k} missing", has(head(rec=rec, pr_paths=EPATHS, early=FACTS), f"lacks {k}"), True))
    out.append(("early must-fail: no early part at all", has(head(rec={"checks": dict(REC["checks"], paths=EPATHS, route="early"),
               "review": REC["review"]}, pr_paths=EPATHS, early=FACTS), "lacks sha"), True))
    return out + parity_cases() + facts_cases() + collect_cases()


def parity_cases():
    """The copies in gate_eval (installed alone) stay the repo's: early_boot.decide / NEEDED / early_main, judge_files' list."""
    import early_boot
    import judge_files
    sets = [[], [erun()], [erun(), erun(8, at="2026-12-24T02:00:00Z", conclusion="failure")],
            [erun(status="queued", conclusion=None)], [erun(main=None)], [erun(main="n" * 40)],
            [erun(jobs=dict(GOOD_JOBS, boot="skipped"))], [erun(7, at="2026-12-24T01:00:00Z"), erun(6, at="2026-12-24T01:00:00Z")]]
    names = [[], [f"early-{SHA}-{MAIN}"], [f"early-{SHA}-{MAIN}", f"early-{SHA}-{'n' * 40}"], [f"early-{SHA}-short"],
             ["server-install-x", f"early-{'b' * 40}-{MAIN}"]]
    return [("parity: early_pick == early_boot.decide on every run set",
             [ge.early_pick(r, MAIN) for r in sets] == [early_boot.decide(r, MAIN) for r in sets], True),
            ("parity: EARLY_JOBS == early_boot.NEEDED", ge.EARLY_JOBS, tuple(early_boot.NEEDED)),
            ("parity: early_mark == early_boot.early_main", [ge.early_mark(n, SHA) for n in names],
             [early_boot.early_main(n, SHA) for n in names]),
            ("parity: JUDGE_FILES == judge_files.JUDGE_FILES", ge.JUDGE_FILES, judge_files.JUDGE_FILES)]


class Clock:
    def __init__(self, step=0.0):
        self.t, self.step = 0.0, step

    def __call__(self):
        self.t += self.step
        return self.t


def fake_api(over=None, calls=None):
    """GitHub for early_facts: main, both folders, R's runs (one early, one integ), artifacts and jobs."""
    over = over or {}

    def api(path, budget):
        budget.left()
        if calls is not None:
            calls.append(path)
        for k, v in over.items():
            if k in path:
                if isinstance(v, Exception):
                    raise v
                return v
        if path.endswith("/branches/main"):
            return {"commit": {"sha": MAIN}}
        if "/contents/" in path:
            d = path.split("/contents/")[1].split("?")[0]
            return [{"type": "file", "path": p, "sha": b} for p, b in BLOBS.items() if p.startswith(d + "/")] + [
                {"type": "dir", "path": d + "/fixtures", "sha": "f" * 40}]
        if "/runs?head_sha=" in path:
            return {"total_count": 2, "workflow_runs": [
                {"id": 7, "head_sha": SHA, "head_branch": "early/r", "status": "completed", "conclusion": "success",
                 "created_at": "2026-12-24T01:00:00Z"},
                {"id": 9, "head_sha": SHA, "head_branch": "integ/r", "status": "completed", "conclusion": "failure",
                 "created_at": "2026-12-24T03:00:00Z"}]}
        if path.endswith("/artifacts?per_page=100"):
            return {"total_count": 2, "artifacts": [{"name": f"early-{SHA}-{MAIN}"}, {"name": f"early-short-{SHA}-{MAIN}-a1"}]}
        if "/compare/" in path:
            return {"behind_by": 0, "ahead_by": 1}
        if "/jobs?filter=latest" in path:
            return {"total_count": len(ge.EARLY_JOBS),
                    "jobs": [{"name": j, "conclusion": "success", "run_attempt": 1} for j in ge.EARLY_JOBS]}
        raise RuntimeError("unexpected " + path)
    return api


def facts_of(**kw):
    kw.setdefault("api", fake_api())
    kw.setdefault("budget", ge.Budget(clock=Clock()))
    return ge.early_facts("o/r", SHA, now=NOW, ticket=lambda s: dict(TICKET) if s == SHA else None, age=lambda: 12, **kw)


def facts_cases():
    """early_facts: what it reads, and that any error or a spent budget is None (refused), never a half answer (B3)."""
    calls = []
    got = facts_of(api=fake_api(calls=calls))
    deploy = []
    facts_of(api=fake_api(calls=deploy), main="d" * 40)
    out = [("facts: GitHub's main, every judge blob, the early run only, the real ticket and the age",
            got == FACTS, True),
           ("facts: a whole early record passes on what early_facts read", early(facts=got)["ok"], True),
           ("facts (D8): with main given (deploy) the branch is not read and the blobs come at that commit",
            (any("branches/main" in c for c in deploy), all("ref=" + "d" * 40 in c for c in deploy if "/contents/" in c)), (False, True)),
           ("facts: the run list's jobs are read with filter=latest", any("jobs?filter=latest" in c for c in calls), True),
           ("facts (review 3): R is compared with exactly the main read", any(c.endswith(f"/compare/{MAIN}...{SHA}") for c in calls), True),
           ("facts (review 3, D8): at deploy, compared with the merge's first parent", any(c.endswith("/compare/" + "d" * 40 + f"...{SHA}") for c in deploy), True),
           ("facts (review 2): the short mark of another main is not read as this one's",
            facts_of(api=fake_api({"artifacts?per_page": {"artifacts": [{"name": f"early-{SHA}-{MAIN}"}, {"name": f"early-short-{SHA}-{'n' * 40}-a1"}]}}))["runs"][0]["short"], False),
           ("facts (writer review 4) must-fail: rail-gate rerun (attempt 2), only attempt 1's mark listed",
            facts_of(api=fake_api({"jobs?filter=latest": {"total_count": len(ge.EARLY_JOBS), "jobs": [
                {"name": j, "conclusion": "success", "run_attempt": 2 if j == "rail-gate" else 1} for j in ge.EARLY_JOBS]}}))["runs"][0]["short"], False)]
    for name, over in (("GitHub fails on main", {"branches/main": RuntimeError("x")}),
                       ("a folder listing fails", {"contents/tools/quest-check": RuntimeError("x")}),
                       ("the run list fails", {"runs?head_sha": RuntimeError("x")}),
                       ("a call times out", {"artifacts": ge.subprocess.TimeoutExpired("gh", 8)}),
                       ("more runs than one page", {"runs?head_sha": {"total_count": 101, "workflow_runs": []}}),
                       ("more early runs than EARLY_MAX_RUNS", {"runs?head_sha": {"total_count": 6, "workflow_runs": [
                           {"id": i, "head_sha": SHA, "head_branch": "early/r", "status": "completed", "conclusion": "success",
                            "created_at": "2026-12-24T01:00:00Z"} for i in range(6)]}}),
                       ("main's answer has no sha", {"branches/main": {}}),
                       ("an artifact list cut short (writer review 3)", {"artifacts?per_page": {"total_count": 3, "artifacts": [
                           {"name": f"early-{SHA}-{MAIN}"}, {"name": f"early-short-{SHA}-{MAIN}-a1"}]}}),
                       ("a job list cut short (writer review 3)", {"jobs?filter=latest": {"total_count": 9, "jobs": [
                           {"name": j, "conclusion": "success", "run_attempt": 1} for j in ge.EARLY_JOBS]}}),
                       ("the compare fails", {"/compare/": RuntimeError("x")})):
        out.append((f"facts must-fail: {name} -> None", facts_of(api=fake_api(over)), None))
    out.append(("facts must-fail (B3): the budget spent half way -> None", facts_of(budget=ge.Budget(total=3, clock=Clock(1.0))), None))
    b = ge.Budget(total=20, clock=Clock(0.0))
    out.append(("budget: one call gets at most EARLY_CALL_S", b.left(), ge.EARLY_CALL_S))
    out.append(("budget (B3): the whole early lookup fits beside v30's ~48 s in the hook's 90 s",
                ge.EARLY_BUDGET_S + 48 < 90 and ge.EARLY_CALL_S <= ge.EARLY_BUDGET_S, True))
    try:
        ge.Budget(total=0, clock=Clock(0.0)).left()
        spent = False
    except TimeoutError:
        spent = True
    out.append(("budget: nothing left raises (the caller turns it into None)", spent, True))
    d = tempfile.mkdtemp(prefix="ge-age-")
    try:
        def age(text):
            p = os.path.join(d, "frg.py")
            with open(p, "w", encoding="utf-8") as f:
                f.write(text)
            return ge.max_age_h(p)
        out += [("max_age_h: the installed gate's MAX_AGE_H = 12", age("import os\nMAX_AGE_H = 12\n"), 12),
                ("max_age_h must-fail: True", age("MAX_AGE_H = True\n"), None),
                ("max_age_h must-fail: twice", age("MAX_AGE_H = 12\nMAX_AGE_H = 99\n"), None),
                ("max_age_h must-fail: computed", age("MAX_AGE_H = 6 * 2\n"), None),
                ("max_age_h must-fail: 0", age("MAX_AGE_H = 0\n"), None),
                ("max_age_h must-fail: negative", age("MAX_AGE_H = -12\n"), None),
                ("max_age_h must-fail: a float", age("MAX_AGE_H = 12.0\n"), None),
                ("max_age_h must-fail: text", age("MAX_AGE_H = '12'\n"), None),
                ("max_age_h must-fail: only inside a function (not top-level)", age("def f():\n    MAX_AGE_H = 12\n"), None),
                ("max_age_h must-fail: annotated twice (one plain, one annotated)", age("MAX_AGE_H = 12\nMAX_AGE_H: int = 99\n"), None),
                ("max_age_h must-fail: also set by a tuple", age("MAX_AGE_H = 12\nMAX_AGE_H, X = 99, 1\n"), None),
                ("max_age_h must-fail: no file", ge.max_age_h(os.path.join(d, "none.py")), None)]
        with open(os.path.join(d, SHA + ".json"), "w", encoding="utf-8") as f:
            f.write('{"ok": true, "at": 5, "integ_shape": "ok"}')
        with open(os.path.join(d, "b" * 40 + ".json"), "w", encoding="utf-8") as f:
            f.write("{not json")
        out += [("read_ticket: the file for the commit", ge.read_ticket(SHA, d), {"ok": True, "at": 5, "integ_shape": "ok"}),
                ("read_ticket must-fail: bad JSON -> None", ge.read_ticket("b" * 40, d), None),
                ("read_ticket must-fail: no file -> None", ge.read_ticket("c" * 40, d), None)]
    finally:
        shutil.rmtree(d, ignore_errors=True)
    return out


def collect_cases():
    """D8: the deploy range gives an early head the facts at its merge's first parent and the merge's time."""
    seen = []
    rec = {"checks": dict(REC["checks"], paths=EPATHS, route="early", early=dict(EARLY)), "review": REC["review"]}
    answers = {("git", "rev-list"): "c1", ("git", "rev-parse"): MAIN, ("git", "show"): str(int(NOW)),
               ("gh", "api"): '[{"number": 4, "merge_commit_sha": "c1", "merged_at": "x", "head": {"sha": "%s"}}]' % SHA,
               ("gh", "pr"): None, ("git", "fetch"): ""}

    def run(args, cwd, timeout=60):
        if args[:3] == ["gh", "pr", "diff"]:
            return "\n".join(EPATHS)
        if args[:3] == ["gh", "pr", "checks"]:
            return '[{"name": "rail-gate", "state": "SUCCESS"}]'
        if args[:2] == ["git", "rev-parse"] and args[2].endswith("^{tree}"):
            return "t1"
        return answers.get(tuple(args[:2]))

    def facts(repo, sha, main=None, now=None):
        seen.append((sha, main, now))
        return dict(FACTS, main=main, now=now)
    saved = ge._run, ge.ancestry_error
    ge._run, ge.ancestry_error = run, (lambda cwd, a, b: None)
    try:
        steps, err = ge.collect("o/r", "L", "c1", ".", require=REQ, load_record=lambda s: rec,
                                evidence_ok=lambda p: True, facts=facts)
    finally:
        ge._run, ge.ancestry_error = saved
    return [("D8: collect asks the facts at the merge's first parent and the merge's time", seen, [(SHA, MAIN, NOW)]),
            ("D8: an early merge passes at deploy with those facts", (err, steps and steps[0]["head_eval"]["ok"]), (None, True))]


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
