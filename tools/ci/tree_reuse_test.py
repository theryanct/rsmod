#!/usr/bin/env python3
"""Must-reuse and must-not cases for tools/ci/tree_reuse.py on a made-up GitHub (run in Batch boot)."""
import base64
import datetime
import io
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import tree_reuse as tr  # noqa: E402

NOW = datetime.datetime(2026, 12, 23, 12, tzinfo=datetime.timezone.utc)
MAIN, R, R2, OTHER = "m" * 40, "r" * 40, "s" * 40, "o" * 40
T, T2 = "7" * 40, "8" * 40  # trees are hex in real life: TESTED-TREE's form is 40 hex digits
GOOD = {"scope": "success", "boot": "success", "base / static": "success", "rail-gate": "success", "reused": "success"}


def run(i, sha=R, at="2026-12-23T10:00:00Z", status="completed", conclusion="success", branch="integ/r"):
    return {"id": i, "head_sha": sha, "status": status, "conclusion": conclusion, "created_at": at, "head_branch": branch}


def hub(runs, trees=None, jobs=None, arts=None, message="Release x", fail=(), total=None):
    trees = dict({MAIN: T, R: T, R2: T, OTHER: T2}, **(trees or {}))
    calls = []

    def api(path):
        calls.append(path)
        if any(f in path for f in fail):
            raise RuntimeError("GitHub said: " + path)
        if "/git/commits/" in path:
            sha = path.rsplit("/", 1)[1]
            return {"tree": {"sha": trees[sha]}, "message": message if sha == MAIN else "x"}
        if "/workflows/" in path:
            page = int(path.rsplit("page=", 1)[1])
            return {"total_count": len(runs) if total is None else total, "workflow_runs": runs if page == 1 else []}
        rid = int(path.split("/runs/")[1].split("/")[0])
        if "/artifacts" in path:
            return {"artifacts": [{"name": n} for n in (arts or {}).get(rid, [f"server-install-{x['head_sha']}" for x in runs if x["id"] == rid])]}
        return {"jobs": [{"name": n, "conclusion": c} for n, c in (jobs or {}).get(rid, GOOD).items()]}
    api.calls = calls
    return api


def find(api):
    out, err = io.StringIO(), io.StringIO()
    rc = tr.main(["find", MAIN], api, NOW, out, err)
    return rc, out.getvalue(), err.getvalue()


def check(api, rid):
    out = io.StringIO()
    return tr.main(["check", MAIN, rid], api, NOW, out, io.StringIO()), out.getvalue()


def cases():
    rc, out, err = find(hub([run(5)]))
    yield ("reuse: the release run of main's tree, green, rail-gate and boot green, its install there",
           rc == 0 and out == f"reuse=5\nreuse_sha={R}\n" and "booted tree" in err)
    yield ("reuse: a release run that itself reused an early run (boot skipped, reused green) counts",
           find(hub([run(5)], jobs={5: dict(GOOD, boot="skipped")}))[1].startswith("reuse=5"))
    # (a) one file differs: no reuse, both trees printed
    rc, out, err = find(hub([run(5, sha=OTHER)]))
    yield ("refuse: the release run's tree differs from main's by anything: no reuse, both trees printed",
           out.startswith("reuse=\n") and T[:12] in err and T2[:12] in err)
    # newest decides
    yield ("refuse: a newer red, cancelled or unfinished run of the same tree wins over an older green one", [
        find(hub([run(5), run(6, sha=R2, at="2026-12-23T11:00:00Z", **k)]))[1].split("\n")[0] for k in (
            {"conclusion": "failure"}, {"conclusion": "cancelled"}, {"status": "in_progress", "conclusion": None})]
        == ["reuse="] * 3)
    yield ("reuse: an older red run of the same tree does not block a newer green one",
           find(hub([run(5, conclusion="failure"), run(6, sha=R2, at="2026-12-23T11:00:00Z")]))[1].startswith("reuse=6"))
    yield ("reuse: a newer run of ANOTHER tree does not decide for main's", find(hub(
        [run(5), run(6, sha=OTHER, at="2026-12-23T11:00:00Z", conclusion="failure")]))[1].startswith("reuse=5"))
    # needed jobs and the artifact
    for name, kw in (("rail-gate not green", {"jobs": {5: dict(GOOD, **{"rail-gate": "failure"})}}),
                     ("rail-gate missing", {"jobs": {5: {k: v for k, v in GOOD.items() if k != "rail-gate"}}}),
                     ("neither boot nor reused green", {"jobs": {5: dict(GOOD, boot="skipped", reused="skipped")}}),
                     ("its install expired", {"arts": {5: []}}),
                     ("another commit's install only", {"arts": {5: [f"server-install-{R2}"]}})):
        yield (f"refuse: {name}", find(hub([run(5)], **kw))[1].startswith("reuse=\n"))
    yield ("refuse: an item's run never counts", find(hub([run(5, branch="item/r")]))[1].startswith("reuse=\n"))
    # Release 3 F4: a short release's early/** run stands in when the tree has no integ run.
    yield ("F4: the green early run of main's tree, with no integ run of it, is reused",
           find(hub([run(6, branch="early/r")]))[1].startswith("reuse=6"))
    yield ("F4: an integ run of the tree wins over a newer early run of it", find(hub(
        [run(5), run(6, sha=R2, at="2026-12-23T11:00:00Z", branch="early/r")]))[1].startswith("reuse=5"))
    yield ("F4: ... and a red integ run still wins (no falling back to an early run)", find(hub(
        [run(5, conclusion="failure"), run(6, sha=R2, at="2026-12-23T11:00:00Z", branch="early/r")]))[1].startswith("reuse=\n"))
    yield ("F4 must-fail: a newer red early run over an older green one", find(hub(
        [run(5, branch="early/r"), run(6, sha=R2, at="2026-12-23T11:00:00Z", branch="early/r", conclusion="failure")]))[1]
           .startswith("reuse=\n"))
    # 3.6 D9: a newer early run of the same tree that is not green stops an older green integ run of it.
    for name, kw in (("red", {"conclusion": "failure"}), ("cancelled", {"conclusion": "cancelled"}),
                     ("unfinished", {"status": "in_progress", "conclusion": None})):
        yield (f"D9 must-fail: a newer {name} early run of the tree over an older green integ run", find(hub(
            [run(5), run(6, sha=R2, at="2026-12-23T11:00:00Z", branch="early/r", **kw)]))[1].startswith("reuse=\n"))
    yield ("D9: an OLDER red early run of the tree does not stop a newer green integ run", find(hub(
        [run(5, at="2026-12-23T11:00:00Z"), run(6, sha=R2, at="2026-12-23T09:00:00Z", branch="early/r",
                                                 conclusion="failure")]))[1].startswith("reuse=5"))
    yield ("D9: a newer red early run of ANOTHER tree does not stop it", find(hub(
        [run(5), run(6, sha=OTHER, at="2026-12-23T11:00:00Z", branch="early/r", conclusion="failure")]))[1].startswith("reuse=5"))
    yield ("F4 must-fail: an early run of a tree one file off", find(hub([run(6, sha=OTHER, branch="early/r")]))[1].startswith("reuse=\n"))
    yield ("F4 must-fail: an early run whose install expired", find(hub([run(6, branch="early/r")], arts={6: []}))[1].startswith("reuse=\n"))
    yield ("F4 must-fail: an early run whose boot was skipped and nothing reused", find(hub(
        [run(6, branch="early/r")], jobs={6: dict(GOOD, boot="skipped", reused="skipped")}))[1].startswith("reuse=\n"))
    # (b) the switch
    rc, out, err = find(hub([run(5)], message="Release x\n\nReal-Run: the owner asked\n"))
    yield ("switch: a main commit with a Real-Run: line boots for itself", out.startswith("reuse=\n") and "Real-Run" in err)
    yield ("switch: 'Real-Run' mid-line is not the switch", find(hub([run(5)], message="see Real-Run: below"))[1].startswith("reuse=5"))
    # GitHub errors and paging
    for what in ("/git/commits/", "/workflows/", "/artifacts", "/jobs"):
        rc, out, err = find(hub([run(5)], fail=(what,)))
        yield (f"refuse: GitHub failing ({what}) is no reuse, and never fails the push", rc == 0 and out.startswith("reuse=\n"))
    yield ("refuse: more runs than the pages read is no answer", find(hub([run(5)], total=301))[1].startswith("reuse=\n"))
    # check
    yield ("check: green only for the same run, now; red when the answer changed or GitHub fails", [
        check(hub([run(5)]), "5")[0], check(hub([run(5)]), "4")[0],
        check(hub([run(5), run(6, sha=R2, at="2026-12-23T11:00:00Z", conclusion="failure")]), "5")[0],
        check(hub([run(5)], fail=("/workflows/",)), "5")[0]] == [0, 1, 1, 1])
    yield ("usage", tr.main([], hub([]), NOW, io.StringIO(), io.StringIO()) == 2)


