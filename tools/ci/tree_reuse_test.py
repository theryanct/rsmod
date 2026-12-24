#!/usr/bin/env python3
"""Must-reuse and must-not cases for tools/ci/tree_reuse.py on a made-up GitHub (run in Batch boot)."""
import datetime
import io
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import tree_reuse as tr  # noqa: E402

NOW = datetime.datetime(2026, 12, 23, 12, tzinfo=datetime.timezone.utc)
MAIN, R, R2, OTHER = "m" * 40, "r" * 40, "s" * 40, "o" * 40
T, T2 = "t" * 40, "u" * 40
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
UNIT_LOG = "2026-12-23T10:00:00Z ./gradlew test assemble --continue --console=plain\nBUILD SUCCESSFUL\n"
CI_GOOD = {"base / unit": "success", "base / static": "success", "rail-gate": "success", "boot": "success", "reused": "success"}


def ci_hub(runs, jobs=None, logs=None, trees=None, message="x", fail=(), details=None):
    """A made-up GitHub for `ci`: job ids are run id * 10 + position; logs by job id; run details by id."""
    trees = dict({MAIN: T, R: T, R2: T, OTHER: T2, EARLY: T}, **(trees or {}))
    jobs = jobs or {}

    def jl(rid):
        return list((jobs.get(rid) or CI_GOOD).items())

    def api(path, raw=False):
        if any(f in path for f in fail):
            raise RuntimeError("GitHub said: " + path)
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


def ci(api, event=None):
    out, err = io.StringIO(), io.StringIO()
    rc = tr.main(["ci", MAIN] + ([event] if event else []), api, NOW, out, err)
    return rc, out.getvalue(), err.getvalue()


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


STEPS = {"static": ("Base fixtures (must-pass and must-fail)", "Static checks"),
         "base / static": ("Base fixtures (must-pass and must-fail)", "Static checks"),
         "boot-static": ("Boot static steps",), "build": ("Build with Gradle Wrapper", "Run Unit Tests"),
         "base / unit": ("Unit tests",)}
LOGS = {"static": "2026-12-23T10:00:01.1Z BASE static: green\n", "base / static": "2026-12-23T10:00:01.1Z BASE static: green\n",
        "boot-static": "2026-12-23T10:00:01.1Z FOCUSED-BOOT-STATIC 61/61 green\n", "build": "",
        "base / unit": UNIT_LOG}
THIS = 99


def wrun(i, wf, sha=R, at="2026-12-23T10:00:00Z", status="completed", conclusion="success", jobs=None):
    """A run of workflow [wf]; jobs: {name: conclusion or (conclusion, {step: conclusion}) or (.., .., log)}."""
    return {"id": i, "wf": wf, "head_sha": sha, "status": status, "conclusion": conclusion, "created_at": at, "jobs": jobs or {}}


def focused(i, **k):
    return wrun(i, "focused-integ.yml", jobs={"static": "success", "boot-static": "success", "focused": "success"}, **k)


def pr_ci(i, **k):
    return wrun(i, "core-ci.yml", jobs={"build": "success"}, **k)


def tw_hub(runs, trees=None, message="x", fail=()):
    trees = dict({MAIN: T, R: T, R2: T, OTHER: T2}, **(trees or {}))
    jobs = {}
    for w in runs:
        for pos, (name, j) in enumerate(w["jobs"].items()):
            j = j if isinstance(j, tuple) else (j,)
            concl = j[0]
            steps = j[1] if len(j) > 1 else {s: ("skipped" if concl == "skipped" else concl) for s in STEPS.get(name, ())}
            log = j[2] if len(j) > 2 else LOGS.get(name, "")
            jobs.setdefault(w["id"], []).append({"id": w["id"] * 10 + pos, "name": name, "conclusion": concl,
                                                 "status": "completed" if concl else "in_progress",
                                                 "steps": [{"name": s, "conclusion": c} for s, c in steps.items()], "_log": log})

    def api(path, raw=False):
        if any(f in path for f in fail):
            raise RuntimeError("GitHub said: " + path)
        if "/git/commits/" in path:
            sha = path.rsplit("/", 1)[1]
            return {"tree": {"sha": trees[sha]}, "message": message if sha == R else "x"}
        if "/actions/workflows/" in path:
            wf = path.split("/actions/workflows/")[1].split("/")[0]
            mine = [w for w in runs if w["wf"] == wf]
            return {"total_count": len(mine), "workflow_runs": mine if path.endswith("page=1") else []}
        if "/actions/jobs/" in path:
            jid = int(path.split("/actions/jobs/")[1].split("/")[0])
            return next(j["_log"] for js in jobs.values() for j in js if j["id"] == jid)
        rid = int(path.split("/runs/")[1].split("/")[0])
        return {"jobs": jobs.get(rid, [])}
    return api


