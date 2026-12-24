#!/usr/bin/env python3
"""Cases for release_count.py, no network: python3 -I tools/ci/release_count_test.py"""
import copy
import json
import os
import subprocess
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import release_count as rc  # noqa: E402

bad = []
cases = []
SHA, TREE = "a" * 40, "b" * 40
# The ticket-checks run each CI record came from (release_evidence adds these): dispatched, on exactly R, finished.
RUN4 = {"source": "ci", "run": 4, "attempt": 1, "rec_run": 4, "rec_attempt": 1, "run_event": "workflow_dispatch",
        "run_conclusion": "success", "run_status": "completed", "run_sha": SHA}


def want(name, cond):
    print(("ok   " if cond else "FAIL ") + name)
    cases.append(name)
    if not cond:
        bad.append(name)


def suite(name, tests=3, skipped=0, failures=0, errors=0, ts="t1"):
    return {"name": "org.rsmod." + name, "tests": tests, "skipped": skipped, "failures": failures, "errors": errors,
            "timestamp": ts}


GOOD = {
    "sha": SHA, "tree": TREE,
    "selection": ["ATest", "BTest", "StrictQuestReportTest"],
    "exceptions": {"StrictQuestReportTest": "switched off in focused runs"},
    "focused": [{"run": 1, "conclusion": "success", "tree": TREE, "suites": [suite("ATest"), suite("BTest")],
                 "annotations": [{"job": "focused (1/2)", "level": "warning", "message": "Node.js 20 actions are deprecated"}]}],
    "strict": [{"run": 2, "conclusion": "success", "tree": TREE,
                "jobs": [{"name": "strict (0)", "conclusion": "success"}, {"name": "strict (1)", "conclusion": "success"}],
                "annotations": []}],
    "boot": {"run": 3, "conclusion": "success", "tree": TREE, "annotations": [{"job": "boot", "level": "notice", "message": "x"}],
             "lines": ["BOOT OK after 27s: Loaded 714 scripts", "BOOT-STATIC steps=53 ran=53 red=0",
                       "BASE-EVIDENCE unit testcases=1805",
                       "op_coverage: 5175 gaps in area A (types 3599, instances 28364); allow 53, baseline 5122, NEW 0; stale",
                       "SHORT-RELEASE yes",
                       "RAIL-GATE scope=success code=true boot=success mode=short base=success full=skipped ref=refs/heads/integ/x"]},
    "ticket": [dict(RUN4, check="op_new", ok=True, sha=SHA, line="no new menu option"),
               dict(RUN4, check="content_steps", ok=True, sha=SHA, line="fine")],
    "short": True,
    "limits": {"min_units": 1805, "boot_max_s": 120},
    "files": ["content/quests/src/main/kotlin/org/rsmod/content/quests/x/XQuest.kt"],  # form (a): content, short
}


def with_(change):
    ev = copy.deepcopy(GOOD)
    change(ev)
    return rc.count(ev)


ok, line, probs = rc.count(copy.deepcopy(GOOD))
want("pass: a full good release counts ok", ok and probs == [])
want("pass: the verdict line names classes, tests, strict, boot, static, units",
     line.startswith("RELEASE-COUNT ok ") and "classes=2/3" in line and "tests=6" in line and "strict=2/2" in line
     and "boot=27s" in line and "static=53/53" in line and "units=1805" in line)


def must_fail(name, change, needle):
    ok, line, probs = with_(change)
    want(f"must fail: {name}", not ok and line.startswith("RELEASE-COUNT red ") and any(needle in x for x in probs))


must_fail("a selected class never ran", lambda e: e["focused"][0]["suites"].pop(), "never ran: ['BTest']")
# 12-23 review: the ticket-checks run is read as the ticket hook's from_ci reads it
must_fail("ticket: records from a probe push run, not a dispatched one",
          lambda e: [r.update(run_event="push") for r in e["ticket"]], "not a dispatched one")
must_fail("ticket: records from a run on another commit of the same tree",
          lambda e: [r.update(run_sha="c" * 40) for r in e["ticket"]], "not on R itself")
must_fail("ticket: the run has not finished", lambda e: [r.update(run_status="in_progress") for r in e["ticket"]],
          "has not finished")
must_fail("ticket: a record written by an earlier attempt",
          lambda e: e["ticket"][0].update(rec_attempt=0), "record names run 4 attempt 0, not run 4 attempt 1")
must_fail("ticket: the run ended red while its records say ok",
          lambda e: [r.update(run_conclusion="failure") for r in e["ticket"]], "which does not match its records")