EARLY = "e" * 40
# A step as GitHub prints it: its script twice (`##[group]Run ` and in colour), then its output (X1).
ECHO_TESTED = ("2026-12-23T09:59:58.1Z ##[group]Run " + tr.TESTED_SCRIPT + "\n"
               "2026-12-23T09:59:58.1Z \x1b[36;1m" + tr.TESTED_SCRIPT + "\x1b[0m\n")
UNIT_RAN = ("2026-12-23T10:00:00Z ##[group]Run ./gradlew test assemble --continue --console=plain\n"
            "2026-12-23T10:00:00Z ./gradlew test assemble --continue --console=plain\nBUILD SUCCESSFUL\n"
            '2026-12-23T10:09:00Z \x1b[36;1mecho "BASE-EVIDENCE unit testcases=$cases"\x1b[0m\n'
            "2026-12-23T10:09:00Z BASE-EVIDENCE unit testcases=1805\n")
UNIT_LOG = ECHO_TESTED + f"2026-12-23T09:59:59Z TESTED-TREE {T}\n" + UNIT_RAN
CI_GOOD = {"base / unit": "success", "base / static": "success", "rail-gate": "success", "boot": "success", "reused": "success"}


def ci_hub(runs, jobs=None, logs=None, trees=None, message="x", fail=(), details=None, on_head=None, calls=None):
    """A made-up GitHub for `ci`: job ids are run id * 10 + position; logs by job id; run details by id. on_head: the runs
    on the PR head commit itself, as a list, or a function of the poll number (the wait asks again)."""
    trees = dict({MAIN: T, R: T, R2: T, OTHER: T2, EARLY: T}, **(trees or {}))
    jobs = jobs or {}
    polls = [0]

    def jl(rid):
        return list((jobs.get(rid) or CI_GOOD).items())

    def api(path, raw=False):
        if calls is not None:
            calls.append(path)
        if any(f in path for f in fail):
            raise RuntimeError("GitHub said: " + path)
        if "/actions/runs?head_sha=" in path:
            polls[0] += 1
            got = on_head(polls[0]) if callable(on_head) else (on_head or [])
            return {"total_count": len(got), "workflow_runs": got if "page=1" in path else []}
        if "/git/commits/" in path:
            sha = path.rsplit("/", 1)[1]
            return {"tree": {"sha": trees[sha]}, "message": message if sha == MAIN else "x"}
        if "/workflows/" in path:
            return {"total_count": len(runs), "workflow_runs": runs if path.endswith("page=1") else []}
        if "/actions/jobs/" in path:
            jid = int(path.split("/actions/jobs/")[1].split("/")[0])
            return (logs or {}).get(jid, UNIT_LOG)
        rid = int(path.split("/runs/")[1].split("/")[0].split("?")[0])
        if path.endswith("/jobs?per_page=100"):
            return {"jobs": [{"name": n, "conclusion": c, "id": rid * 10 + i} for i, (n, c) in enumerate(jl(rid))]}
        return (details or {})[rid]
    return api


class Hung(Exception):
    pass


MAX_SLEEPS = 2 * tr.CI_WAIT // tr.CI_STEP + 10  # more polls than any bounded wait can make


def ci(api, event=None, slept=None):
    """`ci` with a made-up clock: each sleep moves it on by its seconds, and is kept in [slept]. A wait past every bound
    (more sleeps than the 45 min allow, or a sleep that moves no time) is cut off and answered rc 99, `HUNG`: a red case,
    never a test file that does not end (review w2, a19, d28)."""
    out, err = io.StringIO(), io.StringIO()
    clock = [0.0]
    slept = slept if slept is not None else []

    def sleep(s):
        slept.append(s)
        clock[0] += s
        if len(slept) > MAX_SLEEPS or s <= 0:
            raise Hung()
    try:
        rc = tr.main(["ci", MAIN] + ([event] if event else []), api, NOW, out, err, sleep=sleep, clock=lambda: clock[0])
    except Hung:
        return 99, "HUNG\n", err.getvalue()
    return rc, out.getvalue(), err.getvalue()


def bb(i, status="in_progress", conclusion=None, event="push", wf="batch-boot.yml", sha=MAIN, branch="integ/r"):
    """A run on the PR head commit itself, as the head_sha lookup lists it."""
    return {"id": i, "path": f".github/workflows/{wf}", "event": event, "head_sha": sha, "status": status,
            "conclusion": conclusion, "created_at": "2026-12-23T10:00:00Z", "head_branch": branch}


def wait_cases():
    """3.4 (b): PR CI waits for the PR head commit's own unfinished Batch boot push run, then decides once."""
    green = [run(5, sha=MAIN)]
    s = []
    calls = []
    rc, out, err = ci(ci_hub(green, calls=calls), slept=s)
    yield ("wait: no Batch boot run on the PR head commit: no wait at all, one lookup call before the decision",
           s == [] and out.startswith("reuse=5\n") and sum("head_sha=" in c for c in calls) == 1)
    s = []
    rc, out, err = ci(ci_hub(green, on_head=lambda n: [bb(7)] if n < 4 else [bb(7, "completed", "success")]), slept=s)
    yield ("wait: R's run unfinished for 3 polls: 3 sleeps of 20 s, then the reuse", s == [20, 20, 20] and out.startswith("reuse=5\n"))
    for concl in ("failure", "cancelled", "timed_out"):
        s = []
        rc, out, err = ci(ci_hub([run(5, sha=MAIN, conclusion=concl)],
                                 on_head=lambda n: [bb(5)] if n < 2 else [bb(5, "completed", concl)]), slept=s)
        yield (f"wait must-fail: the run it waited for ends {concl}: a real build at once (one sleep, no other wait)",
               s == [20] and out.startswith("reuse=\n"))
    s = []
    rc, out, err = ci(ci_hub(green, on_head=[bb(7, "queued")]), slept=s)
    yield ("wait must-fail: never finishes: stops at 45 min with a real build, and says so",
           sum(s) <= tr.CI_WAIT and sum(s) > tr.CI_WAIT - 2 * tr.CI_STEP and out.startswith("reuse=\n") and "after 45 min" in err)
    for who, other in (("another workflow", bb(7, wf="focused-integ.yml")), ("a dispatch, not a push", bb(7, event="workflow_dispatch"))):
        s = []
        ci(ci_hub(green, on_head=[other]), slept=s)
        yield (f"wait: an unfinished run of {who} on the head: no wait", s == [])
    # Z3/Z4: wait only for a run ci could reuse once it ends
    for branch in ("feat/x", "fix/x", "ci/x", "item/x"):
        s = []
        rc, out, err = ci(ci_hub(green, on_head=[bb(7, branch=branch)]), slept=s)
        yield (f"wait (Z3): an unfinished {branch} run on the head is never reused: no wait, decided at once", s == [] and rc == 0)
    s = []
    twin_unit = {7: dict(CI_GOOD, **{"base / unit": "skipped", "boot": None, "reused": None})}
    ci(ci_hub(green, jobs=twin_unit, on_head=[bb(7, "queued")]), slept=s)
    yield ("wait (Z4): the head's release run whose base / unit stood down on a unit twin (boot runs): no wait", s == [])
    for stood, why in ((("base / static",), "a static twin (the usual twin release)"), (("base / static", "base / unit"), "static and unit twins")):
        s = []
        twin_run = {7: dict(CI_GOOD, **dict.fromkeys(stood, "skipped"), **{"boot": None, "reused": None, "rail-gate": None})}
        rc, out, err = ci(ci_hub(green, jobs=twin_run, on_head=[bb(7, "in_progress")]), slept=s)
        yield (f"wait (D4-1): the head's release run whose {' and '.join(stood)} stood down on {why}: no wait, decided at once",
               s == [] and rc == 0 and out.startswith(("reuse=", )) and "HUNG" not in out)
    s = []
    rc, out, err = ci(ci_hub(green, jobs={7: dict(CI_GOOD, **{"boot": None, "reused": None, "rail-gate": None})},
                             on_head=lambda n: [bb(7)] if n < 3 else [bb(7, "completed", "success")]), slept=s)
    yield ("wait (D4-1): ... while a release run with every base job its own (none stood down) is still waited for", s == [20, 20])
    s = []
    early = {7: dict(CI_GOOD, **{"base / unit": "skipped", "boot": "skipped", "reused": None})}
    ci(ci_hub(green, jobs=early, on_head=lambda n: [bb(7, branch="integ/r")] if n < 3 else [bb(7, "completed", "success")]), slept=s)
    yield ("wait: a short run reusing an early run (unit and boot both stood down) is still waited for", s == [20, 20])
    s = []
    ci(ci_hub(green, on_head=[bb(7, "queued", branch="early/r")]), slept=s)
    yield ("wait: an unfinished early/** run on the head is waited for", len(s) > 1)
    s = []
    rc, out, err = ci(ci_hub([run(5, sha=MAIN), run(6, sha=R2, at="2026-12-23T11:00:00Z", status="in_progress", conclusion=None)]), slept=s)
    yield ("wait: an unfinished run on ANOTHER commit of the same tree (by branch or tree, not by commit): no wait, no reuse",
           s == [] and out.startswith("reuse=\n"))
    rc, out, err = ci(ci_hub(green, fail=("head_sha=",)))
    yield ("wait must-fail: the lookup fails: no reuse, ci exits 0 (the PR builds)", rc == 0 and out.startswith("reuse=\n"))
    for log, why in ((UNIT_LOG.replace(T, T2), "another tree"), (ECHO_TESTED + UNIT_RAN, "no TESTED-TREE line (the step's echoes only)"),
                     (UNIT_LOG + f"x TESTED-TREE {T2}\n", "R's tree and another"),
                     (UNIT_LOG + f"2026-12-23T10:09:01Z TESTED-TREE {T2}\n", "R's tree and another, both well formed (c2)")):
        yield (f"ci must-fail (3.4): base / unit's log names {why}: no reuse", ci(ci_hub(green, logs={50: log}))[1].startswith("reuse=\n"))


