#!/usr/bin/env python3
"""Cases for release_evidence.py, no network (a fake gh): python3 -I tools/ci/release_evidence_test.py"""
import json
import os
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import release_count as rc  # noqa: E402
import release_evidence as e  # noqa: E402

bad = []
cases = []
SHA, TREE, OTHER = "a" * 40, "b" * 40, "c" * 40


def want(name, cond):
    print(("ok   " if cond else "FAIL ") + name)
    cases.append(name)
    if not cond:
        bad.append(name)


def xml(name, tests=3, failures=0):
    return (f'<?xml version="1.0"?><testsuite name="org.rsmod.{name}" tests="{tests}" skipped="0" failures="{failures}" '
            f'errors="0" timestamp="2026-12-23T10:00:00"></testsuite>')


def log(*msgs):
    return "\n".join(f"job\tstep\t2026-12-23T11:53:09.9218555Z {m}" for m in msgs)


BOOT_LOG = log("BOOT OK after 27s: Loaded 714 scripts", "BOOT-STATIC steps=53 ran=53 red=0",
               "BASE-EVIDENCE unit testcases=1805",
               "op_coverage: 5175 gaps in area A (types 3599, instances 28364); allow 53, baseline 5122, NEW 0; stale",
               "SHORT-RELEASE yes", "ok   fail (iv): BUILD FAILED in a fixture's text is not a signal",
               "RAIL-GATE scope=success code=true boot=success mode=short base=success full=skipped ref=refs/heads/integ/x")


def run(i, tree=TREE, status="completed", conclusion="success", at="2026-12-23T10:00:00Z"):
    return {"id": i, "status": status, "conclusion": conclusion, "created_at": at, "head_sha": "x", "tree": tree, "attempt": 1}


def trun():
    """The ticket-checks run: dispatched on exactly R (12-23 review)."""
    return dict(run(4), head_sha=SHA, event="workflow_dispatch")


class Fake:
    def __init__(self, runs=None, artifacts=None, files=None, logs=None, jobs=None, fail=(), tree=TREE, changed=None,
                 annotations=None):
        self.ann = annotations or {}
        self.changed = ["content/quests/src/main/kotlin/A.kt"] if changed is None else changed
        self.runs_, self.arts, self.afiles = runs or {}, artifacts or {}, files or {}
        self.logs, self.jobs_, self.fail, self.tree_ = logs or {}, jobs or {}, set(fail), tree
        self.calls = []

    def _f(self, what):
        self.calls.append(what)
        if what in self.fail:
            raise e.GhError(what)

    def tree(self, sha):
        self._f("tree")
        return self.tree_

    def files(self, sha):
        self._f("files")
        return list(self.changed)

    def blobs(self, sha, paths):
        self._f("blobs")
        return {p: {"main": "1" * 40, "release": "1" * 40} for p in paths}

    def pr_heads(self, sha):
        self._f("pr_heads")
        return ["item/x"]

    def runs(self, wf):
        self._f("runs " + wf)
        return list(self.runs_.get(wf, []))

    def run(self, i):
        self._f(f"run {i}")
        for rs in self.runs_.values():
            for r in rs:
                if r["id"] == i:
                    return r
        raise e.GhError("no run")

    def jobs(self, i):
        self._f(f"jobs {i}")
        return self.jobs_.get(i, [])

    def log(self, i):
        self._f(f"log {i}")
        if i not in self.logs:
            raise e.GhError("no log")
        return self.logs[i]

    # 3.4 twins reader: job boot's steps, the head commit, boot_checks.txt at a commit, the twins on GitHub
    raw = {}  # run -> raw jobs (with steps); a run not here has the plain jobs, no steps
    commits, files_at, api_, job_logs = {}, {}, {}, {}

    def raw_jobs(self, i):
        self._f(f"raw_jobs {i}")
        return self.raw.get(i, [dict(j, steps=[]) for j in self.jobs_.get(i, [])])

    def commit(self, sha):
        self._f(f"commit {sha}")
        if sha not in self.commits:
            raise e.GhError("no commit")
        return self.commits[sha]

    def file_at(self, sha, path):
        self._f(f"file_at {sha} {path}")
        if (sha, path) not in self.files_at:
            raise e.GhError("404")
        return self.files_at[(sha, path)]

    def api(self, path):
        self._f(f"api {path}")
        if path not in self.api_:
            raise e.GhError("404")
        return self.api_[path]

    def job_log(self, j):
        self._f(f"job_log {j}")
        if j not in self.job_logs:
            raise e.GhError("no log")
        return self.job_logs[j]

    def annotations(self, i):
        self._f(f"annotations {i}")
        return list(self.ann.get(i, []))

    def artifacts(self, i):
        self._f(f"artifacts {i}")
        return self.arts.get(i, [])

    def download(self, i, name, dest):
        self._f(f"download {i} {name}")
        os.makedirs(dest, exist_ok=True)
        for fname, text in self.afiles.get((i, name), {}).items():
            with open(os.path.join(dest, fname), "w", encoding="utf-8") as f:
                f.write(text)
        return True


