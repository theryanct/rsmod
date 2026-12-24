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
HEAD, BASE = "h" * 40, "b" * 40


class Hub:
    """A made-up repository: branches {name: sha}, runs {branch: [run]}, open PR heads, protected names, running runs,
    and what git knows: ancestors {sha: set of shas it is an ancestor of}, tip times."""

    def __init__(self, branches, runs=None, open_heads=(), protected=(), running=(), contained=(), on_main=(), times=None,
                 moved=None, fail=None, open_bases=(), queued=(), in_base=(), old_tags=None, git_err=(), by_status=None,
                 gone=None):
        self.by_status = by_status or {}  # status -> branch names (or raw run dicts) of unfinished runs
        self.old_tags, self.git_err = old_tags or {}, set(git_err)  # git_err: shas this checkout lacks (git says 128)
        self.open_bases, self.queued, self.in_base = sorted(open_bases), list(queued), set(in_base)
        self.branches, self.runs = dict(branches), runs or {}
        self.open_heads, self.protected, self.running = set(open_heads), set(protected), list(running)
        self.contained, self.on_main, self.times = set(contained), set(on_main), times or {}
        self.moved, self.fail, self.calls, self.tags = moved or {}, fail, [], []
        # gone: {name: (when, gh's stderr)}: someone else deleted the branch after our list. when = "read" (our re-read
        # answers this) or "delete" (the re-read still sees it, our DELETE answers this).
        self.gone = gone or {}

    def api(self, args):
        self.calls.append(args)
        path = args[-1] if args[0] != "-X" else args[2]
        if self.fail and self.fail in path:
            raise bp.Stop("GitHub said: " + path)
        if args[0] == "-X" and args[1] == "POST":
            ref = args[4].split("=", 1)[1]
            if ref in self.old_tags:
                raise bp.Stop("GitHub said: gh api -X POST: Reference already exists (HTTP 422)")
            self.tags.append(ref)
            return {}
        if "/git/ref/tags/" in path:
            return {"object": {"sha": self.old_tags["refs/tags/" + path.split("/git/ref/tags/")[1].replace("%2F", "/")]}}
        if args[0] == "-X" and args[1] == "DELETE":
            name = path.rsplit("/heads/", 1)[1].replace("%2F", "/")
            if self.gone.get(name, (None,))[0] == "delete":
                self.branches.pop(name, None)
                raise bp.Stop("GitHub said: gh api -X DELETE " + path + ": " + self.gone[name][1])
            del self.branches[path.rsplit("/heads/", 1)[1].replace("%2F", "/")]
            return None
        if path == f"repos/{bp.REPO}":
            return {"default_branch": "main"}
        if "/branches" in path:
            names = self.protected if "protected=true" in path else self.branches
            items = [{"name": n, "commit": {"sha": self.branches.get(n, "p" * 40)}} for n in sorted(names)]
            page = int(path.rsplit("page=", 1)[1])
            return items[(page - 1) * 100:page * 100]
        if "/pulls" in path:  # paged like GitHub: 100 a page
            items = ([{"head": {"ref": n, "repo": {"full_name": bp.REPO}}, "base": {"ref": "main"}} for n in sorted(self.open_heads)]
                     + [{"head": {"ref": "x", "repo": {"full_name": "someone/fork"}}, "base": {"ref": n}} for n in self.open_bases])
            page = int(path.rsplit("page=", 1)[1])
            return items[(page - 1) * 100:page * 100]
        if "/actions/runs?status=" in path:
            st = path.split("status=")[1].split("&")[0]
            names = self.by_status.get(st, self.running if st == "in_progress" else self.queued if st == "queued" else [])
            ws = [b if isinstance(b, dict) else {"head_branch": b} for b in names]
            page = int(path.rsplit("page=", 1)[1])
            # GitHub's lists and their counts disagree (3.1's merge, 12-24: total_count 5 ahead of the list). Every fake
            # of a GitHub list here gives a count that is not the list's length, so nothing may read it.
            return {"total_count": len(ws) + 5, "workflow_runs": ws[(page - 1) * 100:page * 100]}
        if "/actions/runs?branch=" in path:
            name = path.split("branch=")[1].split("&")[0].replace("%2F", "/")
            rs = self.runs.get(name, [])
            return {"total_count": len(rs) + 5, "workflow_runs": rs[:1]}  # a count that is not the list's (see above)
        if "/git/ref/heads/" in path:
            name = path.split("/git/ref/heads/")[1].replace("%2F", "/")
            if self.gone.get(name, (None,))[0] == "read":
                self.branches.pop(name, None)
                raise bp.Stop("GitHub said: gh api " + path + ": " + self.gone[name][1])
            return {"object": {"sha": self.moved.get(name, self.branches[name])}}
        raise AssertionError(path)

    def git(self, *a):
        if a[0] == "merge-base":
            sha, target = a[2], a[3]
            if sha in self.git_err or target in self.git_err:
                return types.SimpleNamespace(returncode=128, stderr=f"fatal: Not a valid commit name {target}", stdout="")
            ok = (sha in self.on_main) if target == "origin/main" else (sha in self.in_base) if target == BASE else (sha in self.contained)
            return types.SimpleNamespace(returncode=0 if ok else 1, stderr="", stdout="")
        if a[0] == "show":
            return types.SimpleNamespace(returncode=0, stderr="", stdout=self.times.get(a[-1], OLD))
        raise AssertionError(a)