must_fail("a class ran no test", lambda e: e["focused"][0]["suites"].__setitem__(1, suite("BTest", tests=2, skipped=2)),
          "ran no test: ['BTest']")
must_fail("a red class", lambda e: e["focused"][0]["suites"].__setitem__(0, suite("ATest", failures=1)), "red: ['ATest']")
must_fail("an exception never covers a red class",
          lambda e: e["focused"][0]["suites"].append(suite("StrictQuestReportTest", errors=1)), "red: ['StrictQuestReportTest']")
must_fail("an exception without a reason", lambda e: e["exceptions"].__setitem__("BTest", " "), "without a reason")
must_fail("the focused run on another tree", lambda e: e["focused"][0].__setitem__("tree", "c" * 40), "is not the release's")
must_fail("a focused run whose tree can't be read", lambda e: e["focused"][0].__setitem__("tree", None), "can't be read")
must_fail("a focused run not green", lambda e: e["focused"][0].__setitem__("conclusion", "failure"), "conclusion failure")
must_fail("no focused run", lambda e: e.__setitem__("focused", []), "focused: no run")
must_fail("an empty selection", lambda e: e.__setitem__("selection", []), "selection is empty")
must_fail("a strict job red", lambda e: e["strict"][0]["jobs"][1].__setitem__("conclusion", "failure"), "jobs not green")
must_fail("no strict run", lambda e: e.__setitem__("strict", []), "strict: no run")
must_fail("boot red", lambda e: e["boot"].__setitem__("conclusion", "failure"), "boot 3: conclusion failure")
must_fail("no BOOT OK line", lambda e: e["boot"]["lines"].pop(0), "no 'BOOT OK after' line")
must_fail("boot slower than the limit", lambda e: e["boot"]["lines"].__setitem__(0, "BOOT OK after 400s"), "more than 120s")
must_fail("a static step red", lambda e: e["boot"]["lines"].__setitem__(1, "BOOT-STATIC steps=53 ran=53 red=1"), "1 red")
must_fail("a static step not run", lambda e: e["boot"]["lines"].__setitem__(1, "BOOT-STATIC steps=53 ran=52 red=0"),
          "52 of 53 ran")
must_fail("fewer unit testcases", lambda e: e["boot"]["lines"].__setitem__(2, "BASE-EVIDENCE unit testcases=12"), "fewer than 1805")
must_fail("no op_coverage line", lambda e: e["boot"]["lines"].pop(3), "no 'op_coverage: ... NEW n' line")
must_fail("new op gaps", lambda e: e["boot"]["lines"].__setitem__(3, "op_coverage: 5177 gaps in area A; baseline 5122, NEW 2;"),
          "NEW 2, not 0")
must_fail("a release run without units", lambda e: e["boot"]["lines"].pop(2), "no 'BASE-EVIDENCE testcases=' line")
must_fail("anything the collector could not find", lambda e: e.__setitem__("collect_problems", ["no strict run on the tree"]),
          "collect: no strict run")
must_fail("short release without SHORT-RELEASE yes", lambda e: e["boot"]["lines"].__setitem__(4, "SHORT-RELEASE no"),
          "SHORT-RELEASE no")
must_fail("BUILD FAILED in the log", lambda e: e["boot"]["lines"].append("BUILD FAILED in 1m"), "BUILD FAILED")
must_fail("op_new red", lambda e: e["ticket"][0].update(ok=False, line="2 new menu option(s)"), "op_new red")
must_fail("a ticket record for another sha", lambda e: e["ticket"][1].__setitem__("sha", "d" * 40), "content_steps record is for")
must_fail("no ticket record", lambda e: e.__setitem__("ticket", []), "no op_new record")
must_fail("no release tree", lambda e: e.__setitem__("tree", ""), "tree is not given")
# 3.2 (a) 12-24: failure-level annotations, from the check-run API, on any counted run
ERR = {"job": "boot", "level": "failure", "message": "Process completed with exit code 1."}
must_fail("(a) an error annotation in the green boot run", lambda e: e["boot"]["annotations"].append(ERR),
          "boot 3: 1 error annotation(s): boot: Process completed")
must_fail("(a) an error annotation in a green focused run", lambda e: e["focused"][0]["annotations"].append(ERR),
          "focused 1: 1 error annotation(s)")
must_fail("(a) an error annotation in the strict run", lambda e: e["strict"][0]["annotations"].append(ERR),
          "strict 2: 1 error annotation(s)")