def good(**over):
    kw = dict(
        runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [run(2)], "batch-boot.yml": [run(3)],
              "ticket-checks.yml": [trun()]},
        artifacts={1: [f"focused-xml-{SHA}-1"], 4: [f"ticket-checks-{SHA}-1"]},
        files={(1, f"focused-xml-{SHA}-1"): {"TEST-a.xml": xml("ATest"), "TEST-b.xml": xml("BTest")},
               (4, f"ticket-checks-{SHA}-1"): {
                   "op_new.json": json.dumps({"check": "op_new", "ok": True, "sha": SHA, "line": "none", "run": 4, "attempt": 1}),
                   "content_steps.json": json.dumps({"check": "content_steps", "ok": True, "sha": SHA, "line": "ok", "run": 4, "attempt": 1})}},
        logs={3: BOOT_LOG, 1: log("# Gradle gives --tests only to the task before it",
                                  "install :content:quests:integration --tests *ATest --tests *BTest")},
        jobs={2: [{"name": "strict (0)", "conclusion": "success"}, {"name": "strict (1)", "conclusion": "success"},
                  {"name": "report", "conclusion": "success"}]})
    kw.update(over)
    return Fake(**kw)


SEL = ":content:quests:integration --tests *ATest --tests *BTest\n"


def go(fake, sel=SEL, **kw):
    with tempfile.TemporaryDirectory() as d:
        ev = e.collect(fake, SHA, d, sel, short=True, limits={"min_units": 1805, "boot_max_s": 120}, **kw)
    return ev, rc.count(ev)


ev, (ok, line, probs) = go(good())
want("pass: a good release's evidence counts ok in release_count", ok and ev["collect_problems"] == [])
want("pass: strict keeps only its strict jobs", [j["name"] for j in ev["strict"][0]["jobs"]] == ["strict (0)", "strict (1)"])
want("signals: a fixture line that mentions a signal is not one", not any(x.startswith("ok ") for x in ev["boot"]["lines"]))

# ---- matching by tree, never by branch name ---------------------------------------------------------
f = good(runs={"focused-integ.yml": [run(1), run(9, tree=OTHER, at="2026-12-23T11:00:00Z")],
               "strict-quests.yml": [run(2)], "batch-boot.yml": [run(3)], "ticket-checks.yml": [trun()]})
ev, (ok, _, _) = go(f)
want("tree: a newer run on another tree is not counted", ok and ev["runs"]["focused"] == 1)

# ---- the newest decides ------------------------------------------------------------------------------
f = good(runs={"focused-integ.yml": [run(1), run(8, conclusion="failure", at="2026-12-23T11:00:00Z")],
               "strict-quests.yml": [run(2)], "batch-boot.yml": [run(3)], "ticket-checks.yml": [trun()]})
ev, (ok, _, probs) = go(f)
want("must fail: a newer red focused run is never passed over", not ok and ev["runs"]["focused"] == 8
     and any("conclusion failure" in p for p in probs))
f = good(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [run(2)],
               "batch-boot.yml": [run(3), run(7, status="in_progress", conclusion=None, at="2026-12-23T12:00:00Z")],
               "ticket-checks.yml": [trun()]})
ev, (ok, _, probs) = go(f)
want("must fail: a newer unfinished Batch boot is the one counted", not ok and ev["runs"]["boot"] == 7
     and any("has not finished" in p for p in probs))

# ---- everything it can't find is a problem row ------------------------------------------------------
def must_fail(name, fake, needle, sel=SEL, **kw):
    ev, (ok, _, probs) = go(fake, sel, **kw)
    want(f"must fail: {name}", not ok and any(needle in p for p in ev["collect_problems"]))


must_fail("no focused run on the tree", good(runs={"focused-integ.yml": [], "strict-quests.yml": [run(2)],
                                                   "batch-boot.yml": [run(3)], "ticket-checks.yml": [trun()]}),
          "no focused run on the release's tree")
# strict and ticket-checks: whether they are needed is the count's call (the form), so their absence is a count row there
ev, (ok, _, probs) = go(good(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [],
                                   "batch-boot.yml": [run(3)], "ticket-checks.yml": [trun()]}))
want("must fail: no strict run on the tree, for a release that changed quests (the count's row)",
     not ok and "strict: no run" in probs and ev["collect_problems"] == [])
ev, (ok, _, probs) = go(good(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [run(2)],
                                   "batch-boot.yml": [run(3)], "ticket-checks.yml": []}))
want("must fail: no ticket-checks run, for a release whose tools are main's (the count's row)",
     not ok and any("no op_new record from a ticket-checks run" in p for p in probs))
must_fail("the changed files can't be read", good(fail={"files"}), "changed files can't be read")
must_fail("no JUnit artifact (expired or never uploaded)", good(artifacts={1: [], 4: [f"ticket-checks-{SHA}-1"]}),
          "no JUnit artifact")
must_fail("a failed download", good(fail={f"download 1 focused-xml-{SHA}-1"}), "download focused-xml-")
must_fail("an artifact with no suite", good(files={(1, f"focused-xml-{SHA}-1"): {},
                                                    (4, f"ticket-checks-{SHA}-1"): {}}), "holds no JUnit suite")