def run(hub, *argv, keep_file=bp.KEEP_FILE):
    out = io.StringIO()
    rc = bp.main(list(argv), hub.api, hub.git, NOW, out, keep_file)
    return rc, out.getvalue()


def keep_cases():
    import tempfile
    d = tempfile.mkdtemp()
    real = bp.read_keep()
    yield ("keep file: main's copy names parked-laptop, parked/*, wip/*, bundle/*",
           {"parked-laptop", "parked/*", "wip/*", "bundle/*"} <= set(real))
    yield ("keep file: main's copy names the owner's 22 protected branches", len(set(real) & {
        "ci/deploy-check", "feat/dialogue-tree-walker", "feat/qh-sync-skilling", "feat/skilling-boss-callisto-artio", "feat/world-boss-obor",
        "feat/world-qh-multivar", "feat/world-qh-npcfamily", "fix/world-wander-no-walkanim", "integ/b9", "integ/batch207b",
        "probe-login-strict-local", "probe/churn-mustfail", "probe/churn-mustfail2", "probe/fast1-both", "probe/fast2-rules",
        "probe/med-no-prayer", "probe/mm-mustfail", "probe/p1-wlb", "probe/pick-five", "probe/pick-three", "probe/pt3b",
        "probe/vorkath-mustfail"}) == 22)
    p = os.path.join(d, "keep.txt")
    with open(p, "w", encoding="utf-8") as f:
        f.write("# comment\nitem/keepme  # why\n\n")
    h = Hub({"item/keepme": sha("a"), "item/go": sha("b")}, contained={sha("a"), sha("b")}, on_main={sha("a"), sha("b")})
    rc, out = run(h, "merged", HEAD, BASE, keep_file=p)
    yield ("keep file: a glob it names stays though contained, comments aside", rc == 0 and "item/keepme" in h.branches
           and "item/go" not in h.branches)
    for what, path in (("missing", os.path.join(d, "none.txt")), ("empty", os.path.join(d, "empty.txt"))):
        if what == "empty":
            open(path, "w").write("# only a comment\n")
        h = Hub({"item/go": sha("b")}, contained={sha("b")}, on_main={sha("b")})
        rc, out = run(h, "merged", HEAD, BASE, keep_file=path)
        yield (f"keep file {what}: red, nothing deleted, GitHub not even asked", rc == 1 and "item/go" in h.branches
               and h.calls == [] and "keep file" in out)