must_fail("(a) the boot run's annotations not read (API error)", lambda e: e["boot"].__setitem__("annotations", None),
          "boot 3: its annotations were not read")
must_fail("(a) a focused run without annotations at all", lambda e: e["focused"][0].pop("annotations"),
          "focused 1: its annotations were not read")
ok, _, _ = with_(lambda e: e["strict"][0]["annotations"].append(dict(ERR, level="warning")))
want("pass (a): warnings and notices don't count", ok)
WF = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".github", "workflows", "release-count.yml"),
          encoding="utf-8").read()
want("wiring (a): the count job may read check-run annotations (checks: read), else every count is red",
     "\n      checks: read" in WF.split("permissions:", 1)[1].split("steps:", 1)[0])
JOB = WF.replace("\r\n", "\n").split("\njobs:\n", 1)[1]
want("wiring (12-24): a release that holds a symbolic link is not read (main's scripts write into it), checked before"
     " any script of main runs on it, and red",
     "          git -C release ls-tree -r \"$SHA\" > release-tree.txt\n"
     "          if grep -q '^120000 ' release-tree.txt; then\n"
     "            echo \"RELEASE-COUNT-STATUS state=failure\"; post failure \"the release holds a symbolic link: not read here\"; exit 1\n"
     in JOB and -1 < JOB.find("grep -q '^120000 '") < JOB.find("affected_tests.py") < JOB.find("release_count.py")
     and -1 < JOB.find("post() {") < JOB.find("trap 'post failure") < JOB.find("ls-tree -r \"$SHA\""))
# 12-24 tested-review should-fix: the ERR trap is pinned. It is exactly this line, and between it and the ls-tree there
# are comments only (no `trap - ERR`, no `set +e`, no command of any kind), so a failed ls-tree is the trap's failure.
_lines = JOB.splitlines()
_trap = [i for i, x in enumerate(_lines) if x.strip() == "trap 'post failure \"the count did not finish: see this run\"' ERR"]
_tree = [i for i, x in enumerate(_lines) if x.strip() == "git -C release ls-tree -r \"$SHA\" > release-tree.txt"]
want("wiring (12-24 should-fix): the ERR trap is set, and only comments stand between it and the link check's ls-tree",
     len(_trap) == 1 and len(_tree) == 1 and _trap[0] < _tree[0]
     and all(x.strip().startswith("#") for x in _lines[_trap[0] + 1:_tree[0]])
     and not any(x.strip().startswith(("trap -", "trap ''", "set +e")) for x in _lines[:_tree[0]]))
# 12-24 should-fixes: the tree read is exactly $SHA's (not HEAD), and no pipe decides it (pipefail made a link pass)
want("wiring (12-24 should-fix): the link check reads $SHA's tree, never HEAD's, and through no pipe",
     "ls-tree -r HEAD" not in JOB and not any("ls-tree" in x and "|" in x for x in JOB.splitlines()))
want("wiring (12-24): the count runs on workflow_run only (no PR-event trigger: verify takes a count only from a"
     " workflow_run run)", "pull_request" not in WF.split("\njobs:", 1)[0])

ok, line, probs = with_(lambda e: (e["focused"][0]["suites"].pop(), e["boot"]["lines"].pop(0)))
want("all problems are listed, not only the first", not ok and len(probs) >= 2 and "problems=" in line)

ok, _, _ = with_(lambda e: e.__setitem__("short", False) or e["boot"]["lines"].pop(4))
want("pass: a release that is not short needs no SHORT-RELEASE line", ok)

# (E) 12-24: REUSED-* lines, judged by reuse_lines (its own fixtures and mutants pin each refusal)
HEAD = "c" * 40
UNIT_LINE = f"REUSED-UNIT run=13 job=131 sha={HEAD} tree={TREE} source=batch-boot.yml:base / unit"
STATIC_LINE = f"REUSED-BOOTSTATIC run=11 job=112 sha={HEAD} tree={TREE} source=focused-integ.yml:boot-static"
TWIN_RUN = {"status": "completed", "conclusion": "success", "head_sha": HEAD, "tree": TREE, "event": "push"}


STEPS = ["Judge files", "Signals"]  # the run head's boot_checks.txt names (3.4: BOOTSTATIC is job boot's steps)


def twin_static_log(names):
    return "\n".join([f"LOCAL-CHECK ok rc=0 1.0s {n}" for n in names] + [f"FOCUSED-BOOT-STATIC {len(names)}/{len(names)} green"])