def ci_cases():
    """W2's spec (release-events-design.md §9), its must-fail cases 1-10 and pass cases 11-12."""
    short_jobs = {"base / unit": "skipped", "base / static": "skipped", "rail-gate": "success", "boot": "skipped", "reused": "success"}
    early_detail = {9: {"id": 9, "head_sha": EARLY, "status": "completed", "conclusion": "success"}}
    # job `reused` of run 6 is position 1; the log shows the script line too, as GitHub prints it
    reused_log = {61: 'x [36;1mif [ "$GITHUB_REF" = refs/heads/main ]; then echo "REUSED-TREE run=$REUSE sha=$REUSE_SHA"; '
                      'else echo "REUSED-BOOT run=$REUSE"; fi\nx mode=short (decided in scope)\nx REUSED-BOOT run=9\n'}
    short_order = {6: {"boot": "skipped", "reused": "success", "base / unit": "skipped", "base / static": "skipped",
                       "rail-gate": "success"}}
    yield ("ci 1: a newer red Batch boot on the same tree beside an older green one: no reuse",
           ci(ci_hub([run(5), run(6, sha=R2, at="2026-12-23T11:00:00Z", conclusion="failure")]))[1].startswith("reuse=\n"))
    yield ("ci 2: the newest is in progress: no reuse",
           ci(ci_hub([run(5), run(6, sha=R2, at="2026-12-23T11:00:00Z", status="in_progress", conclusion=None)]))[1].startswith("reuse=\n"))
    yield ("ci 3: green, but base / unit skipped (a main-mode run, nothing reused): no reuse",
           ci(ci_hub([run(5)], jobs={5: dict(CI_GOOD, **{"base / unit": "skipped", "reused": "skipped"})}))[1].startswith("reuse=\n"))
    yield ("ci 4: base / unit green without `assemble` in its gradle line: no reuse",
           ci(ci_hub([run(5)], logs={50: "./gradlew test --continue\n"}))[1].startswith("reuse=\n"))
    rc, out, err = ci(ci_hub([run(5)], logs={50: UNIT_LOG.replace("test assemble", "test")}))
    yield ("ci 4 (c4): ... also when the log names R's tested tree: the gradle line itself is asked",
           out.startswith("reuse=\n") and "did not run" in err)
    yield ("ci 5: a short run whose REUSED-BOOT early run has another tree: no reuse",
           ci(ci_hub([run(6)], jobs=short_order, logs=reused_log, trees={EARLY: T2}, details=early_detail))[1].startswith("reuse=\n"))
    yield ("ci 6: a short run whose early run's base / unit is red: no reuse",
           ci(ci_hub([run(6)], jobs={**short_order, 9: dict(CI_GOOD, **{"base / unit": "failure"})}, logs=reused_log,
                     details=early_detail))[1].startswith("reuse=\n"))
    rc, out, err = ci(ci_hub([run(5, sha=OTHER)]))
    yield ("ci 7: a tree one file off: no reuse, both trees printed", out.startswith("reuse=\n") and T[:12] in err and T2[:12] in err)
    yield ("ci 8: Real-Run: in the head message: no reuse",
           ci(ci_hub([run(5)], message="Release\n\nReal-Run: yes\n"))[1].startswith("reuse=\n"))
    rc, out, err = ci(ci_hub([run(5)], fail=("/jobs?",)))
    yield ("ci 9: gh fails on the jobs call: no reuse, and ci exits 0 (the PR builds)", rc == 0 and out.startswith("reuse=\n"))
    yield ("ci 10: called on a push event: no reuse", ci(ci_hub([run(5)]), "push")[1].startswith("reuse=\n"))
    rc, out, err = ci(ci_hub([run(5)]), "pull_request")
    yield ("ci 11: the green integ run on the same tree, base / unit green with assemble: reuse, and a CI-REUSED line",
           rc == 0 and out == "reuse=5\nreuse_job=50\n" and f"CI-REUSED run=5 job=50 tree={T} sha={R}" in err)
    rc, out, err = ci(ci_hub([run(6)], jobs=short_order, logs=reused_log, details=early_detail))
    yield ("ci 12: a short run reusing an early run on the same tree: reuse = the early run, its base / unit job",
           out == "reuse=9\nreuse_job=90\n" and f"sha={EARLY}" in err)
    yield ("ci: an early/** run of the tree counts, an item/** run doesn't", [
        ci(ci_hub([run(5, branch="early/r")]))[1].split("\n")[0], ci(ci_hub([run(5, branch="item/r")]))[1].split("\n")[0]]
        == ["reuse=5", "reuse="])
    yield ("ci: the run's rail-gate red: no reuse", ci(ci_hub([run(5)], jobs={5: dict(CI_GOOD, **{"rail-gate": "failure"})}))[1]
           .startswith("reuse=\n"))
    yield ("ci: a reused job naming two early runs: no reuse", ci(ci_hub([run(6)], jobs=short_order,
           logs={61: "REUSED-BOOT run=9\nREUSED-BOOT run=8\n"}, details=early_detail))[1].startswith("reuse=\n"))
    yield ("ci: a job log gh can't give (HTTP 404; the escape refusal twice) is read through gh_logs: no reuse, the reason "
           "printed, never a grant", unreadable_log_cases())


def unreadable_log_cases():
    """The base / unit log read goes through the real gh_json and gh_logs, on a made-up gh (12-24)."""
    refusal = f"{tr.gh_logs.REFUSAL}; pass {tr.gh_logs.FLAG} to output it anyway"
    path = f"repos/{tr.REPO}/actions/jobs/50/logs"
    got = []
    for stderr, asks in (("gh: Not Found (HTTP 404)", 1), (refusal, 2)):
        calls = []

        def gh(args, **kw):
            calls.append(args)
            return subprocess.CompletedProcess(args, 1, "", stderr)
        hub_api = ci_hub([run(5)])

        def api(p, raw=False):
            return tr.gh_json(p, run=gh, raw=True) if raw and "/actions/jobs/" in p else hub_api(p, raw)
        rc, out, err = ci(api)
        got.append(rc == 0 and out == "reuse=\nreuse_job=\n" and len(calls) == asks
                   and f"CI-REUSED reuse=: no reuse: GitHub said: {path}: gh api .../jobs/50/logs: rc 1: {stderr[:40]}" in err
                   and "CI-REUSED run=" not in err)
    return got == [True, True]