def review_cases():
    """12-23 review of 7433d3686: the red-copy name anchored, an archive tag from an earlier run, a fresh tip in daily."""
    names = ["item/x-red", "item/x-red2", "item/x-red-3", "item/x-red2-1", "item/ui-redesign", "item/redo", "item/x-reduce",
             "item/x-red-b", "item/red"]
    h = Hub({n: sha(chr(97 + i)) for i, n in enumerate(names)}, runs={n: [done(OLD)] for n in names})
    rc, out = run(h, "daily")
    yield ("daily: item/<name>-red and digits only; item/ui-redesign, item/redo, item/x-reduce, item/x-red-b stay",
           rc == 0 and sorted(h.branches) == sorted(["item/ui-redesign", "item/redo", "item/x-reduce", "item/x-red-b", "item/red"]))
    tag = f"refs/tags/archive/item/a-{sha('a')[:9]}"
    h = Hub({"item/a": sha("a")}, contained={sha("a")}, old_tags={tag: sha("a")})
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("archive tag already there on the same sha: fine, the branch goes, the run is green",
           rc == 0 and "item/a" not in h.branches and f"PRUNE item/a {sha('a')[:12]} merged archived" in out)
    h = Hub({"item/a": sha("a"), "item/b": sha("b")}, contained={sha("a"), sha("b")}, old_tags={tag: sha("z")})
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("archive tag of that name on another sha: that branch is skipped and listed, the others go, green",
           rc == 0 and "item/a" in h.branches and "item/b" not in h.branches and "SKIP item/a: tag archive/item/a-" in out)
    h = Hub({"probe/fresh": sha("f")}, runs={"probe/fresh": [done(OLD)]}, times={sha("f"): "2026-12-23T09:00:00+00:00"})
    rc, out = run(h, "daily")
    yield ("daily: a tip pushed in the last 6 h stays though its newest run is old", rc == 0 and "probe/fresh" in h.branches)


def merge_guard_cases():
    # a) at the base's tip (made from main, no commit yet): stays
    h = Hub({"item/new": sha("n")}, contained={sha("n")}, in_base={sha("n")}, on_main={sha("n")})
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("merged: a branch whose tip the PR's base already has (made at main's tip) stays", rc == 0 and "item/new" in h.branches)
    # b) 12-23: the release's own branches go at once, however fresh (kept, they turned the next ticket's tidy red)
    h = Hub({"integ/r": HEAD, "item/r": HEAD, "item/fresh": sha("f")}, contained={sha("f")},
            times={HEAD: "2026-12-23T11:50:00+00:00", sha("f"): "2026-12-23T11:40:00+00:00"},
            runs={"integ/r": [done("2026-12-23T11:55:00Z")], "item/r": [done("2026-12-23T11:55:00Z")]})
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("merged: branches whose tip IS the merged head go at once, pushed and run minutes ago (archived: squash)",
           rc == 0 and "integ/r" not in h.branches and "item/r" not in h.branches and f"PRUNE integ/r {HEAD[:12]} merged archived" in out)
    yield ("merged: a fresh branch the head contains goes at once", "item/fresh" not in h.branches and "last 6 h" not in out)
    # must-keep beside it, each with a fresh tip and a fresh run, the merged head all around
    fresh = {"times": {sha("x"): "2026-12-23T11:50:00+00:00"}}
    h = Hub({"item/next": sha("x")}, runs={"item/next": [done("2026-12-23T11:55:00Z")]}, **fresh)
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("merged: a branch with one commit beyond the head (not contained) stays", rc == 0 and "item/next" in h.branches)
    for name, kw in (("bundle/content-c9", {}), ("wip/dialogue", {}), ("item/unmerged", {"open_heads": ["item/unmerged"]}),
                     ("integ/b9", {}), ("probe/vorkath-mustfail", {}), ("feat/world-boss-obor", {}), ("parked-laptop", {})):
        h = Hub({name: HEAD}, contained={HEAD}, **kw)
        rc, out = run(h, "merged", HEAD, BASE)
        yield (f"merged: {name} stays though its tip is the merged head", rc == 0 and name in h.branches
               and not any(c[0] == "-X" for c in h.calls))
    h = Hub({"integ/r": sha("r")}, contained={sha("r")}, runs={"integ/r": [{"status": "completed", "created_at": OLD,
                                                                           "updated_at": "2026-12-23T07:00:00Z"}]})
    rc, out = run(h, "daily")
    yield ("daily: a run's age is its updated_at, not created_at", rc == 0 and "integ/r" in h.branches)
    # c) daily never takes item/* other than item/*-red*
    h = Hub({"item/old": sha("o"), "item/x-red": sha("p")}, runs={"item/old": [done(OLD)], "item/x-red": [done(OLD)]})
    rc, out = run(h, "daily")
    yield ("daily: an old item/* stays (it goes only after its merge); item/*-red* goes", rc == 0 and "item/old" in h.branches
           and "item/x-red" not in h.branches)