def reused(e, lines=(UNIT_LINE, STATIC_LINE), unit_red=False, block=True, units=4810, boot="stood down",
           union=None, twin_ran=None):
    """boot: job boot's block ("stood down": every listed step skipped, None: left out); union: main's | the head's
    names (default STEPS); twin_ran: the steps the BOOTSTATIC twin's log proves (default STEPS)."""
    e["boot"]["lines"] = [x for x in e["boot"]["lines"] if not x.startswith(("BASE-EVIDENCE", "BOOT-STATIC"))] + list(lines)
    if block:
        e["boot"]["reuse"] = {
            "lines": [["reused", x] for x in lines], "tree": TREE, "real_run": False,
            "jobs": [["base / unit", "skipped"], ["boot", "success"], ["base / static", "success"]],
            "boot": None if boot is None else {
                "status": "completed", "conclusion": "success", "steps": [["Set up job", "success"]] + [[n, "skipped"] for n in STEPS],
                "listed": list(STEPS), "union": list(STEPS if union is None else union)},
            "lookup": {"13/131": {"run": dict(TWIN_RUN, path=".github/workflows/batch-boot.yml",
                                              conclusion="failure" if unit_red else "success"),
                                  "job": {"run_id": 13, "name": "base / unit", "status": "completed", "conclusion": "success"},
                                  "log": f"BASE-EVIDENCE unit testcases={units}"},
                       "11/112": {"run": dict(TWIN_RUN, path=".github/workflows/focused-integ.yml"),
                                  "job": {"run_id": 11, "name": "boot-static", "status": "completed", "conclusion": "success"},
                                  "log": twin_static_log(STEPS if twin_ran is None else twin_ran)}}}


ok, line, probs = with_(reused)
want("pass (E): units and boot-static from green twins on this tree stand in for their lines",
     ok and "static=reused run 11" in line, )
must_fail("(E) a twin's run is red now", lambda e: reused(e, unit_red=True), "reused: REUSED-UNIT: run 13 is completed/failure")
must_fail("(E) REUSED lines with no reuse evidence to judge them", lambda e: reused(e, block=False), "no reuse evidence")
must_fail("(E) the echo line", lambda e: reused(e, lines=("REUSED-UNIT run=$RUN", STATIC_LINE)), "not a REUSED line")
must_fail("(E) a refused twin gives no stand-in: the missing lines count too",
          lambda e: reused(e, unit_red=True), "no 'BASE-EVIDENCE testcases=' line")
# 3.2 review S3: the count's own unit limit holds for a twin (it stood for 1805 with any number before)
must_fail("(E) a UNIT twin with one unit test", lambda e: reused(e, units=1), "1 unit testcases, fewer than")
# 3.4 reader (contract 2, 2b): BOOTSTATIC is job boot's steps, the twin asked again for main's | the head's list
must_fail("(3.4) a BOOTSTATIC line with no job boot block", lambda e: reused(e, boot=None), "job boot and its steps are not given")
must_fail("(3.4) a step main lists that the twin never ran (union wider than the twin's log)",
          lambda e: reused(e, union=STEPS + ["Old step"]), "no LOCAL-CHECK ok line there: Old step")
must_fail("(3.4) the twin ran only part of the head's list", lambda e: reused(e, twin_ran=STEPS[:1]),
          "no LOCAL-CHECK ok line there: Signals")
must_fail("(3.4) job boot ran a listed step (it did not stand down)",
          lambda e: (reused(e), e["boot"]["reuse"]["boot"]["steps"].__setitem__(1, ["Judge files", "success"])),
          "boot step 'Judge files' is ['success']")
must_fail("(3.4) job boot stood its steps down with no REUSED-BOOTSTATIC line",
          lambda e: reused(e, lines=(UNIT_LINE,)), "job boot skipped every step of boot_checks.txt with no REUSED-BOOTSTATIC")
must_fail("(E) a REUSED-STATIC line the collector kept, with no reuse evidence (S4)",
          lambda e: e["boot"]["lines"].append(f"REUSED-STATIC run=11 job=111 sha={HEAD} tree={TREE} source=focused-integ.yml:static"),
          "no reuse evidence")


def main_run(e):
    e["short"] = False
    e["boot"]["lines"] = [x for x in e["boot"]["lines"] if not x.startswith(("BASE-EVIDENCE", "SHORT-RELEASE"))]
    e["boot"]["lines"][-1] = "RAIL-GATE scope=success code=true boot=success mode=main base=skipped full=skipped ref=refs/heads/main"


