#!/usr/bin/env python3
"""Must-prune and must-keep cases for tools/ci/branch_prune.py, on a made-up GitHub and git (run in Batch boot)."""
import datetime
import io
import os
import sys
import types

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import branch_prune as bp  # noqa: E402

NOW = datetime.datetime(2026, 12, 23, 12, tzinfo=datetime.timezone.utc)
OLD, NEW = "2026-12-21T10:00:00Z", "2026-12-23T11:00:00Z"
HEAD = "h" * 40


class Hub:
    """A made-up repository: branches {name: sha}, runs {branch: [run]}, open PR heads, protected names, running runs,
    and what git knows: ancestors {sha: set of shas it is an ancestor of}, tip times."""

    def __init__(self, branches, runs=None, open_heads=(), protected=(), running=(), contained=(), on_main=(), times=None,
                 moved=None, fail=None, open_bases=(), queued=()):
        self.open_bases, self.queued = sorted(open_bases), list(queued)
        self.branches, self.runs = dict(branches), runs or {}
        self.open_heads, self.protected, self.running = set(open_heads), set(protected), list(running)
        self.contained, self.on_main, self.times = set(contained), set(on_main), times or {}
        self.moved, self.fail, self.calls, self.tags = moved or {}, fail, [], []

    def api(self, args):
        self.calls.append(args)
        path = args[-1] if args[0] != "-X" else args[2]
        if self.fail and self.fail in path:
            raise bp.Stop("GitHub said: " + path)
        if args[0] == "-X" and args[1] == "POST":
            self.tags.append(args[4].split("=", 1)[1])
            return {}
        if args[0] == "-X" and args[1] == "DELETE":
            del self.branches[path.rsplit("/heads/", 1)[1].replace("%2F", "/")]
            return None
        if path == f"repos/{bp.REPO}":
            return {"default_branch": "main"}
        if "/branches" in path:
            names = self.protected if "protected=true" in path else self.branches
            items = [{"name": n, "commit": {"sha": self.branches.get(n, "p" * 40)}} for n in sorted(names)]
            page = int(path.rsplit("page=", 1)[1])
            return items[(page - 1) * 100:page * 100]
        if "/pulls" in path:
            if not path.endswith("page=1"):
                return []
            return ([{"head": {"ref": n, "repo": {"full_name": bp.REPO}}, "base": {"ref": "main"}} for n in sorted(self.open_heads)]
                    + [{"head": {"ref": "x", "repo": {"full_name": "someone/fork"}}, "base": {"ref": n}} for n in self.open_bases])
        if "/actions/runs?status=" in path:
            st = path.split("status=")[1].split("&")[0]
            ws = [{"head_branch": b} for b in (self.running if st == "in_progress" else self.queued if st == "queued" else [])]
            return {"total_count": len(ws), "workflow_runs": ws}
        if "/actions/runs?branch=" in path:
            name = path.split("branch=")[1].split("&")[0].replace("%2F", "/")
            rs = self.runs.get(name, [])
            return {"total_count": len(rs), "workflow_runs": rs[:1]}
        if "/git/ref/heads/" in path:
            name = path.split("/git/ref/heads/")[1].replace("%2F", "/")
            return {"object": {"sha": self.moved.get(name, self.branches[name])}}
        raise AssertionError(path)

    def git(self, *a):
        if a[0] == "merge-base":
            sha, target = a[2], a[3]
            ok = (sha in self.on_main) if target == "origin/main" else (sha in self.contained)
            return types.SimpleNamespace(returncode=0 if ok else 1, stderr="", stdout="")
        if a[0] == "show":
            return types.SimpleNamespace(returncode=0, stderr="", stdout=self.times.get(a[-1], NEW))
        raise AssertionError(a)


def run(hub, *argv):
    out = io.StringIO()
    rc = bp.main(list(argv), hub.api, hub.git, NOW, out)
    return rc, out.getvalue()


def done(r):
    return {"status": "completed", "updated_at": r}


def sha(c):
    return c * 40