def should_fix_cases():
    """3.1 review should-fixes 1 and 6: a git error is red, never "not an ancestor"; every list is read past page 1."""
    for what, kw in (("the PR's head", {"git_err": {HEAD}}), ("the PR's base", {"git_err": {BASE}}),
                     ("one branch's tip", {"git_err": {sha("a")}})):
        h = Hub({"item/a": sha("a"), "item/b": sha("b")}, contained={sha("a"), sha("b")}, **kw)
        rc, out = run(h, "merged", HEAD, BASE)
        yield (f"git error (128) on {what}: red, nothing tagged or deleted", rc == 1 and len(h.branches) == 2
               and not any(c[0] == "-X" for c in h.calls) and "::error::branch prune: git merge-base" in out)
    # paging: a name only on page 2 of each list still counts
    many = {f"item/p{i:03}": sha("q") for i in range(150)}
    h = Hub(many | {"item/zz": sha("a")}, contained={sha("a")}, on_main={sha("a")})
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("paging: a contained branch only on page 2 of the branch list goes", rc == 0 and "item/zz" not in h.branches
           and len(h.branches) == 150)
    h = Hub({"item/zz": sha("a")}, contained={sha("a")}, protected=[f"item/p{i:03}" for i in range(150)] + ["item/zz"])
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("paging: a name only on page 2 of the protected list stays", rc == 0 and "item/zz" in h.branches
           and "KEEP item/zz: protected" in out)
    h = Hub({"item/zz": sha("a")}, contained={sha("a")}, open_heads=[f"item/p{i:03}" for i in range(150)] + ["item/zz"])
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("paging: the head of an open PR only on page 2 stays", rc == 0 and "item/zz" in h.branches
           and "KEEP item/zz: open PR" in out)
    h = Hub({"item/zz": sha("a")}, contained={sha("a")}, open_heads=[f"item/p{i:03}" for i in range(99)],
            open_bases=["item/zz"])
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("paging: exactly 100 open PRs, the 100th's base stays (page 2 is asked)", rc == 0 and "item/zz" in h.branches)
    # 12-24, 3.1's merge: total_count ahead of the list stopped every merge red; the list's pages decide now
    h = Hub({"integ/r": HEAD, "item/busy": HEAD}, contained={HEAD}, running=["main", "main", "main", "item/busy"])
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("running runs: a total_count ahead of the list is no stop; the listed branch stays, the release's goes",
           rc == 0 and "integ/r" not in h.branches and "item/busy" in h.branches and "KEEP item/busy: a run is using it" in out)
    h = Hub({"item/zz": HEAD}, contained={HEAD}, running=["main"] * 150 + ["item/zz"])
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("paging: a branch whose run is only on page 2 of the running list stays", rc == 0 and "item/zz" in h.branches)
    h = Hub({"item/zz": HEAD}, contained={HEAD}, running=["main"] * 99 + ["item/zz"])
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("paging: exactly 100 running runs, the 100th's branch stays (page 2 is asked)", rc == 0 and "item/zz" in h.branches)
    # Can a branch with a run still going be deleted? No, whatever the status, on page 1 or later, merged rule too.
    for st in bp.UNFINISHED:
        h = Hub({"integ/r": HEAD, "item/busy": HEAD}, contained={HEAD}, by_status={st: ["main"] * 120 + ["item/busy"]})
        rc, out = run(h, "merged", HEAD, BASE)
        yield (f"merged: a contained branch with a {st} run (page 2) stays; the idle one goes",
               rc == 0 and "item/busy" in h.branches and "integ/r" not in h.branches and "KEEP item/busy: a run is using it" in out)
    yield ("every unfinished status GitHub has is read", bp.UNFINISHED == ("queued", "in_progress", "waiting", "requested", "pending"))
    h = Hub({"integ/r": HEAD}, contained={HEAD}, running=["main"] * 150, fail="status=in_progress&per_page=100&page=2")
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("a failed later page of the running list: red, nothing deleted", rc == 1 and "integ/r" in h.branches
           and not any(c[0] == "-X" for c in h.calls))
    for what, bad in (("no head_branch", {"id": 1}), ("a null head_branch", {"head_branch": None}), ("not a run", 7)):
        h = Hub({"integ/r": HEAD}, contained={HEAD}, by_status={"queued": ["main", bad]})
        rc, out = run(h, "merged", HEAD, BASE)
        yield (f"an unreadable run ({what}) in the running list: red, nothing deleted", rc == 1 and "integ/r" in h.branches
               and not any(c[0] == "-X" for c in h.calls) and "not a list of runs with a branch" in out)
    # Tonight's real case (3.1's merge, run 51487712482): CI and Bot dist on main in progress, the prune run itself on the
    # PR's head (GitHub's delete-on-merge had removed that branch already), Batch boot on main queued, and a total_count 5
    # ahead of every list. The prune goes on: the release's integ/ branch is archived and deleted, nothing else.
    h = Hub({"integ/tools-3-1": HEAD, "main": sha("m"), "item/other": sha("o")}, contained={HEAD},
            by_status={"in_progress": ["main", "main", "item/tools-prune-split"], "queued": ["main"]})
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("must-fail turned pass (12-24 real case): count ahead of the list right after a merge, the prune proceeds on"
           " the right branches only", rc == 0 and sorted(h.branches) == ["item/other", "main"]
           and h.tags == [f"refs/tags/archive/integ/tools-3-1-{HEAD[:9]}"] and "over " not in out)
    wf = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".github", "workflows", "branch-prune.yml"),
              encoding="utf-8").read()
    yield ("wiring (should-fix 2): the merged rule runs only for a PR into the default branch",
           "github.event.pull_request.base.ref == github.event.repository.default_branch" in wf)