ok, line, _ = with_(main_run)
want("pass: main's own Batch boot (mode main, no base job) needs no unit line", ok and "mode=main" in line)


def split(e):
    a, b = e["focused"][0]["suites"]
    e["focused"] = [{"run": 1, "conclusion": "success", "tree": TREE, "suites": [a], "annotations": []},
                    {"run": 4, "conclusion": "success", "tree": TREE, "suites": [b], "annotations": []}]


ok, line, _ = with_(split)
want("pass: a focused run split on two machines counts as one selection", ok and "classes=2/3" in line)
ok, line, _ = with_(lambda e: e["focused"][0]["suites"].append(suite("ATest")))
want("pass: the same suite in two artifacts of one run counts once", ok and "tests=6" in line)

# ---- forms (12-23: every kind of release; NEED / NOT NEEDED printed with its reason; an unknown form is red) ----

FULL_LINE = "RAIL-GATE scope=success code=true boot=success mode=full base=success full=skipped integ=success reuse= reused=success ref=refs/heads/integ/x"
RAN_ONCE = "RAN-ONCE parts=6 classes=2 in the source=2 problems=0"


def full_mode(e):
    e["short"] = False
    e["boot"]["lines"] = [x for x in e["boot"]["lines"] if not x.startswith(("SHORT-RELEASE", "RAIL-GATE"))]
    e["boot"]["lines"] += [FULL_LINE, RAN_ONCE]
    e["integ"] = {"jobs": [{"name": f"integ / shard ({k})", "conclusion": "success"} for k in range(1, 7)]
                  + [{"name": "integ / report", "conclusion": "success"}, {"name": "integ / base", "conclusion": "skipped"}],
                  "suites": [suite("ATest", ts="s1"), suite("CTest", tests=5, ts="s2")]}


def tooling(e):
    full_mode(e)
    e["files"] = ["tools/ci/op_new.py", ".github/workflows/batch-boot.yml"]
    e["strict"] = []
    for r in e["ticket"]:
        r["source"] = "laptop"


def mixed(e):
    e["files"] = ["tools/ci/op_new.py", "content/skills/src/main/kotlin/Fishing.kt"]
    e["strict"] = []
    for r in e["ticket"]:
        r["source"] = "laptop"


def run_all(*changes):
    ev = copy.deepcopy(GOOD)
    for c in changes:
        c(ev)
    return rc.count_all(ev)


def has(said, *needles):
    return all(any(n in x for x in said) for n in needles)


ok, line, probs, said = run_all()
want("form (a) content, short: green; strict needed (quests changed), the whole suite not, with reasons",
     ok and "form=content" in line and has(said, "FORM kind=content mode=short", "NEED strict: 1 file(s) under content/quests/",
                                           "NOT NEEDED integ, because mode=short", "NEED ticket from ci"))
ok, line, probs, said = run_all(lambda e: e.update(files=["content/skills/src/main/kotlin/Fishing.kt"], strict=[]))
want("form (a) content, short, no quest file: strict NOT NEEDED with its reason, green without a strict run",
     ok and has(said, "NOT NEEDED strict, because no file under content/quests/ changed"))
ok, _, _, said = run_all(lambda e: e.update(files=["content/x/F.kt"] * 300, strict=[]))
want("must fail: 300 files or more need strict (the ticket hook's rule)",
     not ok and has(said, "NEED strict: 300 files changed"))
ok, line, probs, said = run_all(full_mode)
want("form (b) content, full: green with every shard, the report, RAN-ONCE and the JUnit",
     ok and "mode=full" in line and "integ_tests=8" in line and has(said, "NEED integ: mode=full"))
ok, line, probs, said = run_all(tooling)
want("form (c) tooling-only: green; strict NOT NEEDED (tooling), ticket from the laptop record",
     ok and "form=tooling" in line and has(said, "NOT NEEDED strict, because a tooling-only release",
                                           "NEED ticket from laptop", "NEED integ: mode=full"))
ok, line, probs, said = run_all(mixed)
want("form (d) mixed: green with a MIXED-BATCH line; ticket from the laptop record (tools changed)",
     ok and "form=mixed" in line and has(said, "MIXED-BATCH tooling=1 content=1", "NEED ticket from laptop"))
ok, _, _, said = run_all()
want("every known form prints all five kinds, none left out silently",
     sum(x.startswith(("NEED ", "NOT NEEDED ")) for x in said) == 5)