must_fail("a boot log that can't be read", good(logs={}), "boot 3: no log")
must_fail("a failed run list", good(fail={"runs strict-quests.yml"}), "the strict runs can't be listed")
must_fail("the tree can't be read", good(fail={"tree"}), "can't be read")
must_fail("no selection", good(), "no selection given", sel=None)
must_fail("a whole module whose classes can't be read", good(), "whole module", sel=":content:quests:integration\n")
must_fail("a ticket artifact with no record", good(files={(1, f"focused-xml-{SHA}-1"): {"TEST-a.xml": xml("ATest")},
                                                          (4, f"ticket-checks-{SHA}-1"): {}}), "holds no record")

# ---- a reused early boot ----------------------------------------------------------------------------
reuse_log = log("REUSED-BOOT run=5",
                "RAIL-GATE scope=success code=true boot=skipped mode=short base=skipped full=skipped ref=refs/heads/integ/x",
                "SHORT-RELEASE yes")
early_log = log("BOOT OK after 20s: Loaded 714 scripts", "BOOT-STATIC steps=53 ran=53 red=0",
                "BASE-EVIDENCE unit testcases=1805", "op_coverage: 1 gaps in area A; baseline 1, NEW 0; stale")
f = good(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [run(2)], "batch-boot.yml": [run(3), run(5, at="2026-12-23T09:00:00Z")],
               "ticket-checks.yml": [trun()]}, logs={3: reuse_log, 5: early_log})
ev, (ok, line, _) = go(f)
want("reuse: the reused early run's boot lines count", ok and ev["boot"]["reused"] == 5 and "boot=20s" in line)
f = good(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [run(2)],
               "batch-boot.yml": [run(3), run(5, tree=OTHER, at="2026-12-23T09:00:00Z")], "ticket-checks.yml": [trun()]},
         logs={3: reuse_log, 5: early_log})
must_fail("a reused early run on another tree", f, "is on tree")

# ---- 3.2 (a) 12-24: check-run annotations (the API, never the log) ---------------------------------------
ERR = {"job": "boot", "level": "failure", "message": "Process completed with exit code 1."}
must_fail("(a) the annotations API fails for the boot run", good(fail={"annotations 3"}), "boot 3: annotations")
must_fail("(a) the annotations API fails for the focused run", good(fail={"annotations 1"}), "focused 1: annotations")
ev, (ok, _, probs) = go(good(annotations={2: [dict(ERR, job="strict (1)")]}))
want("must fail (a): an error annotation on the green strict run reaches the count",
     not ok and any("strict 2: 1 error annotation(s)" in p for p in probs))
f = good(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [run(2)], "batch-boot.yml": [run(3), run(5, at="2026-12-23T09:00:00Z")],
               "ticket-checks.yml": [trun()]}, logs={3: reuse_log, 5: early_log}, annotations={5: [ERR]})
ev, (ok, _, probs) = go(f)
want("must fail (a): an error annotation on the reused early run counts for the release's boot",
     not ok and any("boot 3: 1 error annotation(s)" in p for p in probs))
ev, (ok, _, _) = go(good(logs={3: BOOT_LOG + "\n" + log('echo "::error::the shard failed"'), 1: good().logs[1]}))
want("pass (a): echoed script text containing ::error:: is not an annotation", ok)

# ---- selection ----------------------------------------------------------------------------------------
ev, _ = go(good(), sel=None, from_focused=True)
want("selection from the focused run: its own filter, and it says so",
     ev["selection"] == ["ATest", "BTest"] and "stand-in" in ev["selection_source"])
sel, probs = e.selection_from_file(":m:integration\n:q:integration --tests *X --tests org.a.Y\n", lambda t: ["Z1Test", "Z2Test"])
want("selection file: whole modules expanded, patterns read", sel == ["X", "Y", "Z1Test", "Z2Test"] and probs == [])

# ---- short from the release run's own boot log (the release-count check) ----------------------------------
def from_boot(fake):
    with tempfile.TemporaryDirectory() as d:
        return e.collect(fake, SHA, d, SEL, short="boot", limits={"min_units": 1805, "boot_max_s": 120})


ev = from_boot(good())
want("short from boot: SHORT-RELEASE yes in the release run's log makes it short", ev["short"] is True
     and ev["collect_problems"] == [])
ev = from_boot(good(logs={3: BOOT_LOG.replace("SHORT-RELEASE yes", "SHORT-RELEASE no"), 1: log("x")}))
want("short from boot: SHORT-RELEASE no is not short", ev["short"] is False)
ev = from_boot(good(logs={3: BOOT_LOG.replace("SHORT-RELEASE yes", "nothing"), 1: log("x")}))
want("must fail: short from boot with no SHORT-RELEASE line is a problem, never short", ev["short"] is False
     and any("no SHORT-RELEASE line" in p for p in ev["collect_problems"]))
ev = from_boot(good(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [run(2)],
                          "batch-boot.yml": [run(3), run(5, at="2026-12-23T09:00:00Z")], "ticket-checks.yml": [trun()]},
                    logs={3: log("REUSED-BOOT run=5", "SHORT-RELEASE no"), 5: early_log + "\n" + log("SHORT-RELEASE yes")}))
want("must fail: a reused early run's SHORT-RELEASE line never decides the release's plan", ev["short"] is False)