def done(r):
    return {"status": "completed", "updated_at": r}


def sha(c):
    return c * 40


def cases():
    # merged: contained branches go, the others stay; a contained one main lacks is archived first
    h = Hub({"item/a": sha("a"), "item/b": sha("b"), "item/c": sha("c")}, contained={sha("a"), sha("c")}, on_main={sha("c")})
    rc, out = run(h, "merged", HEAD, BASE)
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
        rc, out = run(h, "merged", HEAD, BASE)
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
    rc, out = run(h, "merged", HEAD, BASE, "--dry-run")
    yield ("dry run: the same lines, no tag, no deletion", rc == 0 and "item/a" in h.branches and h.tags == []
           and "PRUNE item/a" in out and "(dry run)" in out and not any(c[0] == "-X" for c in h.calls))
    # moved since the list: skipped
    h = Hub({"item/a": sha("a"), "item/b": sha("b")}, contained={sha("a"), sha("b")}, on_main={sha("a"), sha("b")},
            moved={"item/a": sha("z")})
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("moved: a branch whose sha changed since the list is skipped, the others go", rc == 0 and "item/a" in h.branches
           and "item/b" not in h.branches and "SKIP item/a: moved" in out)
    # a non-ancestor of main is archived before its deletion, in that order
    h = Hub({"item/a": sha("a")}, contained={sha("a")})
    run(h, "merged", HEAD, BASE)
    order = [c[1] for c in h.calls if c[0] == "-X"]
    yield ("nothing lost: the tag on a tip main lacks comes before the deletion", order == ["POST", "DELETE"])
    # limits and failures
    h = Hub({f"item/{i:02}": sha("a") for i in range(31)}, contained={sha("a")}, on_main={sha("a")})
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("31 to prune: red, all listed, nothing deleted", rc == 1 and len(h.branches) == 31 and "31 branches to prune, over 30" in out
           and "item/30" in out and not any(c[0] == "-X" for c in h.calls))
    h = Hub({f"item/{i:02}": sha("a") for i in range(30)}, contained={sha("a")}, on_main={sha("a")})
    yield ("30 to prune is allowed", run(h, "merged", HEAD, BASE)[0] == 0 and not h.branches)
    for what in ("/branches", "/pulls", "actions/runs?status=", "/git/ref/heads/", "/git/refs/heads/"):
        h = Hub({"item/a": sha("a")}, contained={sha("a")}, on_main={sha("a")}, fail=what)
        rc, out = run(h, "merged", HEAD, BASE)
        yield (f"a failed GitHub call ({what}) stops red", rc == 1 and "::error::branch prune: GitHub said" in out)
    h = Hub({"item/a": sha("a")}, contained={sha("a")}, fail="/git/refs")
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("a failed tag stops red before the deletion", rc == 1 and "item/a" in h.branches)
    wf = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".github", "workflows", "branch-prune.yml"),
              encoding="utf-8").read()
    yield ("wiring: main's copy is checked out, a fork PR or an unmerged one does nothing, a dispatch lists only by"
           " default, contents: write and no secrets",
           "ref: main\n" in wf and "pull_request.merged == true && github.event.pull_request.head.repo.full_name == github.repository" in wf
           and "default: true" in wf and "inputs.dry_run && '--dry-run'" in wf and "contents: write" in wf
           and "secrets." not in wf and "pull_request_target" not in wf)
    yield ("usage: anything else is no run", run(Hub({}), "merged", HEAD)[0] == 2 and run(Hub({}), "weekly")[0] == 2)