STEPS = {"static": (tr.TESTED, "Base fixtures (must-pass and must-fail)", "Static checks"),
         "base / static": (tr.TESTED, "Base fixtures (must-pass and must-fail)", "Static checks"),
         "boot-static": (tr.TESTED, "Boot static steps"), "build": (tr.TESTED, "Build with Gradle Wrapper", "Run Unit Tests"),
         "base / unit": (tr.TESTED, "Unit tests", "Unit tests actually ran")}
NAMES = tr.boot_step_names()  # the real boot_checks.txt, as scope reads main's copy
TIP, OLD = "i" * 40, "a" * 40  # the item tip R merges; release A's commit of the same tree (the revert case)


def tested(tree=T):
    return ECHO_TESTED + f"2026-12-23T10:00:00.5Z TESTED-TREE {tree}\n"


def boot_log(names=NAMES, extra=("kotlin.test imports (local)",), summary=None):
    """A boot-static log as base_checks.py prints it: one ok line per step (the listed ones and the local-only extras)."""
    steps = list(names) + list(extra)
    n = len(steps)
    return ("".join(f"2026-12-23T10:00:01.0Z LOCAL-CHECK ok rc=0 0.1s {s}\n" for s in steps)
            + f"2026-12-23T10:00:01.1Z {summary or f'FOCUSED-BOOT-STATIC {n}/{n} green'}\n")


LINES = {"static": "2026-12-23T10:00:01.1Z BASE static: green\n", "base / static": "2026-12-23T10:00:01.1Z BASE static: green\n",
         "boot-static": boot_log(), "build": "", "base / unit": UNIT_RAN}
FIX = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fixtures")
THIS = 99


def wrun(i, wf, sha=TIP, at="2026-12-23T10:00:00Z", status="completed", conclusion="success", jobs=None, event="push",
         started=None):
    """A run of workflow [wf]; jobs: {name: conclusion or (conclusion, {step: conclusion}) or (.., .., log)}."""
    return {"id": i, "path": f".github/workflows/{wf}", "head_sha": sha, "status": status, "conclusion": conclusion,
            "created_at": at, "run_started_at": started or at, "event": event, "jobs": jobs or {}}


def focused(i, **k):
    return wrun(i, "focused-integ.yml", jobs={"static": "success", "boot-static": "success", "focused": "success"}, **k)


def pr_ci(i, **k):
    """An earlier Batch boot run on R's commits whose base / unit ran: the only UNIT twin there is (3.4)."""
    return wrun(i, "batch-boot.yml", jobs={"base / unit": "success"}, **k)


FLIP = {"ahead": "behind", "behind": "ahead", "diverged": "diverged", "identical": "identical"}


def tw_hub(runs, trees=None, message="x", fail=(), tip_status="ahead", short_by=0, job_status=None, parents=None,
           jobs_short_by=0, head_checks=None):
    """A made-up GitHub: R = main + --no-ff TIP. tip_status: compare main...TIP (TIP...main answers the other way; any
    other pair is diverged). short_by / jobs_short_by: the run / job list misses that many. parents: R's parents.
    head_checks: the head commit's boot_checks.txt as GitHub's contents call answers it (default: NAMES, as main's)."""
    trees = dict({MAIN: T, R: T, TIP: T, OLD: T, OTHER: T2}, **(trees or {}))
    jobs = {}
    for w in runs:
        for pos, (name, j) in enumerate(w["jobs"].items()):
            j = j if isinstance(j, tuple) else (j,)
            concl = j[0]
            steps = j[1] if len(j) > 1 else {s: ("skipped" if concl == "skipped" else concl) for s in STEPS.get(name, ())}
            log = j[2] if len(j) > 2 else tested(trees[w["head_sha"]]) + LINES.get(name, "")
            jobs.setdefault(w["id"], []).append({"id": w["id"] * 10 + pos, "name": name, "conclusion": concl,
                                                 "status": (job_status or {}).get((w["id"], name), "completed" if concl else "in_progress"),
                                                 "steps": [{"name": s, "conclusion": c} for s, c in steps.items()], "_log": log})

    def api(path, raw=False):
        if any(f in path for f in fail):
            raise RuntimeError("GitHub said: " + path)
        if "/contents/tools/ci/boot_checks.txt?ref=" in path:
            if path.split("?ref=", 1)[1] != R:  # only the head commit's own copy is R's list (review d27)
                return {"encoding": "base64", "content": base64.b64encode(b"Some other list\n").decode("ascii")}
            if isinstance(head_checks, dict):
                return head_checks
            text = "\n".join(NAMES) + "\n" if head_checks is None else head_checks
            return {"encoding": "base64", "content": base64.b64encode(text.encode("utf-8")).decode("ascii")}
        if "/git/commits/" in path:
            sha = path.rsplit("/", 1)[1]
            ps = (parents if parents is not None else [MAIN, TIP]) if sha == R else [MAIN]
            return {"tree": {"sha": trees[sha]}, "message": message if sha == R else "x", "parents": [{"sha": p} for p in ps]}
        if "/compare/" in path:
            base, head = path.split("/compare/")[1].split("...")
            if base == head:
                return {"status": "identical"}
            if (base, head) == (MAIN, TIP):
                return {"status": tip_status}
            if (base, head) == (TIP, MAIN):
                return {"status": FLIP[tip_status]}
            # R holds both of its parents: R...parent is behind, parent...R ahead; nothing else is related.
            if base == R:
                return {"status": "behind"}
            if head == R:
                return {"status": "ahead"}
            return {"status": "diverged"}
        if "/actions/runs?head_sha=" in path:
            sha = path.split("head_sha=")[1].split("&")[0]
            page = int(path.rsplit("page=", 1)[1])
            mine = [w for w in runs if w["head_sha"] == sha]
            listed = mine[(page - 1) * 100:page * 100]
            return {"total_count": len(mine), "workflow_runs": listed[:len(listed) - short_by] if page == 1 else listed}
        if "/actions/jobs/" in path:
            jid = int(path.split("/actions/jobs/")[1].split("/")[0])
            return next(j["_log"] for js in jobs.values() for j in js if j["id"] == jid)
        rid = int(path.split("/runs/")[1].split("/")[0])
        js = jobs.get(rid, [])
        if "filter=latest" not in path:  # GitHub's default (filter=all) also lists the jobs of earlier attempts
            js = js + [dict(j, id=j["id"] + 5000, conclusion="failure") for j in js]
        return {"total_count": len(js), "jobs": js[:len(js) - jobs_short_by] if js else js}
    return api


def tw(api, run_id=THIS):
    out, err = io.StringIO(), io.StringIO()
    rc = tr.main(["twins", R, str(run_id)], api, NOW, out, err)
    return rc, dict(x.split("=", 1) for x in out.getvalue().splitlines()), err.getvalue()


def picked(api):
    _rc, o, _e = tw(api)
    return (o["static"], o["bootstatic"], o["unit"])


def boot(log):
    return wrun(5, "focused-integ.yml", jobs={"boot-static": ("success", dict.fromkeys(STEPS["boot-static"], "success"),
                                                              tested() + log)})