# ---- a tooling release in full mode (12-23: the tooling-one dry run) ------------------------------------------
FULL_LOG = log("BOOT OK after 27s: Loaded 714 scripts", "BOOT-STATIC steps=57 ran=57 red=0", "BASE-EVIDENCE unit testcases=1805",
               "op_coverage: 5175 gaps in area A; allow 53, baseline 5122, NEW 0; stale",
               "RAN-ONCE parts=6 classes=2 in the source=2 problems=0",
               "RAIL-GATE scope=success code=true boot=success mode=full base=success full=skipped integ=success reuse= "
               "reused=success ref=refs/heads/integ/x")
INTEG_JOBS = ([{"name": f"integ / shard ({k})", "conclusion": "success"} for k in range(1, 7)]
              + [{"name": "integ / report", "conclusion": "success"}, {"name": "integ / base", "conclusion": "skipped"},
                 {"name": "boot", "conclusion": "success"}])
LAPTOP = json.dumps({"sha": SHA, "ok": True, "checks": {"op_new": "ok no new menu option", "content_steps": "ok 44 steps green",
                                                        "part_tests": "ok none"}})


def tooling_fake(**over):
    kw = dict(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [], "batch-boot.yml": [run(3)],
                    "ticket-checks.yml": []},
              artifacts={1: [f"focused-xml-{SHA}-1"], 3: [f"junit-xml-{SHA}-3"]},
              files={(1, f"focused-xml-{SHA}-1"): {"TEST-a.xml": xml("ATest"), "TEST-b.xml": xml("BTest")},
                     (3, f"junit-xml-{SHA}-3"): {"TEST-a.xml": xml("ATest"), "TEST-c.xml": xml("CTest")}},
              logs={3: FULL_LOG, 1: log("x")}, jobs={3: INTEG_JOBS},
              changed=["tools/ci/op_new.py", ".github/workflows/batch-boot.yml"])
    kw.update(over)
    return Fake(**kw)


def go_full(fake, laptop=LAPTOP):
    with tempfile.TemporaryDirectory() as d:
        ev = e.collect(fake, SHA, d, SEL, short="boot", limits={"min_units": 1805, "boot_max_s": 120}, laptop_ticket=laptop)
    return ev, rc.count_all(ev)


ev, (ok, line, probs, said) = go_full(tooling_fake())
want("tooling, full: green from the whole suite's jobs and JUnit and the laptop record; strict not needed",
     ok and ev["collect_problems"] == [] and "integ_tests=6" in line and ev["integ"]["jobs"][0]["name"] == "integ / shard (1)"
     and any(x.startswith("NOT NEEDED strict, because a tooling-only") for x in said))
want("laptop record: only op_new and content_steps become ticket rows, marked laptop",
     sorted((r["check"], r["source"], r["ok"]) for r in ev["ticket"]) == [("content_steps", "laptop", True),
                                                                          ("op_new", "laptop", True)])
ev, (ok, _, probs, _) = go_full(tooling_fake(), laptop=None)
want("must fail: tooling with no laptop record", not ok and any("from the laptop ticket" in p for p in probs))
ev, (ok, _, probs, _) = go_full(tooling_fake(), laptop=json.dumps({"sha": SHA, "ok": False, "checks": {
    "op_new": "ok fine", "content_steps": "ok fine"}}))
want("must fail: a BLOCKED laptop ticket never counts, even with its rows ok", not ok and any("BLOCKED" in p for p in probs))
ev, (ok, _, probs, _) = go_full(tooling_fake(artifacts={1: [f"focused-xml-{SHA}-1"]}))
want("must fail: the whole suite ran, but no junit-xml artifact",
     not ok and any("no junit-xml-* artifact" in p for p in ev["collect_problems"]))
ev, (ok, _, probs, _) = go_full(tooling_fake(jobs={3: [j for j in INTEG_JOBS if j["name"] != "integ / shard (4)"]}))
want("must fail: one shard missing from the run's jobs", not ok and "integ: integ / shard (4) missing" in probs)
ev, (ok, _, probs, _) = go_full(tooling_fake(files={
    (1, f"focused-xml-{SHA}-1"): {"TEST-a.xml": xml("ATest"), "TEST-b.xml": xml("BTest")},
    (3, f"junit-xml-{SHA}-3"): {"TEST-a.xml": xml("ATest"), "TEST-a2.xml": xml("ATest"), "TEST-c.xml": xml("CTest")}}))
want("must fail: a class twice in the whole suite's JUnit", not ok and any("counted twice: ['ATest']" in p for p in probs))
fk = good(jobs={3: [{"name": "integ / shard (1)", "conclusion": "skipped"}]})
with tempfile.TemporaryDirectory() as d:
    ev = e.collect(fk, SHA, d, SEL)
want("a short run's skipped integ jobs download nothing", "artifacts 3" not in fk.calls and
     ev["integ"]["suites"] == [] and not any("junit-xml" in p for p in ev["collect_problems"]))
ev, _ = go_full(tooling_fake(logs={3: FULL_LOG + "\n" + log("SHORT-RELEASE yes"), 1: log("x")}))
want("must fail: SHORT-RELEASE yes in a run whose rail-gate plan is mode=full",
     any("but the rail-gate's plan is mode=full" in p for p in ev["collect_problems"]))