NOT_FOUND = "gh: Not Found (HTTP 404)"  # real: GET git/ref/heads/<a branch that is not there>
NO_REF = "gh: Reference does not exist (HTTP 422)"  # real: DELETE git/refs/heads/<a branch that is not there>


def gone_cases():
    # 3.2c's merge (12-24): GitHub's delete-on-merge can beat our delete, in either order. Gone = done, the run goes on.
    two = {"item/a": sha("a"), "item/b": sha("b")}
    for when, said in (("read", NOT_FOUND), ("delete", NO_REF)):
        h = Hub(two, contained={sha("a"), sha("b")}, on_main={sha("a"), sha("b")}, gone={"item/a": (when, said)})
        rc, out = run(h, "merged", HEAD, BASE)
        yield (f"gone at the {when}: GONE item/a, the run goes on, item/b is deleted, only ours counted",
               rc == 0 and not h.branches and "GONE item/a:" in out and "PRUNE item/a" not in out
               and "PRUNE item/b" in out and "candidates=2 deleted=1" in out and "::error::" not in out)
    # an archived one (main lacks its tip) gone at the delete: its tag stays, nothing is lost
    h = Hub({"item/a": sha("a")}, contained={sha("a")}, gone={"item/a": ("delete", NO_REF)})
    rc, out = run(h, "merged", HEAD, BASE)
    yield ("gone after its archive tag: GONE, the tag is kept", rc == 0 and "GONE item/a:" in out
           and h.tags == [f"refs/tags/archive/item/a-{sha('a')[:9]}"])
    # neighbours that are NOT gone stay red, nothing after them deleted
    for when, said, what in (("delete", "gh: Validation Failed (HTTP 422)", "another 422 at the delete"),
                             ("delete", NOT_FOUND, "a 404 at the delete"),
                             ("read", NO_REF, "a 422 at the re-read"),
                             ("read", "gh: Server Error (HTTP 500)", "a 500 at the re-read"),
                             ("read", "gh: Not Found", "Not Found without its HTTP 404")):
        h = Hub(two, contained={sha("a"), sha("b")}, on_main={sha("a"), sha("b")}, gone={"item/a": (when, said)})
        rc, out = run(h, "merged", HEAD, BASE)
        yield (f"not gone: {what} stops red, item/b is not deleted", rc == 1 and "item/b" in h.branches
               and "GONE" not in out and "::error::branch prune: GitHub said" in out)


def main():
    got = list(cases()) + list(gone_cases()) + list(keep_cases()) + list(merge_guard_cases()) + list(review_cases()) + list(should_fix_cases())
    bad = [n for n, ok in got if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"BRANCH-PRUNE-FIXTURES cases={len(got)} ok={len(got) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