def union_cases():
    """Contract 2b (W1 + devops, 12-24): BOOTSTATIC needs an ok line for every step of main's list UNION the head's."""
    new = NAMES + ["New check fixtures"]
    yield ("2b: the head's list as main's, every step ok: the twin", picked(tw_hub([boot(boot_log())]))[1] == "5")
    yield ("2b: R adds a step and the source ran it: the twin", picked(tw_hub([boot(boot_log(names=new))], head_checks="\n".join(new)))[1] == "5")
    _rc, o, e = tw(tw_hub([boot(boot_log())], head_checks="\n".join(new)))
    yield ("2b must-fail: R adds a step the source never ran: no twin, and the step is named",
           o["bootstatic"] == "" and "New check fixtures" in e and "main's and the head's" in e)
    _rc, o, e = tw(tw_hub([boot(boot_log(names=NAMES[:-1]))], head_checks="\n".join(NAMES[:-1])))
    yield ("2b must-fail: main still lists a step R dropped, and the source never ran it: no twin", o["bootstatic"] == "" and NAMES[-1] in e)
    red = boot_log().replace(f"LOCAL-CHECK ok rc=0 0.1s {NAMES[0]}\n", f"LOCAL-CHECK ok rc=1 0.1s {NAMES[0]}\n")
    yield ("2b must-fail: a step in both lists whose source line is not ok (rc=1): no twin", picked(tw_hub([boot(red)]))[1] == "")
    good = [boot(boot_log()), focused(6)]
    for checks, why in (({"message": "Not Found"}, "GitHub has no such file there"), ({"encoding": "base64", "content": "@@"}, "not base64"),
                        ("# only a comment\n\n", "names no step")):
        _rc, o, e = tw(tw_hub(good, head_checks=checks))
        yield (f"2b must-fail: the head's list unreadable ({why}): no boot-static twin, the static twin stands",
               o["bootstatic"] == "" and o["static"] != "" and "boot_checks.txt" in e)
    _rc, o, e = tw(tw_hub(good, head_checks={"encoding": "base64", "content": "abc"}))
    yield ("2b must-fail (d15b): the head's list with a base64 error (bad padding): no boot-static twin, said unreadable",
           o["bootstatic"] == "" and "boot_checks.txt is unreadable" in e)
    _rc, o, e = tw(tw_hub(good, fail=("/contents/",)))
    yield ("2b must-fail: the contents call fails: no boot-static twin", o["bootstatic"] == "" and o["static"] != "")
    keep = tr.boot_step_names
    tr.boot_step_names = lambda path=None: (_ for _ in ()).throw(RuntimeError("boot_checks.txt names no step"))
    try:
        found, _t = tr.twins(R, tw_hub(good), NOW, THIS)
    finally:
        tr.boot_step_names = keep
    yield ("2b must-fail: main's list unreadable: no boot-static twin", found["BOOTSTATIC"][0] is None and found["STATIC"][0] is not None)


def real_boot():
    """The real boot-static log of job 159013617454 (fixtures/) with a TESTED-TREE line, and the list of its day."""
    with open(os.path.join(FIX, "bootstatic_159013617454.log"), encoding="utf-8") as f:
        log = "".join(l for l in f if not l.startswith("#"))
    return log, tr.boot_step_names(os.path.join(FIX, "boot_checks_96052f2fb.txt"))


def unit_job(log, steps=None):
    return wrun(5, "batch-boot.yml", jobs={"base / unit": ("success", steps or dict.fromkeys(STEPS["base / unit"], "success"), log)})


def live_cases():
    """The whole real logs of the twins' live runs on wip/release-3 (fixtures/): focused-integ run 51492617083 on 3af5bf32b
    (static job 159131888901, boot-static job 159131888423, both green) and run 51487195690 on c5f516c1f (boot-static
    job 159113864454 red: verify_logic crashed). Each as GitHub serves it, echo lines, colours and stamps included."""
    def lines(name):
        with open(os.path.join(FIX, name), encoding="utf-8", errors="replace") as f:
            return tr.bodies(f.read())
    tree, other = "24a38f5c00010ee2bb85e759594d153ec09d262a", "4fdb9fe1d6232c001a1a7fc2bcf2143c18cdcf47"
    names = tr.boot_step_names(os.path.join(FIX, "boot_checks_3af5bf32b.txt"))
    for kind, name in (("static", "static_159131888901.log"), ("bootstatic", "bootstatic_159131888423.log")):
        got = lines(name)
        yield (f"live: the real {kind} log names exactly R's tree once, its two echo lines left out",
               tr.tested_trees(got) == ([tree], 0) and sum(l in tr.TESTED_ECHOES for l in got) == 2)
        yield f"live: the real green {kind} log proves its check", tr.proof(kind, got, names) is None
        yield (f"live must-fail: the same log for another tree (3.2 R's) is no proof of that tree",
               other not in tr.tested_trees(got)[0])
    red = lines("bootstatic_red_159113864454.log")
    yield ("live must-fail: the real red boot-static log (65/65 RED) proves nothing",
           tr.proof("bootstatic", red, names) == "it ran 65/65 boot steps, RED")
    yield ("live must-fail: the green boot-static log against a longer boot list than it ran",
           tr.proof("bootstatic", lines("bootstatic_159131888423.log"), names + ["A step it never ran"]) is not None)