main_run = dict(run(6, at="2026-12-23T15:00:00Z"), branch="main")
ev, (ok, line, _, _) = go_full(tooling_fake(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [],
                                                  "batch-boot.yml": [run(3), main_run], "ticket-checks.yml": []}))
want("main's own push run after the merge (same tree, newer) never stands in for the release run",
     ok and ev["runs"]["boot"] == 3 and "integ_tests=6" in line)

# 12-23 review: the changed files from the release checkout (merge-base with main ... R), whatever R's shape; no cap.
import subprocess  # noqa: E402

with tempfile.TemporaryDirectory() as d:
    def g(*a):
        return subprocess.run(["git", "-C", d, *a], capture_output=True, text=True, check=True).stdout.strip()
    g("init", "-q", "-b", "main")
    g("config", "user.email", "t@t")
    g("config", "user.name", "t")
    for name, body in (("base.txt", "b"),):
        open(os.path.join(d, name), "w").write(body)
    g("add", ".")
    g("commit", "-q", "-m", "base")
    g("switch", "-q", "-c", "side")
    open(os.path.join(d, "side.txt"), "w").write("s")
    g("add", ".")
    g("commit", "-q", "-m", "side")
    g("switch", "-q", "-c", "pr", "main")
    open(os.path.join(d, "pr.txt"), "w").write("p")
    g("add", ".")
    g("commit", "-q", "-m", "pr")
    g("merge", "-q", "--no-ff", "-m", "m", "side")  # a PR head that is not main + one merge: its first parent is pr's own
    g("update-ref", "refs/remotes/origin/main", "main")
    head = g("rev-parse", "HEAD")
    got = sorted(e.Gh(root=d).files(head))
want("files: from the checkout, merge-base(origin/main)..R, both sides of an inner merge (not first-parent...R)",
     got == ["pr.txt", "side.txt"])


class Cmp(e.Gh):
    def __init__(self, n):
        super().__init__()
        self.n = n

    def api(self, path):
        assert path.endswith(f"compare/main...{SHA}"), path
        return {"files": [{"filename": f"f{i}"} for i in range(self.n)]}


want("files without a checkout: GitHub's compare of main...R", len(Cmp(299).files(SHA)) == 299)
try:
    Cmp(300).files(SHA)
    cut = False
except e.GhError:
    cut = True
want("files without a checkout (must-fail): 300 listed may be cut, so it is red, never a short list", cut)


class CmpRename(Cmp):
    def api(self, path):
        return {"files": [{"filename": "tools/rail/perf-time.sh", "previous_filename": "tools/ci/op_new.py",
                           "status": "renamed"}] + [{"filename": f"f{i}"} for i in range(self.n)]}


got = CmpRename(298).files(SHA)
want("files without a checkout: a rename gives both names (as git diff --no-renames), so a gate file renamed onto a "
     "tools path is still seen", got[:2] == ["tools/rail/perf-time.sh", "tools/ci/op_new.py"] or
     got[:2] == ["tools/ci/op_new.py", "tools/rail/perf-time.sh"])
want("files without a checkout: the 300 cut counts GitHub's entries, not the two names of a rename", len(got) == 300)

# 3.2 review S4: the collector keeps every REUSED-* and REUSE-TWIN line, so the count's "no reuse evidence" guard can fire
_kept = e.signal_lines(log(f"REUSED-STATIC run=1 job=2 sha={SHA} tree={TREE} source=focused-integ.yml:static",
                           f"REUSED-BOOTSTATIC run=1 job=3 sha={SHA} tree={TREE} source=focused-integ.yml:boot-static",
                           f"REUSED-UNIT run=4 job=5 sha={SHA} tree={TREE} source=core-ci.yml:build",
                           "REUSE-TWIN UNIT none: no twin", "REUSED-BOOT run=6"))
want("signals (S4): REUSED-STATIC, -BOOTSTATIC, -UNIT, REUSE-TWIN and REUSED-BOOT lines are all kept",
     [x.split(" ", 1)[0] for x in _kept] == ["REUSED-STATIC", "REUSED-BOOTSTATIC", "REUSED-UNIT", "REUSE-TWIN", "REUSED-BOOT"])

# ---- A1 (12-24): the newest attempt's artifact only, the trace fields carried, the blobs and the pull request read ----
def rec(attempt, line, **more):
    return json.dumps(dict({"check": "op_new", "ok": True, "sha": SHA, "line": line, "run": 4, "attempt": attempt}, **more))


two = good(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [run(2)], "batch-boot.yml": [run(3)],
                 "ticket-checks.yml": [dict(trun(), attempt=2, branch="item/x", tree=TREE)]},
           artifacts={1: [f"focused-xml-{SHA}-1"], 4: [f"ticket-checks-{SHA}-2", f"ticket-checks-{SHA}-1"]})
two.afiles[(4, f"ticket-checks-{SHA}-1")] = {"op_new.json": rec(1, "old attempt")}
two.afiles[(4, f"ticket-checks-{SHA}-2")] = {"op_new.json": rec(2, "newest", trace="whole", outside=[], closure=["c"],
                                                               checkers={"p": "b"}, workflow_ref="w", event="workflow_dispatch",
                                                               tree=TREE)}