def must_fail_all(name, changes, needle):
    ok, line, probs, _ = run_all(*changes)
    want(f"must fail: {name}", not ok and line.startswith("RELEASE-COUNT red ") and any(needle in x for x in probs))


must_fail_all("full: one shard missing", (full_mode, lambda e: e["integ"]["jobs"].pop(2)), "integ / shard (3) missing")
must_fail_all("full: a shard red", (full_mode, lambda e: e["integ"]["jobs"][0].update(conclusion="failure")),
              "integ / shard (1) failure")
must_fail_all("full: a seventh shard", (full_mode, lambda e: e["integ"]["jobs"].append(
    {"name": "integ / shard (7)", "conclusion": "success"})), "shard jobs beyond 6")
must_fail_all("full: the report red", (full_mode, lambda e: e["integ"]["jobs"][6].update(conclusion="failure")),
              "integ / report failure")
must_fail_all("full: a class counted twice in the JUnit", (full_mode, lambda e: e["integ"]["suites"].append(
    suite("ATest", ts="s9"))), "counted twice: ['ATest']")
must_fail_all("full: a red class in the JUnit", (full_mode, lambda e: e["integ"]["suites"].__setitem__(
    1, suite("CTest", failures=1))), "red: ['CTest']")
must_fail_all("full: no JUnit", (full_mode, lambda e: e["integ"].__setitem__("suites", [])), "holds no suite")
must_fail_all("full: no RAN-ONCE line", (full_mode, lambda e: e["boot"]["lines"].remove(RAN_ONCE)), "no 'RAN-ONCE parts=' line")
must_fail_all("full: RAN-ONCE over 5 parts", (full_mode, lambda e: e["boot"]["lines"].__setitem__(
    -1, "RAN-ONCE parts=5 classes=2 in the source=2 problems=0")), "parts=5, not 6")
must_fail_all("full: RAN-ONCE misses a class of the source", (full_mode, lambda e: e["boot"]["lines"].__setitem__(
    -1, "RAN-ONCE parts=6 classes=1 in the source=2 problems=0")), "classes=1, the source has 2")
must_fail_all("full: no integ evidence at all", (full_mode, lambda e: e.pop("integ")), "integ / shard (1) missing")
must_fail_all("tooling: no laptop ticket record (only ticket-checks rows)",
              (tooling, lambda e: [r.update(source="ci") for r in e["ticket"]]), "no op_new record from the laptop ticket")
must_fail_all("tooling: the laptop ticket record missing", (tooling, lambda e: e.__setitem__("ticket", [])),
              "no content_steps record from the laptop ticket")
must_fail_all("content: a laptop record does not stand for ticket-checks",
              (lambda e: [r.update(source="laptop") for r in e["ticket"]],), "no op_new record from a ticket-checks run")
must_fail_all("mixed: ticket-checks rows are not trusted when tools changed",
              (mixed, lambda e: [r.update(source="ci") for r in e["ticket"]]), "from the laptop ticket")
# ---- tools-only (12-24, #396): every path a `tools` row of main's list -> the ticket rows come from ticket-checks ----
PRUNE_FILES = ["tools/ci/branch_prune.py", "tools/ci/branch_prune_test.py"]  # b353e4df8's diff


def tools_only(e):
    e["files"] = list(PRUNE_FILES)
    e["strict"] = []


ok, line, probs, said = run_all(tools_only)
want("tools-only: green with the ticket rows from the ticket-checks run on R; strict NOT NEEDED (tooling)",
     ok and "form=tooling" in line and has(said, "NEED ticket from ci: tools-only: every changed path (2) is a tools row",
                                           "NOT NEEDED strict, because a tooling-only release"))
must_fail_all("tools-only: a laptop record does not stand for the ticket-checks run",
              (tools_only, lambda e: [r.update(source="laptop") for r in e["ticket"]]), "no op_new record from a ticket-checks run")
must_fail_all("tools-only: no ticket-checks run at all (b353e4df8's first count)", (tools_only, lambda e: e.__setitem__("ticket", [])),
              "no op_new record from a ticket-checks run")
must_fail_all("tools-only: one row missing (content_steps)", (tools_only, lambda e: e["ticket"].pop(1)),
              "no content_steps record from a ticket-checks run")
must_fail_all("tools-only: the ticket-checks run red while its records say ok",
              (tools_only, lambda e: [r.update(run_conclusion="failure") for r in e["ticket"]]), "which does not match its records")
must_fail_all("tools-only: op_new red in the run", (tools_only, lambda e: e["ticket"][0].update(ok=False, line="1 new option")),
              "op_new red")