def delta4_cases(good):
    """Review of delta 2 (X1, X3-X5) and the twin proofs read the way devops' 3.2 reader reads them."""
    root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".github", "workflows")
    runs = []
    for wf in ("base.yml", "core-ci.yml", "focused-integ.yml"):
        with open(os.path.join(root, wf), encoding="utf-8") as f:
            text = f.read()
        runs += re.findall(r"- name: Tested tree\n\s+run: (.+)\n", text.replace("\r\n", "\n"))
    yield ("X1: all five Tested tree steps carry exactly tr.TESTED_SCRIPT (the echo lines it leaves out)",
           len(runs) == 5 and set(runs) == {tr.TESTED_SCRIPT})
    for name, src in (("static", focused(5)), ("boot-static", focused(5)), ("base / unit", pr_ci(6)),
                      ("base / static", wrun(5, "batch-boot.yml", jobs={"base / static": "success"}))):
        found, _t = tr.twins(R, tw_hub([src]), NOW, THIS, NAMES)
        got = [t for t, _w in found.values() if t and t[4] == name]
        yield (f"X1: {name} in the real shape (the step's script printed twice, then its output) is granted", len(got) == 1)
    yield ("X1 must-fail: an echoed line beside R's that is not exactly the step's script is malformed", picked(tw_hub([unit_job(
        tested() + "2026-12-23T10:00:00Z ##[group]Run echo TESTED-TREE " + T + "\n" + UNIT_RAN)]))[2] == "")
    for fake in (f"##[group]Run echo TESTED-TREE {T2}", f"\x1b[36;1mecho TESTED-TREE {T2}\x1b[0m"):
        yield (f"X1 must-fail: a line shaped like an echo but not the step's own script ({fake[:16]!r}...) is malformed",
               picked(tw_hub([unit_job(tested() + "2026-12-23T10:00:00Z " + fake + "\n" + UNIT_RAN)]))[2] == "")
    rerun = wrun(THIS, "batch-boot.yml", sha=R, at="2026-12-23T09:00:00Z", started="2026-12-23T12:00:00Z",
                 jobs={"base / static": "success", "base / unit": "success"})
    yield ("twins: this very run's own green jobs from attempt 1 are never its twin on attempt 2",
           picked(tw_hub([rerun])) == ("", "", ""))
    yield ("X3: two TESTED-TREE lines, R's FIRST and another second: no twin", picked(tw_hub([unit_job(
        tested(T) + f"2026-12-23T10:00:01Z TESTED-TREE {T2}\n" + UNIT_RAN)]))[2] == "")
    yield ("X3: a tip identical to main (it merges nothing) is not taken", picked(tw_hub(good, tip_status="identical")) == ("", "", ""))
    yield ("X3: GitHub's jobs list is read with filter=latest (an earlier attempt's red job is not this run's)",
           picked(tw_hub(good)) == ("5", "5", "6"))
    for log, why in ((boot_log().replace(f"LOCAL-CHECK ok rc=0 0.1s {NAMES[0]}\n", f"LOCAL-CHECK SKIP rc=- 0.0s {NAMES[0]}\n"),
                      "a listed step printed SKIP"),
                     (boot_log().replace(f"LOCAL-CHECK ok rc=0 0.1s {NAMES[0]}\n", f"LOCAL-CHECK ok rc=1 0.1s {NAMES[0]}\n"),
                      "a listed step's ok line with rc=1"),
                     (boot_log().replace(f"Z LOCAL-CHECK ok rc=0 0.1s {NAMES[0]}\n", f"Z x LOCAL-CHECK ok rc=0 0.1s {NAMES[0]}\n"),
                      "a listed step's ok text behind other text"),
                     (boot_log(summary=f"FOCUSED-BOOT-STATIC {len(NAMES) + 2}/{len(NAMES) + 1} green"), "ran > planned"),
                     (boot_log(summary=f"FOCUSED-BOOT-STATIC {len(NAMES) + 1}/{len(NAMES) + 1} RED"), "the word RED"),
                     (boot_log() + f"2026-12-23T10:00:02Z FOCUSED-BOOT-STATIC {len(NAMES) + 1}/{len(NAMES) + 1} RED\n",
                      "a second summary line (RED) after the green one"),
                     (boot_log().replace("FOCUSED-BOOT-STATIC", "\x1b[36;1mFOCUSED-BOOT-STATIC"), "the summary only in colour")):
        yield (f"X3 must-fail: boot-static with {why}", picked(tw_hub([boot(log)]))[1] == "")
    # X4 / X5: "before this run" = before this attempt started
    me = wrun(THIS, "batch-boot.yml", sha=R, at="2026-12-23T11:00:00Z", started="2026-12-23T12:00:00Z", status="in_progress",
              conclusion=None)
    yield ("X4: on a re-run attempt, a queued run made between attempt 1 and attempt 2 vetoes", picked(tw_hub(good + [me, wrun(
        120, "strict-quests.yml", at="2026-12-23T11:30:00Z", status="queued", conclusion=None)])) == ("", "", ""))
    yield ("X4: ... and one made after attempt 2 started does not", picked(tw_hub(good + [me, wrun(
        120, "strict-quests.yml", at="2026-12-23T12:30:00Z", status="queued", conclusion=None)])) == ("5", "5", "6"))
    yield ("x5b: a queued run made in the very second this attempt started vetoes (it may be from before)", picked(tw_hub(good + [me, wrun(
        121, "strict-quests.yml", at="2026-12-23T12:00:00Z", status="queued", conclusion=None)])) == ("", "", ""))
    yield ("x5b: ... and a green source run made in that second is no twin (it may be from after): the older one stands",
           picked(tw_hub(good + [me, focused(122, at="2026-12-23T12:00:00Z")])) == ("5", "5", "6"))
    for st, concl, want, what in (("in_progress", None, ("5", "5", "6"), "still going"), ("completed", "success", ("5", "5", "6"), "green"),
                                  ("completed", "failure", ("", "", ""), "RED")):
        later = [focused(130, at="2026-12-23T12:30:00Z", status=st, conclusion=concl),
                 wrun(131, "batch-boot.yml", at="2026-12-23T12:30:00Z", status=st, conclusion=concl,
                      jobs={"base / unit": concl or ""})]
        if concl == "failure":
            later = [wrun(130, "focused-integ.yml", at="2026-12-23T12:30:00Z", conclusion="failure",
                          jobs={"static": "failure", "boot-static": "failure"}),
                     wrun(131, "batch-boot.yml", at="2026-12-23T12:30:00Z", conclusion="failure", jobs={"base / unit": "failure"})]
        yield (f"X5: source runs made after this attempt started, {what}: " + ("the same twins (scope's answer holds)" if want[0]
               else "a red one still vetoes"), picked(tw_hub(good + [me] + later)) == want)
    yield ("X3 (n10): a red base / unit of another workflow made after this run still vetoes", picked(tw_hub(good + [me, wrun(
        140, "strict-quests.yml", at="2026-12-23T12:30:00Z", conclusion="failure", jobs={"base / unit": "failure"})]))[2] == "")
    # the unit proof, the twin run's event
    for log, why in ((tested() + UNIT_RAN.replace("testcases=1805", "testcases=1804"), "1804 testcases (under the floor)"),
                     (tested() + "".join(l + "\n" for l in UNIT_RAN.splitlines() if "Z BASE-EVIDENCE" not in l), "only the echoed line"),
                     (tested() + UNIT_RAN + "2026-12-23T10:09:01Z BASE-EVIDENCE unit testcases=1900\n", "two BASE-EVIDENCE lines"),
                     (tested() + UNIT_RAN.replace("testcases=1805", "testcases=1805 skipped=3"), "trailing text")):
        yield (f"unit proof must-fail: {why}", picked(tw_hub([unit_job(log)]))[2] == "")
    yield ("unit proof: BASE-EVIDENCE testcases=N without `unit` (base_checks' older form) still counts",
           picked(tw_hub([unit_job(tested() + UNIT_RAN.replace("BASE-EVIDENCE unit testcases=1805\n", "BASE-EVIDENCE testcases=2000\n"))]))[2] == "5")
    yield ("unit proof must-fail: the `Unit tests actually ran` step not green", picked(tw_hub([unit_job(UNIT_LOG, steps={
        tr.TESTED: "success", "Unit tests": "success", "Unit tests actually ran": "skipped"})]))[2] == "")
    for ev in ("pull_request", "pull_request_target", None):
        yield (f"twins must-fail: a {ev} run is never a twin", picked(tw_hub([dict(focused(5), event=ev)]))[0] == "")
    yield ("twins: a STATIC proof only in an echoed line is refused", picked(tw_hub([wrun(5, "focused-integ.yml", jobs={
        "static": ("success", dict.fromkeys(STEPS["static"], "success"),
                   tested() + '2026-12-23T10:00:01Z \x1b[36;1mecho "BASE static: green"\x1b[0m\n')})]))[0] == "")