ev, _ = go(two)
t = [r for r in ev["ticket"] if r["check"] == "op_new"]
want("A1: only the run's newest attempt's artifact is read (attempt 2 listed first or last, never attempt 1)",
     [r["line"] for r in t] == ["newest"] and f"download 4 ticket-checks-{SHA}-1" not in two.calls)
want("A1: a record carries its trace, closure, checkers, workflow ref, event, tree and the run's branch and tree",
     t[0]["trace"] == "whole" and t[0]["outside"] == [] and t[0]["closure"] == ["c"] and t[0]["checkers"] == {"p": "b"}
     and t[0]["workflow_ref"] == "w" and t[0]["event"] == "workflow_dispatch" and t[0]["tree"] == TREE
     and t[0]["run_branch"] == "item/x" and t[0]["run_tree"] == TREE and t[0]["attempt"] == 2 and t[0]["rec_attempt"] == 2)
want("A1: the trusted files' blobs and the release's pull request heads are collected",
     isinstance(ev["ticket_blobs"], dict) and set(ev["ticket_blobs"]) == set(e.TICKET_TRUSTED) and ev["pr_heads"] == ["item/x"])
old_only = good(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [run(2)], "batch-boot.yml": [run(3)],
                      "ticket-checks.yml": [dict(trun(), attempt=2)]})
ev, _ = go(old_only)
want("A1 must-fail: the newest attempt left no artifact (only attempt 1's): no record read, a collect problem",
     not [r for r in ev["ticket"] if r.get("source") == "ci"]
     and any(f"no ticket-checks-{SHA}-2 artifact" in x for x in ev["collect_problems"]))
unread = good(fail={"blobs", "pr_heads"})
ev, _ = go(unread)
want("A1 must-fail: blobs or pull requests unread are None (release_count then takes no CI source), and said",
     ev["ticket_blobs"] is None and ev["pr_heads"] is None and any("blobs" in x for x in ev["collect_problems"]))

