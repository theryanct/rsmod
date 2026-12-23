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
    yield ("refuse: only release runs count (integ/**), not an item's or early run", find(hub([run(5, branch="item/r"),
           run(6, branch="early/r")]))[1].startswith("reuse=\n"))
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


def main():
    got = list(cases())
    bad = [n for n, ok in got if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"TREE-REUSE-FIXTURES cases={len(got)} ok={len(got) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