def tw(api, run_id=THIS):
    out, err = io.StringIO(), io.StringIO()
    rc = tr.main(["twins", R, str(run_id)], api, NOW, out, err)
    return rc, dict(x.split("=", 1) for x in out.getvalue().splitlines()), err.getvalue()


def picked(api):
    _rc, o, _e = tw(api)
    return (o["static"], o["bootstatic"], o["unit"])


def twin_cases():
    """No check twice on one tree (12-23): a named green twin, or the check runs. Must-fail first."""
    good = [focused(5), pr_ci(6)]
    rc, o, err = tw(tw_hub(good))
    yield ("twins: the item's green focused run and the PR's green CI build of the same tree: all three named, in the line form",
           rc == 0 and (o["static"], o["bootstatic"], o["unit"]) == ("5", "5", "6")
           and f"REUSED-STATIC run=5 job=50 sha={R} tree={T} source=focused-integ.yml:static" in err
           and f"REUSED-BOOTSTATIC run=5 job=51 sha={R} tree={T} source=focused-integ.yml:boot-static" in err
           and f"REUSED-UNIT run=6 job=60 sha={R} tree={T} source=core-ci.yml:build" in err
           and o["twin_lines"].split("|") == [x for x in err.splitlines() if x.startswith("REUSED-")])
    # must-fail: a different tree
    rc, o, err = tw(tw_hub([focused(5, sha=OTHER), pr_ci(6, sha=OTHER)]))
    yield ("twins must-fail: runs of another tree (one file off): none, and each says why",
           (o["static"], o["bootstatic"], o["unit"]) == ("", "", "") and err.count("REUSE-TWIN ") == 3 and "REUSED-" not in err)
    # must-fail: red or in-progress source run
    for name, k in (("red", {"conclusion": "failure"}), ("cancelled", {"conclusion": "cancelled"}),
                    ("in progress", {"status": "in_progress", "conclusion": None})):
        yield (f"twins must-fail: the source run is {name}", picked(tw_hub([focused(5, **k), pr_ci(6, **k)])) == ("", "", ""))
    yield ("twins must-fail: a newer red run of the same tree wins over an older green one",
           picked(tw_hub(good + [focused(7, sha=R2, at="2026-12-23T11:00:00Z", conclusion="failure"),
                                 pr_ci(8, sha=R2, at="2026-12-23T11:00:00Z", conclusion="failure")])) == ("", "", ""))
    yield ("twins: an older red run of the same tree does not block a newer green one",
           picked(tw_hub([focused(3, at="2026-12-23T09:00:00Z", conclusion="failure")] + good)) == ("5", "5", "6"))
    yield ("twins: a newer run of ANOTHER tree does not decide", picked(tw_hub(
        good + [focused(7, sha=OTHER, at="2026-12-23T11:00:00Z", conclusion="failure")])) == ("5", "5", "6"))
    # must-fail: another workflow's job of the same name
    yield ("twins must-fail: a `static`/`build` job of another workflow (strict-quests.yml, nightly-ci.yml) is no twin",
           picked(tw_hub([wrun(5, "strict-quests.yml", jobs={"static": "success", "boot-static": "success"}),
                          wrun(6, "nightly-ci.yml", jobs={"build": "success", "base / unit": "success"})])) == ("", "", ""))
    # must-fail: stale
    yield ("twins must-fail: a green run older than the window is stale",
           picked(tw_hub([focused(5, at="2026-12-19T10:00:00Z"), pr_ci(6, at="2026-12-19T10:00:00Z")])) == ("", "", ""))
    # must-fail: the script's own echo line in the log, a partial boot-static, a missing line
    echo = '2026-12-23T10:00:01.1Z \x1b[36;1mecho "BASE static: green"\x1b[0m\n'
    yield ("twins must-fail: the log has the summary only inside a script line (its echo), not printed",
           picked(tw_hub([wrun(5, "focused-integ.yml", jobs={"static": ("success", dict.fromkeys(STEPS["static"], "success"),
                                                                       echo)})]))[0] == "")
    yield ("twins must-fail: boot-static that ran fewer steps than it planned (60/61)",
           picked(tw_hub([wrun(5, "focused-integ.yml", jobs={"boot-static": ("success", {"Boot static steps": "success"},
                                                                            "2026-12-23T10:00:01.1Z FOCUSED-BOOT-STATIC 60/61 green\n")})]))[1] == "")
    yield ("twins must-fail: base / unit green without `assemble` in its gradle line",
           picked(tw_hub([wrun(5, "batch-boot.yml", jobs={"base / unit": ("success", {"Unit tests": "success"}, "./gradlew test\n")})]))[2] == "")
    yield ("twins must-fail: the run green but the check's job red (a later step of it failed)",
           picked(tw_hub([wrun(5, "focused-integ.yml", jobs={"static": ("failure", dict.fromkeys(STEPS["static"], "success")),
                                                             "boot-static": ("cancelled", {"Boot static steps": "success"})})]))
           == ("", "", ""))
    # must-fail: a job green but a needed step skipped or red; a twin of a twin
    yield ("twins must-fail: the job green but its fixtures step skipped (half the check)",
           picked(tw_hub([wrun(5, "focused-integ.yml", jobs={"static": ("success", {"Base fixtures (must-pass and must-fail)": "skipped",
                                                                                   "Static checks": "success"})})]))[0] == "")
    yield ("twins: a run that itself stood down (CI build reused, base / static skipped) is passed over, never a twin",
           picked(tw_hub([pr_ci(6), wrun(8, "core-ci.yml", at="2026-12-23T11:00:00Z", jobs={"build": ("success", {
               "Build with Gradle Wrapper": "skipped", "Run Unit Tests": "skipped"})}),
               wrun(9, "batch-boot.yml", at="2026-12-23T11:00:00Z", jobs={"base / static": "skipped", "base / unit": "skipped"})]))
           == ("", "", "6"))
    yield ("twins: base / static and base / unit of an earlier Batch boot of the same tree count",
           picked(tw_hub([wrun(5, "batch-boot.yml", jobs={"base / static": "success", "base / unit": "success"})])) == ("5", "", "5"))
    yield ("twins: this very run's own jobs are never its twin",
           picked(tw_hub([wrun(THIS, "batch-boot.yml", jobs={"base / static": "success", "base / unit": "success"})])) == ("", "", ""))
    # the switch, GitHub failing
    rc, o, err = tw(tw_hub(good, message="Release\n\nReal-Run: the owner asked\n"))
    yield ("twins switch: Real-Run: in R's message: none, and no REUSED- line",
           (o["static"], o["bootstatic"], o["unit"]) == ("", "", "") and "REUSED-" not in err and "Real-Run" in err)
    for what in ("/git/commits/", "/actions/workflows/", "/jobs?"):
        rc, o, err = tw(tw_hub(good, fail=(what,)))
        yield (f"twins: GitHub failing ({what}) is no twin, and never fails the push",
               rc == 0 and (o["static"], o["bootstatic"], o["unit"]) == ("", "", "") and "REUSED-" not in err)
    rc, o, err = tw(tw_hub(good, fail=("/actions/jobs/",)))
    yield ("twins: no job log to read is no twin for the checks that need a log line (core-ci's build needs none)",
           rc == 0 and (o["static"], o["bootstatic"], o["unit"]) == ("", "", "6") and "REUSED-STATIC" not in err)

    def again(api, want):
        out = io.StringIO()
        return tr.main(["twins-check", R, want, str(THIS)], api, NOW, out, io.StringIO()), out.getvalue()
    yield ("twins-check: green only for the same answer now; red when a twin went red, a new one came, or GitHub fails", [
        again(tw_hub(good), "static=5,bootstatic=5,unit=6")[0],
        again(tw_hub(good + [focused(7, sha=R2, at="2026-12-23T11:00:00Z", conclusion="failure")]), "static=5,bootstatic=5,unit=6")[0],
        again(tw_hub(good), "static=5,bootstatic=,unit=6")[0],
        again(tw_hub(good, fail=("/actions/workflows/",)), "static=5,bootstatic=5,unit=6")[0]] == [0, 1, 1, 1])


def main():
    got = list(cases()) + list(ci_cases()) + list(twin_cases())
    bad = [n for n, ok in got if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"TREE-REUSE-FIXTURES cases={len(got)} ok={len(got) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