must_fail_all("tools-only: records of another sha", (tools_only, lambda e: [r.__setitem__("sha", "d" * 40) for r in e["ticket"]]),
              "record is for ddddddddd")
must_fail_all("tools-only: a run on another commit of the same tree",
              (tools_only, lambda e: [r.update(run_sha="c" * 40) for r in e["ticket"]]), "not on R itself")
must_fail_all("tools-only: a probe push run, not a dispatched one",
              (tools_only, lambda e: [r.update(run_event="push") for r in e["ticket"]]), "not a dispatched one")
must_fail_all("tools-only: the run not finished", (tools_only, lambda e: [r.update(run_status="in_progress") for r in e["ticket"]]),
              "has not finished")
# a gate (a `full` row) in the diff: main's checkers may be the thing changed, so the laptop record, even with CI green
for gate in ("tools/ci/op_new.py", "tools/ci/content_steps.py", "tools/ci/ticket_checks.py", ".github/workflows/ticket-checks.yml",
             "tools/ci/local_check.py", "tools/ci/local_check_inputs.tsv", ".github/workflows/batch-boot.yml",
             "tools/ci/tools_only.py", "tools/ci/tools_only_paths.tsv", "tools/ci/release_count.py"):
    must_fail_all(f"tools + gate {gate}: ticket-checks green still needs the laptop record",
                  (tools_only, lambda e, g=gate: e["files"].append(g)), "no op_new record from the laptop ticket")
must_fail_all("tools + a path on no row (new file): the laptop record",
              (tools_only, lambda e: e["files"].append("tools/ci/brand_new.py")), "from the laptop ticket")
must_fail_all("tools + content (mixed): the laptop record",
              (tools_only, lambda e: e["files"].append("content/x/F.kt")), "from the laptop ticket")
must_fail_all("the release adds a tools row for op_new.py to its list and changes op_new.py: main's list rules (laptop)",
              (tools_only, lambda e: e["files"].extend(["tools/ci/tools_only_paths.tsv", "tools/ci/op_new.py"])),
              "from the laptop ticket")
ok, _, _, said = run_all(tools_only, lambda e: e["files"].append("tools/ci/op_new.py"))
want("a gate in the diff says why: the full row it hit", has(said, "not tools-only: tools/ci/op_new.py: full row"))

# fails closed: the classifier errors or the list can't be read -> laptop
_real = rc.tools_only.classify
try:
    def _boom(*a, **k):
        raise RuntimeError("x")
    rc.tools_only.classify = _boom
    must_fail_all("tools-only, the classifier raises: the laptop record", (tools_only,), "from the laptop ticket")
    rc.tools_only.classify = lambda paths, **k: _real(paths, list_path=os.path.join(tempfile.gettempdir(), "no-such-list.tsv"))
    must_fail_all("tools-only, the list can't be read: the laptop record", (tools_only,), "from the laptop ticket")
finally:
    rc.tools_only.classify = _real
want("the list read is the one beside release_count.py (main's in CI), never one from the release tree or the cwd",
     os.path.dirname(os.path.abspath(rc.tools_only.LIST)) == os.path.dirname(os.path.abspath(rc.__file__)))
with tempfile.TemporaryDirectory() as d:
    # a forged list in the cwd's tools/ci that names op_new.py a tools row changes nothing
    os.makedirs(os.path.join(d, "tools", "ci"))
    open(os.path.join(d, "tools", "ci", "tools_only_paths.tsv"), "w", encoding="utf-8").write(
        "tools\ttools/ci/op_new.py\tforged\n")
    ev = copy.deepcopy(GOOD)
    tools_only(ev)
    ev["files"] = ["tools/ci/op_new.py"]
    f = os.path.join(d, "ev.json")
    json.dump(ev, open(f, "w", encoding="utf-8"))
    r = subprocess.run([sys.executable, "-I", os.path.join(os.path.dirname(os.path.abspath(__file__)), "release_count.py"), f],
                       capture_output=True, text=True, cwd=d)
    want("must fail: a forged list in the cwd does not make op_new.py tools-only (cli, laptop source, red)",
         r.returncode == 1 and "no op_new record from the laptop ticket" in r.stdout)

# ---- the real evidence of #396's release commit b353e4df8 (collected 12-24 by release_evidence.py from its runs: focused
# 51528634261, strict 51528639281, Batch boot 51532513290, ticket-checks 51534374409). PINNED: the verdict and the ticket
# source are written out here, so a change of the rule turns this red until the test says so in the same diff.
REAL = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "fixtures", "release_evidence_b353e4df8.json"),
                      encoding="utf-8"))