with tempfile.TemporaryDirectory() as d:
    def g(*a):
        return subprocess.run(["git", "-C", d, *a], capture_output=True, text=True, check=True).stdout.strip()
    g("init", "-q")
    os.makedirs(os.path.join(d, "tools", "ci"))
    for n, txt in (("tools/ci/a.py", "main\n"), ("tools/ci/b.py", "same\n")):
        open(os.path.join(d, n), "w", encoding="utf-8", newline="\n").write(txt)
    g("add", ".")
    g("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "m")
    g("update-ref", "refs/remotes/origin/main", "HEAD")
    open(os.path.join(d, "tools/ci/a.py"), "w", encoding="utf-8", newline="\n").write("release\n")
    open(os.path.join(d, "tools/ci/c.py"), "w", encoding="utf-8", newline="\n").write("new\n")
    g("add", ".")
    g("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "r")
    got = e.Gh(root=d).blobs(g("rev-parse", "HEAD"), ["tools/ci/a.py", "tools/ci/b.py", "tools/ci/c.py"])
    want("A1: Gh.blobs reads origin/main's and R's blob of each path; a file not on main is ''",
         got["tools/ci/a.py"]["main"] != got["tools/ci/a.py"]["release"] and got["tools/ci/a.py"]["main"]
         and got["tools/ci/b.py"]["main"] == got["tools/ci/b.py"]["release"] != ""
         and got["tools/ci/c.py"]["main"] == "" and got["tools/ci/c.py"]["release"])
try:
    e.Gh().blobs(SHA, ["x"])
    no_root = False
except e.GhError:
    no_root = True
want("A1 must-fail: Gh.blobs without a release checkout raises (fails closed)", no_root)


class Pulls(e.Gh):
    def api(self, path):
        mine = {"full_name": self.repo}
        return [{"state": "open", "base": {"ref": "main"}, "head": {"ref": "item/x", "sha": SHA, "repo": mine}},
                {"state": "closed", "base": {"ref": "main"}, "head": {"ref": "item/old", "sha": SHA, "repo": mine}},
                {"state": "open", "base": {"ref": "uat"}, "head": {"ref": "item/uat", "sha": SHA, "repo": mine}},
                {"state": "open", "base": {"ref": "main"}, "head": {"ref": "item/moved", "sha": "c" * 40, "repo": mine}},
                {"state": "open", "base": {"ref": "main"}, "head": {"ref": "item/fork", "sha": SHA, "repo": {"full_name": "someone/rsmod"}}},
                {"state": "open", "base": {"ref": "main"}, "head": {"ref": "item/norepo", "sha": SHA, "repo": None}}]


want("A1: pr_heads keeps only open pull requests into main whose head is exactly R", Pulls().pr_heads(SHA) == ["item/x"])
want("A1 must-fail (review 7): a fork's PR, or one whose head repo is unknown, with head R is not the release's branch",
     "item/fork" not in Pulls().pr_heads(SHA) and "item/norepo" not in Pulls().pr_heads(SHA))

# ---- 3.4 twins, writer to reader: tree_reuse.twin_lines -> job `reused`'s log -> collect -> release_count ------------
import reuse_lines as rl  # noqa: E402
import tree_reuse as tr  # noqa: E402

HEADC, MAINC = "d" * 40, "e" * 40  # the boot run's head commit and its first parent (main)
STEPS = ["Judge files", "Signals"]
FOUND = {"STATIC": ((11, 111, SHA, "focused-integ.yml", "static"), "green"),
         "BOOTSTATIC": ((11, 112, SHA, "focused-integ.yml", "boot-static"), "green"),
         "UNIT": ((13, 131, SHA, "batch-boot.yml", "base / unit"), "green")}
_lookup, _outs = tr.twin_lines(FOUND, TREE)
W_TWINS = next(o for o in _outs if o.startswith("twin_lines=")).split("=", 1)[1]
STAMP = "2026-12-24T01:00:00.1000000Z "


def reused_job(twins):
    """Job `reused`'s step as gh run view --log gives it: the echoed script (colour), the env block, the output."""
    script = "if [ -n \"$TWINS\" ]; then printf '%s\\n' \"$TWINS\" | tr '|' '\\n'; fi"
    rows = [f"##[group]Run {script}", f"\x1b[36;1m{script}\x1b[0m", "env:", f"  TWINS: {twins}", "##[endgroup]"]
    rows += [x for x in twins.split("|") if x]
    return "\n".join(f"reused\tWhich run booted this commit\t{STAMP}{x}" for x in rows)


def twin_side(ran=STEPS, units=4810):
    run_ = {"status": "completed", "conclusion": "success", "head_sha": SHA, "head_commit": {"tree_id": TREE}, "event": "push"}
    job = {"status": "completed", "conclusion": "success"}
    api = {f"repos/{e.REPO}/actions/runs/11": dict(run_, path=".github/workflows/focused-integ.yml"),
           f"repos/{e.REPO}/actions/runs/13": dict(run_, path=".github/workflows/batch-boot.yml"),
           f"repos/{e.REPO}/actions/jobs/111": dict(job, run_id=11, name="static"),
           f"repos/{e.REPO}/actions/jobs/112": dict(job, run_id=11, name="boot-static"),
           f"repos/{e.REPO}/actions/jobs/131": dict(job, run_id=13, name="base / unit")}
    logs = {111: "static ok", 131: f"{STAMP}BASE-EVIDENCE unit testcases={units}",
            112: "\n".join([f"{STAMP}LOCAL-CHECK ok rc=0 1.0s {n}" for n in ran] + [f"{STAMP}FOCUSED-BOOT-STATIC {len(ran)}/{len(ran)} green"])}
    return api, logs


def twins_fake(twins=W_TWINS, head_list="Judge files\nSignals\n", main_list="Judge files\nSignals\n", ran=STEPS,
               boot_steps=None, message="Release R"):
    own = [x for x in BOOT_LOG.splitlines() if "BASE-EVIDENCE" not in x and "BOOT-STATIC" not in x]
    f = good(runs={"focused-integ.yml": [run(1)], "strict-quests.yml": [run(2)],
                   "batch-boot.yml": [dict(run(3), head_sha=HEADC)], "ticket-checks.yml": [trun()]},
             logs={3: "\n".join(own) + "\n" + reused_job(twins) + "\n" + "\n".join(f"scope\tLook up\t{STAMP}{x}" for x in _lookup),
                   1: log("install :content:quests:integration --tests *ATest --tests *BTest")})
    steps = [{"name": "Set up job", "conclusion": "success"}] + [{"name": n, "conclusion": "skipped"} for n in STEPS]
    f.raw = {3: [{"name": n, "conclusion": c, "status": "completed", "steps": steps if n == "boot" else []}
                 for n, c in (("scope", "success"), ("reused", "success"), ("base / static", "skipped"),
                              ("base / unit", "skipped"), ("boot", "success"))]}
    if boot_steps is not None:
        f.raw[3][-1]["steps"] = boot_steps
    f.commits = {HEADC: {"message": message, "parents": [MAINC]}}
    f.files_at = {k: v for k, v in {(HEADC, e.BOOT_CHECKS): head_list, (MAINC, e.BOOT_CHECKS): main_list}.items() if v is not None}
    f.api_, f.job_logs = twin_side(ran)
    return f


ev, (ok, line, probs) = go(twins_fake())
want("twins writer to reader: tree_reuse's three lines, printed by job `reused`, collected and counted: ok, boot-static "
     "stands on run 11, the head's and main's lists read", ok and "static=reused run 11" in line
     and sorted(ev["boot"]["reuse"]["boot"]["union"]) == STEPS and len(ev["boot"]["reuse"]["lines"]) == 3)
want("twins writer to reader: the echo and env block lines are not collected, scope's TWIN-LOOKUP lines are not either",
     all(j == "reused" and t.startswith("REUSED-") for j, t in ev["boot"]["reuse"]["lines"]))
for name, kw, said in (
        ("a step R adds that the twin never ran", dict(head_list="Judge files\nSignals\nNew step\n",
                                                        boot_steps=[{"name": n, "conclusion": "skipped"} for n in STEPS + ["New step"]]),
         "no LOCAL-CHECK ok line there: New step"),
        ("a step main lists that R dropped, never run by the twin", dict(main_list="Judge files\nSignals\nOld step\n"),
         "no LOCAL-CHECK ok line there: Old step"),
        ("R's boot_checks.txt unreadable", dict(head_list=None), "boot_checks.txt can't be read"),
        ("main's boot_checks.txt unreadable", dict(main_list=None), "can't be read (contract 2b: no twin)"),
        ("job boot ran a listed step", dict(boot_steps=[{"name": "Judge files", "conclusion": "success"},
                                                        {"name": "Signals", "conclusion": "skipped"}]),
         "boot step 'Judge files' is ['success']"),
        ("Real-Run: in the head's message", dict(message="R\n\nReal-Run: yes"), "R says Real-Run:"),
        ("job boot stood down with no REUSED-BOOTSTATIC line", dict(twins="|".join(
            x for x in W_TWINS.split("|") if not x.startswith("REUSED-BOOTSTATIC"))), "with no REUSED-BOOTSTATIC line")):
    ev, (ok, _, probs) = go(twins_fake(**kw))
    want(f"twins writer to reader (must-fail): {name}", not ok and any(said in p for p in probs))
# job boot stood its steps down and job `reused` printed nothing: the block is still built, so the reader says why
ev, (ok, _, probs) = go(twins_fake(twins=""))
want("twins (must-fail): no REUSED line at all, job boot stood down: collected and refused by the reader",
     not ok and "reuse" in ev["boot"] and any("with no REUSED-BOOTSTATIC line" in p for p in probs))
# the job name is kept: a REUSED line printed by scope (not job `reused`) is red at the count
f = twins_fake()
f.logs[3] += "\n" + f"scope\tLook up\t{STAMP}" + W_TWINS.split("|")[0]
ev, (ok, _, probs) = go(f)
want("twins (must-fail, contract 1): a REUSED line from job scope keeps its job name and is refused",
     not ok and any("a REUSED line from job 'scope'" in p for p in probs))
want("twins: a run with no reuse line and no skipped boot step carries no reuse block (the good release above)",
     "reuse" not in go(good())[0]["boot"])

# ---- 12-28 (small-game): an affected release run's own junit-affected-<sha>-<run id> ----------------------------
AFF_LOG = BOOT_LOG.replace("SHORT-RELEASE yes", "x").replace("mode=short", "mode=affected")
AFF_NAME = f"junit-affected-{SHA}-3"
AFF_SEL = ":content:quests:integration --tests *ATest --tests *BTest --tests *CTest\n"


def aff_fake(arts=(AFF_NAME,), afiles=None):
    f = good(logs={3: AFF_LOG, 1: log("x")})
    f.arts[3] = list(arts)
    for n in arts:
        f.afiles[(3, n)] = {"TEST-a.xml": xml("ATest"), "TEST-c.xml": xml("CTest")} if afiles is None else afiles
    return f


def go_aff(fake):
    with tempfile.TemporaryDirectory() as d:
        ev = e.collect(fake, SHA, d, AFF_SEL, limits={"min_units": 1805, "boot_max_s": 120})
    return ev, rc.count_all(ev)


ev, (ok, line, probs, _) = go_aff(aff_fake())
want("affected: the release run's junit-affected is collected and its classes count with focused's",
     ok and ev["collect_problems"] == [] and ev["affected"]["run"] == 3 and ev["affected"]["tree"] == TREE
     and sorted(s["name"] for s in ev["affected"]["suites"]) == ["org.rsmod.ATest", "org.rsmod.CTest"]
     and "classes=3/3" in line and "affected=2/3" in line)
ev, (ok, _, probs, _) = go_aff(aff_fake(arts=()))
want("affected must fail: the artifact is missing (expired or never uploaded)",
     not ok and any(f"mode=affected, but there is no {AFF_NAME} artifact" in p for p in ev["collect_problems"])
     and any("never ran: ['CTest']" in p for p in probs))
for other in (f"junit-affected-{'c' * 40}-3", f"junit-affected-{SHA}-9", f"base-xml-{SHA}-3"):
    ev, (ok, _, probs, _) = go_aff(aff_fake(arts=(other,)))
    want(f"affected must fail: {other[:24]}...{other[-2:]} is not this sha's and this run's artifact, never taken",
         not ok and ev["affected"]["suites"] == [] and any("there is no" in p for p in ev["collect_problems"]))
ev, (ok, _, probs, _) = go_aff(aff_fake(afiles={}))
want("affected must fail: an artifact with no suite", not ok and any("holds no JUnit suite" in p for p in ev["collect_problems"]))
fk = aff_fake()
fk.fail.add(f"download 3 {AFF_NAME}")
ev, (ok, _, probs, _) = go_aff(fk)
want("affected must fail: a failed download", not ok and any(f"download {AFF_NAME}" in p for p in ev["collect_problems"]))
fk = good()
with tempfile.TemporaryDirectory() as d:
    ev = e.collect(fk, SHA, d, SEL, short=True)
want("affected: a short run reads no junit-affected and carries no affected key (its evidence as before)",
     "affected" not in ev and "artifacts 3" not in fk.calls)
ev, _ = go_full(tooling_fake())
want("affected: a full run carries no affected key", "affected" not in ev)

print(f"RELEASE-EVIDENCE-FIXTURES cases={len(cases)} passed={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