def cases():
    # merged: contained branches go, the others stay; a contained one main lacks is archived first
    h = Hub({"item/a": sha("a"), "item/b": sha("b"), "item/c": sha("c")}, contained={sha("a"), sha("c")}, on_main={sha("c")})
    rc, out = run(h, "merged", HEAD)
    yield ("merged: every branch contained in the PR's head goes; one main lacks is archived on its tip first",
           rc == 0 and sorted(h.branches) == ["item/b"] and h.tags == [f"refs/tags/archive/item/a-{sha('a')[:9]}"]
           and f"PRUNE item/a {sha('a')[:12]} merged archived" in out and f"PRUNE item/c {sha('c')[:12]} merged contained" in out)
    # the never list, each by itself, contained or due as they may be
    for name, kw, why in (("main", {}, None), ("bundle/x", {}, None), ("parked/x", {}, None), ("wip/x", {}, None),
                          ("item/open", {"open_heads": ["item/open"]}, "open PR"),
                          ("item/run", {"running": ["item/run"]}, "a run is using it"),
                          ("item/queued", {"queued": ["item/queued"]}, "a run is using it"),
                          ("item/base", {"open_bases": ["item/base"]}, "open PR"),
                          ("item/prot", {"protected": ["item/prot"]}, "protected")):
        h = Hub({name: sha("d")}, contained={sha("d")}, **kw)
        rc, out = run(h, "merged", HEAD)
        yield (f"never: {name} ({why or 'deny list'}) stays though contained", rc == 0 and name in h.branches
               and not any(c[0] == "-X" for c in h.calls) and (why is None or f"KEEP {name}: {why}" in out))
    # daily: by name and age
    h = Hub({"probe/a": sha("1"), "early/b": sha("2"), "integ/c": sha("3"), "item/x-red2": sha("4"), "item/x": sha("5"),
             "probe/new": sha("6"), "probe/norun": sha("7"), "probe/norun-new": sha("8"), "probe/busy": sha("9")},
            runs={"probe/a": [done(OLD)], "early/b": [done(OLD)], "integ/c": [done(OLD)], "item/x-red2": [done(OLD)],
                  "item/x": [done(OLD)], "probe/new": [done(NEW)], "probe/busy": [{"status": "in_progress", "updated_at": OLD}]},
            times={sha("7"): "2026-12-20T10:00:00+00:00", sha("8"): "2026-12-22T10:00:00+00:00"}, on_main=set())
    rc, out = run(h, "daily")
    yield ("daily: probe/, early/, integ/ and item/*-red* whose newest run ended over 24 h ago, or with no run and a tip over"
           " 2 days old; a newer, unfinished or other branch stays",
           rc == 0 and sorted(h.branches) == ["item/x", "probe/busy", "probe/new", "probe/norun-new"]
           and len(h.tags) == 5)
    # dry run: the same list, nothing changed
    h = Hub({"item/a": sha("a")}, contained={sha("a")})
    rc, out = run(h, "merged", HEAD, "--dry-run")
    yield ("dry run: the same lines, no tag, no deletion", rc == 0 and "item/a" in h.branches and h.tags == []
           and "PRUNE item/a" in out and "(dry run)" in out and not any(c[0] == "-X" for c in h.calls))
    # moved since the list: skipped
    h = Hub({"item/a": sha("a"), "item/b": sha("b")}, contained={sha("a"), sha("b")}, on_main={sha("a"), sha("b")},
            moved={"item/a": sha("z")})
    rc, out = run(h, "merged", HEAD)
    yield ("moved: a branch whose sha changed since the list is skipped, the others go", rc == 0 and "item/a" in h.branches
           and "item/b" not in h.branches and "SKIP item/a: moved" in out)
    # a non-ancestor of main is archived before its deletion, in that order
    h = Hub({"item/a": sha("a")}, contained={sha("a")})
    run(h, "merged", HEAD)
    order = [c[1] for c in h.calls if c[0] == "-X"]
    yield ("nothing lost: the tag on a tip main lacks comes before the deletion", order == ["POST", "DELETE"])
    # limits and failures
    h = Hub({f"item/{i:02}": sha("a") for i in range(31)}, contained={sha("a")}, on_main={sha("a")})
    rc, out = run(h, "merged", HEAD)
    yield ("31 to prune: red, all listed, nothing deleted", rc == 1 and len(h.branches) == 31 and "31 branches to prune, over 30" in out
           and "item/30" in out and not any(c[0] == "-X" for c in h.calls))
    h = Hub({f"item/{i:02}": sha("a") for i in range(30)}, contained={sha("a")}, on_main={sha("a")})
    yield ("30 to prune is allowed", run(h, "merged", HEAD)[0] == 0 and not h.branches)
    for what in ("/branches", "/pulls", "actions/runs?status=", "/git/ref/heads/", "/git/refs/heads/"):
        h = Hub({"item/a": sha("a")}, contained={sha("a")}, on_main={sha("a")}, fail=what)
        rc, out = run(h, "merged", HEAD)
        yield (f"a failed GitHub call ({what}) stops red", rc == 1 and "::error::branch prune: GitHub said" in out)
    h = Hub({"item/a": sha("a")}, contained={sha("a")}, fail="/git/refs")
    rc, out = run(h, "merged", HEAD)
    yield ("a failed tag stops red before the deletion", rc == 1 and "item/a" in h.branches)
    wf = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".github", "workflows", "branch-prune.yml"),
              encoding="utf-8").read()
    yield ("wiring: main's copy is checked out, a fork PR or an unmerged one does nothing, a dispatch lists only by"
           " default, contents: write and no secrets",
           "ref: main\n" in wf and "pull_request.merged == true && github.event.pull_request.head.repo.full_name == github.repository" in wf
           and "default: true" in wf and "inputs.dry_run && '--dry-run'" in wf and "contents: write" in wf
           and "secrets." not in wf and "pull_request_target" not in wf)
    yield ("usage: anything else is no run", run(Hub({}), "merged")[0] == 2 and run(Hub({}), "weekly")[0] == 2)


def main():
    got = list(cases())
    bad = [n for n, ok in got if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"BRANCH-PRUNE-FIXTURES cases={len(got)} ok={len(got) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