PINNED_REAL_LINE = ("RELEASE-COUNT ok sha=b353e4df8 classes=122/122 exceptions=1 tests=788 strict=4/4 boot=18s static=65/65 "
                    "units=1805 op_new=0 mode=short form=tooling integ_tests=None")
PINNED_REAL_TICKET = ("NEED ticket from ci: tools-only: every changed path (2) is a tools row of main's tools-only list, none "
                      "of them a ticket checker, so main's checkers are R's: the ticket-checks run on R")
want("real b353e4df8: the fixture is that release (sha, files, the four runs)",
     REAL["sha"] == "b353e4df87a80848079b42f24a4fb301e2018e0d" and sorted(REAL["files"]) == PRUNE_FILES
     and {r.get("run") for r in REAL["ticket"]} == {51534374409})
ok, line, probs, said = rc.count_all(copy.deepcopy(REAL))
want("real b353e4df8 (pinned): counts ok, form tooling, the ticket rows from ticket-checks 51534374409",
     ok and line == PINNED_REAL_LINE and PINNED_REAL_TICKET in said and not probs)
for name, change, needle in (
        ("real b353e4df8 without the ticket-checks run (its first count, 07:10Z)", lambda e: e.__setitem__("ticket", []),
         "no op_new record from a ticket-checks run"),
        ("real b353e4df8 plus a gate file (op_new.py) in the diff, CI green", lambda e: e["files"].append("tools/ci/op_new.py"),
         "no op_new record from the laptop ticket"),
        ("real b353e4df8 with its ticket-checks run red", lambda e: [r.update(run_conclusion="failure") for r in e["ticket"]],
         "which does not match its records"),
        ("real b353e4df8 with records of another sha", lambda e: [r.__setitem__("sha", "d" * 40) for r in e["ticket"]],
         "record is for ddddddddd")):
    ev = copy.deepcopy(REAL)
    change(ev)
    ok, line, probs, _ = rc.count_all(ev)
    want(f"must fail: {name}", not ok and line.startswith("RELEASE-COUNT red ") and any(needle in x for x in probs))

must_fail_all("a strict run that is there and red counts, needed or not",
              (tooling, lambda e: e.__setitem__("strict", copy.deepcopy(GOOD["strict"]))
               or e["strict"][0].update(conclusion="failure")), "strict 2: conclusion failure")
must_fail_all("a class twice in one focused run (two parts)", (lambda e: e["focused"][0]["suites"].append(
    suite("ATest", ts="t2")),), "ran twice in one run: ['ATest']")
must_fail_all("unknown form: the files can't be read", (lambda e: e.__setitem__("files", None),), "unknown form")
must_fail_all("unknown form: no file changed", (lambda e: e.__setitem__("files", []),), "changes no file")
must_fail_all("unknown form: a plan that isn't known", (lambda e: e["boot"]["lines"].__setitem__(
    5, FULL_LINE.replace("mode=full", "mode=everything")),), "mode 'everything' is not a known plan")
must_fail_all("unknown form: no RAIL-GATE line", (lambda e: e["boot"]["lines"].pop(5),), "mode None is not a known plan")

with tempfile.TemporaryDirectory() as d:
    f = os.path.join(d, "ev.json")
    json.dump(GOOD, open(f, "w", encoding="utf-8"))
    r = subprocess.run([sys.executable, "-I", os.path.join(os.path.dirname(os.path.abspath(__file__)), "release_count.py"), f],
                       capture_output=True, text=True)
    want("cli: exit 0 and one verdict line on a good release", r.returncode == 0 and r.stdout.startswith("RELEASE-COUNT ok "))
    want("cli: the NEED / NOT NEEDED lines follow the verdict line",
         "\n  NEED strict:" in r.stdout and "\n  NOT NEEDED integ, because" in r.stdout)
    ev = copy.deepcopy(GOOD)
    ev["focused"] = []
    json.dump(ev, open(f, "w", encoding="utf-8"))
    r = subprocess.run([sys.executable, "-I", os.path.join(os.path.dirname(os.path.abspath(__file__)), "release_count.py"), f],
                       capture_output=True, text=True)
    want("cli: exit 1 with every problem listed", r.returncode == 1 and "  - focused: no run" in r.stdout)

print(f"RELEASE-COUNT-FIXTURES cases={len(cases)} passed={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