def twin_cases():
    """No check twice on one tree (12-23): a named green twin on R's own commits, or the check runs. Must-fail first."""
    good = [focused(5), pr_ci(6)]
    rc, o, err = tw(tw_hub(good))
    yield ("twins: the item tip's green focused run and its PR's green CI build, R's tree printed: all three named",
           rc == 0 and (o["static"], o["bootstatic"], o["unit"]) == ("5", "5", "6")
           and f"TWIN-LOOKUP STATIC 5: job=50 sha={TIP} tree={T} source=focused-integ.yml:static" in err
           and f"TWIN-LOOKUP BOOTSTATIC 5: job=51 sha={TIP} tree={T} source=focused-integ.yml:boot-static" in err
           and f"TWIN-LOOKUP UNIT 6: job=60 sha={TIP} tree={T} source=batch-boot.yml:base / unit" in err
           and o["twin_lines"].split("|") == [
               f"REUSED-STATIC run=5 job=50 sha={TIP} tree={T} source=focused-integ.yml:static",
               f"REUSED-BOOTSTATIC run=5 job=51 sha={TIP} tree={T} source=focused-integ.yml:boot-static",
               f"REUSED-UNIT run=6 job=60 sha={TIP} tree={T} source=batch-boot.yml:base / unit"]
           and not any(x.startswith(("REUSED-", "REUSE-TWIN")) for x in err.splitlines()))
    yield ("twins: a run on R itself counts too", picked(tw_hub([focused(5, sha=R), pr_ci(6, sha=R)])) == ("5", "5", "6"))
    # B1: the tree the job really tested
    rc, o, err = tw(tw_hub([focused(5), wrun(6, "batch-boot.yml", jobs={"base / unit": ("success", dict.fromkeys(STEPS["base / unit"], "success"),
                                                                                tested(T2) + UNIT_RAN)})]))
    yield ("twins must-fail (B1): a pull_request CI run that tested another tree (its merge commit) than R's is no twin",
           o["unit"] == "" and f"name ['{T2[:12]}']" in err and o["static"] == "5")
    two = tested(T2) + tested(T)
    yield ("twins must-fail (D3): two TESTED-TREE lines, one of them R's, is no twin (every such line must be R's)",
           picked(tw_hub([wrun(6, "batch-boot.yml", jobs={"base / unit": ("success", dict.fromkeys(STEPS["base / unit"], "success"), two + UNIT_RAN)})]))[2] == ""
           and picked(tw_hub([wrun(6, "batch-boot.yml", jobs={"base / unit": ("success", dict.fromkeys(STEPS["base / unit"], "success"),
                                                                     tested(T) + tested(T) + UNIT_RAN)})]))[2] == "6")
    for bad in (f"2026-12-23T10:00:00.5Z TESTED-TREE {T} and more\n", f"2026-12-23T10:00:00.5Z x TESTED-TREE {T}\n",
                f"2026-12-23T10:00:00.5Z TESTED-TREE {T[:39]}\n"):
        yield (f"twins must-fail (D2): a malformed TESTED-TREE line {bad.split('Z ', 1)[1].strip()[:30]!r}, even beside R's own",
               picked(tw_hub([wrun(6, "batch-boot.yml", jobs={"base / unit": ("success", dict.fromkeys(STEPS["base / unit"], "success"), bad + UNIT_RAN)})]))[2] == ""
               and picked(tw_hub([wrun(6, "batch-boot.yml", jobs={"base / unit": ("success", dict.fromkeys(STEPS["base / unit"], "success"),
                                                                         tested(T) + bad + UNIT_RAN)})]))[2] == "")
    yield ("twins must-fail (B1): a job that printed no TESTED-TREE (a run from before this change) is no twin",
           picked(tw_hub([wrun(5, "focused-integ.yml", jobs={"static": ("success", dict.fromkeys(STEPS["static"], "success"),
                                                                         LINES["static"])})]))[0] == "")
    yield ("twins must-fail (B1): the TESTED-TREE line only inside an echoed script line",
           picked(tw_hub([wrun(5, "focused-integ.yml", jobs={"static": ("success", dict.fromkeys(STEPS["static"], "success"),
                   f'2026-12-23T10:00:00.5Z \x1b[36;1mecho "TESTED-TREE {T}"\x1b[0m\n' + LINES["static"])})]))[0] == "")
    # B2: only R's own commits, and the tip on today's main
    rc, o, err = tw(tw_hub(good, tip_status="diverged"))
    yield ("twins must-fail (B2): the item tip is not on today's main (R^1 not its ancestor): none, and it says so",
           (o["static"], o["bootstatic"], o["unit"]) == ("", "", "") and "not on today's main" in err)
    yield ("twins must-fail (B2): the item tip behind main", picked(tw_hub(good, tip_status="behind")) == ("", "", ""))
    yield ("twins must-fail (B2): release A, B, revert of B: A's green runs of the same tree on A's own commit never count",
           picked(tw_hub([focused(5, sha=OLD), pr_ci(6, sha=OLD)])) == ("", "", ""))
    yield ("twins must-fail: runs of another tree on another commit", picked(tw_hub([focused(5, sha=OTHER)])) == ("", "", ""))
    # S1/S2: no cap on the volume of other runs; the list must be whole
    many = [wrun(1000 + i, "focused-integ.yml", at="2026-12-23T08:00:00Z", jobs={"focused": "success"}) for i in range(350)]
    yield ("twins (S1): 350 other runs on the tip (4 pages) still find the twin", picked(tw_hub(many + good)) == ("5", "5", "6"))
    yield ("twins must-fail (S2): GitHub listed fewer runs than its total_count: none",
           picked(tw_hub(good, short_by=1)) == ("", "", ""))
    yield ("twins must-fail: over 500 runs on one commit is no reuse (never a partial list)",
           picked(tw_hub(good + [wrun(2000 + i, "nightly-ci.yml") for i in range(501)])) == ("", "", ""))
    yield ("twins must-fail (B2): green runs on R's first parent (main itself) are not R's own commits",
           picked(tw_hub([focused(5, sha=MAIN), pr_ci(6, sha=MAIN)])) == ("", "", ""))
    # the source run and its job
    for name, k in (("red", {"conclusion": "failure"}), ("cancelled", {"conclusion": "cancelled"}),
                    ("in progress", {"status": "in_progress", "conclusion": None})):
        yield (f"twins must-fail: the source run is {name}", picked(tw_hub([focused(5, **k), pr_ci(6, **k)])) == ("", "", ""))
    yield ("twins must-fail: a newer red run on R's commits wins over an older green one",
           picked(tw_hub(good + [focused(7, sha=R, at="2026-12-23T11:00:00Z", conclusion="failure"),
                                 pr_ci(8, sha=R, at="2026-12-23T11:00:00Z", conclusion="failure")])) == ("", "", ""))
    yield ("twins: an older red run does not block a newer green one",
           picked(tw_hub([focused(3, at="2026-12-23T09:00:00Z", conclusion="failure")] + good)) == ("5", "5", "6"))
    # S3: a newer run whose jobs are not listed yet; another caller of base.yml
    yield ("twins must-fail (S3): a newer source run still queued, its jobs not listed yet",
           picked(tw_hub(good + [wrun(7, "focused-integ.yml", at="2026-12-23T11:00:00Z", status="queued", conclusion=None),
                                 wrun(8, "batch-boot.yml", at="2026-12-23T11:00:00Z", status="queued", conclusion=None)])) == ("", "", ""))
    yield ("twins must-fail (S3): a newer red base / unit under another caller of base.yml (strict-quests.yml)",
           picked(tw_hub(good + [wrun(7, "strict-quests.yml", at="2026-12-23T11:00:00Z", conclusion="failure",
                                      jobs={"base / unit": "failure"})]))[2] == "")
    yield ("twins (S3): a newer GREEN base / unit of another workflow does not veto (and is no twin itself)",
           picked(tw_hub(good + [wrun(7, "strict-quests.yml", at="2026-12-23T11:00:00Z", jobs={"base / unit": "success"})]))
           == ("5", "5", "6"))
    yield ("twins must-fail: a `static`/`build` job of another workflow (strict-quests.yml, nightly-ci.yml) is no twin",
           picked(tw_hub([wrun(5, "strict-quests.yml", jobs={"static": "success", "boot-static": "success"}),
                          wrun(6, "nightly-ci.yml", jobs={"build": "success", "base / unit": "success"})])) == ("", "", ""))
    # S4 / D1: boot-static ran every name of main's boot_checks.txt green (its own ok line each), all it planned
    yield ("twins (D1): boot-static with every listed step and the local-only extra (n+1)/(n+1) counts",
           picked(tw_hub([boot(boot_log())]))[1] == "5")
    log, day = real_boot()
    rc, o, err = tw(tw_hub([boot(log)]))
    granted = o["bootstatic"]
    found, _t = tr.twins(R, tw_hub([boot(log)], head_checks="\n".join(day)), NOW, THIS, day)  # its day's list at both ends (2b)
    yield ("twins (D1): the REAL boot-static log of job 159013617454 (61/61, 60 names + kotlin.test) is granted against "
           "the list of its day", found["BOOTSTATIC"][0] is not None and found["BOOTSTATIC"][0][0] == 5)
    yield ("twins (D1): ... and refused against today's longer list (steps it never ran)", granted == "" and ("did not run green" in err or "61/61 boot steps" in err))
    yield ("twins must-fail (D1): a listed step missing from the log", picked(tw_hub([boot(boot_log(NAMES[1:]))]))[1] == "")
    yield ("twins must-fail (D1): a listed step only with a near name (prefix)", picked(tw_hub([boot(
        boot_log(NAMES[1:] + [NAMES[0] + " x"]))]))[1] == "")
    k = len(NAMES)
    for summary in ("FOCUSED-BOOT-STATIC 0/0 green", "FOCUSED-BOOT-STATIC 1/1 green", f"FOCUSED-BOOT-STATIC {k - 1}/{k - 1} green",
                    f"FOCUSED-BOOT-STATIC {k}/{k + 1} green", f"FOCUSED-BOOT-STATIC {k + 1}/{k + 1} red"):
        yield (f"twins must-fail (S4): every listed ok line but the summary `{summary}` is no twin",
               picked(tw_hub([boot(boot_log(summary=summary))]))[1] == "")
    yield ("twins must-fail (S4): no boot_checks names known at either end is no twin", tr.twins(
        R, tw_hub([boot(boot_log())], head_checks=""), NOW, THIS, [])[0]["BOOTSTATIC"][0] is None)
    yield ("twins (S4, 2b): main's list empty but the head's full: the head's names are asked, and all ran", tr.twins(
        R, tw_hub([boot(boot_log())]), NOW, THIS, [])[0]["BOOTSTATIC"][0] is not None)
    # D2: the compare direction, other-workflow vetoes, the source filter, older runs, R's parents, the job list
    yield ("twins must-fail (D2): the tip is compared as base=main, head=tip (an old commit main holds reads `behind` there)",
           picked(tw_hub(good, tip_status="behind")) == ("", "", "") and picked(tw_hub(good, tip_status="ahead")) == ("5", "5", "6"))
    for c in ("cancelled", "timed_out", "action_required"):
        yield (f"twins must-fail (D2): a newer {c} base / unit under another workflow vetoes", picked(tw_hub(good + [
            wrun(7, "strict-quests.yml", at="2026-12-23T11:00:00Z", conclusion=c, jobs={"base / unit": c})]))[2] == "")
    yield ("twins: an OLDER red base / unit under another workflow does not veto a newer green twin", picked(tw_hub(
        [wrun(4, "strict-quests.yml", at="2026-12-23T09:00:00Z", conclusion="failure", jobs={"base / unit": "failure"})] + good))
        == ("5", "5", "6"))
    yield ("twins: a newer SKIPPED base / unit under another workflow does not veto", picked(tw_hub(good + [
        wrun(7, "strict-quests.yml", at="2026-12-23T11:00:00Z", jobs={"base / unit": "skipped"})])) == ("5", "5", "6"))
    yield ("twins must-fail (D4): a newer queued run of ANY workflow (jobs not listed yet) vetoes", picked(tw_hub(good + [
        wrun(7, "strict-quests.yml", at="2026-12-23T11:00:00Z", status="queued", conclusion=None)])) == ("", "", ""))
    yield ("twins: an OLDER unfinished run does not veto a newer green twin", picked(tw_hub(
        [wrun(4, "strict-quests.yml", at="2026-12-23T09:00:00Z", status="in_progress", conclusion=None)] + good)) == ("5", "5", "6"))
    me = wrun(THIS, "batch-boot.yml", sha=R, at="2026-12-23T11:00:00Z", status="in_progress", conclusion=None)
    yield ("twins: a run started after this very run (it did not exist when scope asked) does not veto", picked(tw_hub(
        good + [me, wrun(120, "strict-quests.yml", at="2026-12-23T11:30:00Z", status="queued", conclusion=None)])) == ("5", "5", "6"))
    yield ("twins must-fail: R with no parent is no reuse, even with green runs on R itself",
           picked(tw_hub([focused(5, sha=R), pr_ci(6, sha=R)], parents=[])) == ("", "", ""))
    yield ("twins (D1): ok lines with trailing blanks still name their step", picked(tw_hub([boot(
        boot_log().replace("\n", "  \n"))]))[1] == "5")
    yield ("twins: R with one parent only: its own runs count, no tip asked", picked(tw_hub([focused(5, sha=R)], parents=[MAIN]))
           == ("5", "5", ""))
    yield ("twins must-fail (L3): a job list shorter than its total_count is no reuse", picked(tw_hub(good, jobs_short_by=1)) == ("", "", ""))
    yield from delta4_cases(good)
    yield from live_cases()
    yield ("twins must-fail: base / unit green without `assemble` in its gradle line",
           picked(tw_hub([wrun(5, "batch-boot.yml", jobs={"base / unit": ("success", dict.fromkeys(STEPS["base / unit"], "success"),
                                                                          tested() + "./gradlew test\n")})]))[2] == "")
    yield ("twins must-fail: the run green but the check's job red (a later step of it failed)",
           picked(tw_hub([wrun(5, "focused-integ.yml", jobs={"static": ("failure", dict.fromkeys(STEPS["static"], "success")),
                                                             "boot-static": ("cancelled", dict.fromkeys(STEPS["boot-static"], "success"))})]))
           == ("", "", ""))
    yield ("twins must-fail: the job green but its fixtures step skipped (half the check)",
           picked(tw_hub([wrun(5, "focused-integ.yml", jobs={"static": ("success", dict(dict.fromkeys(STEPS["static"], "success"), **{
               "Base fixtures (must-pass and must-fail)": "skipped"}))})]))[0] == "")
    yield ("twins must-fail: the job green but its Tested tree step missing",
           picked(tw_hub([wrun(5, "focused-integ.yml", jobs={"static": ("success", {"Base fixtures (must-pass and must-fail)": "success",
                                                                                  "Static checks": "success"})})]))[0] == "")
    yield ("twins: a run that itself stood down (CI build reused, base / static skipped) is passed over, never a twin",
           picked(tw_hub([pr_ci(6), wrun(8, "core-ci.yml", at="2026-12-23T11:00:00Z", jobs={"build": ("success", {
               tr.TESTED: "success", "Build with Gradle Wrapper": "skipped", "Run Unit Tests": "skipped"})}),
               wrun(9, "batch-boot.yml", at="2026-12-23T11:00:00Z", jobs={"base / static": "skipped", "base / unit": "skipped"})]))
           == ("", "", "6"))
    yield ("twins must-fail (3.4 a): a green core-ci `build` on R's tip that printed R's tree and ran its units is never a "
           "UNIT twin", picked(tw_hub([wrun(6, "core-ci.yml", jobs={"build": ("success", dict.fromkeys(STEPS["build"], "success"),
                                                                              tested(T) + UNIT_RAN)})]))[2] == "")
    # S6: the guards a later edit could drop unseen
    yield ("twins must-fail (S6): a job that is not finished has not stood down, even with every step reported skipped",
           picked(tw_hub([focused(5), wrun(7, "focused-integ.yml", at="2026-12-23T11:00:00Z", jobs={
               "boot-static": ("success", dict.fromkeys(STEPS["boot-static"], "skipped"))}, ),
               ], job_status={(7, "boot-static"): "in_progress"}))[1] == "")
    yield ("twins must-fail (S6): two jobs of one name in the newest run",
           picked(tw_hub([focused(5), focused(5)]))[0] == "")
    yield ("twins: base / static and base / unit of an earlier Batch boot on R's commits count",
           picked(tw_hub([wrun(5, "batch-boot.yml", jobs={"base / static": "success", "base / unit": "success"})])) == ("5", "", "5"))
    yield ("twins: this very run's own jobs are never its twin",
           picked(tw_hub([wrun(THIS, "batch-boot.yml", sha=R, jobs={"base / static": "success", "base / unit": "success"})])) == ("", "", ""))
    rc, o, err = tw(tw_hub([pr_ci(6)]))
    yield ("twins (S6, contract 3): twin_lines holds only the REUSED- lines; scope prints TWIN-LOOKUP lines only",
           o["twin_lines"].split("|") == [f"REUSED-UNIT run=6 job=60 sha={TIP} tree={T} source=batch-boot.yml:base / unit"]
           and "TWIN-LOOKUP STATIC none: " in err and "TWIN-LOOKUP UNIT 6: " in err
           and all(x.startswith("TWIN-LOOKUP ") for x in err.splitlines() if x))
    # the switch, GitHub failing
    rc, o, err = tw(tw_hub(good, message="Release\n\nReal-Run: the owner asked\n"))
    yield ("twins switch: Real-Run: in R's message: none, and no REUSED- line",
           (o["static"], o["bootstatic"], o["unit"]) == ("", "", "") and "REUSED-" not in err and "Real-Run" in err)
    for what in ("/git/commits/", "/compare/", "/actions/runs?head_sha=", "/jobs?", "/actions/jobs/"):
        rc, o, err = tw(tw_hub(good, fail=(what,)))
        yield (f"twins: GitHub failing ({what}) is no twin, and never fails the push",
               rc == 0 and (o["static"], o["bootstatic"], o["unit"]) == ("", "", "") and "REUSED-" not in err)

    def again(api, want):
        out = io.StringIO()
        return tr.main(["twins-check", R, want, str(THIS)], api, NOW, out, io.StringIO()), out.getvalue()
    yield ("twins-check: green for the same answer, and when a twin came for a check that ran itself (S5); red when a named "
           "twin went red or changed, or GitHub fails", [
               again(tw_hub(good), "static=5,bootstatic=5,unit=6")[0],
               again(tw_hub(good + [focused(7, sha=R, at="2026-12-23T11:00:00Z", conclusion="failure")]), "static=5,bootstatic=5,unit=6")[0],
               again(tw_hub(good), "static=5,bootstatic=,unit=6")[0],
               again(tw_hub(good), "static=5,bootstatic=5,unit=4")[0],
               again(tw_hub(good, fail=("/git/commits/",)), "static=5,bootstatic=5,unit=6")[0]] == [0, 1, 0, 1, 1])
    texts = [again(tw_hub(good), "static=5,bootstatic=5,unit=6")[1], again(tw_hub(good), "static=5,bootstatic=5,unit=4")[1],
             again(tw_hub(good, fail=("/git/commits/",)), "static=5,bootstatic=5,unit=6")[1]]
    yield (f"twins-check (contract 3, d19): rail-gate's lines all start TWIN-RECHECK, the same, changed and failed {texts}",
           texts[0] == "TWIN-RECHECK same as scope\n" and texts[1].startswith("TWIN-RECHECK UNIT: scope said 4, now 6")
           and texts[2].startswith("TWIN-RECHECK failed: ") and not any("REUSE" in t for t in texts))


def main():
    got = list(cases()) + list(ci_cases()) + list(wait_cases()) + list(twin_cases()) + list(union_cases())
    bad = [n for n, ok in got if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"TREE-REUSE-FIXTURES cases={len(got)} ok={len(got) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
