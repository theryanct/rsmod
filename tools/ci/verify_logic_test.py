#!/usr/bin/env python3
"""Fixtures for tools/ci/verify_logic.py (must-fail and must-pass), run in Batch boot.
Prints VERIFY-LOGIC-FIXTURES cases=N ok=K; exit 1 when any case decides wrongly.
Usage: python3 -I tools/ci/verify_logic_test.py
"""
import os
import sys
import tomllib
import types

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import verify_logic as vl  # noqa: E402
import verify_modes as vm  # noqa: E402
# Before verify: its import puts ~/.claude/hooks first on the path, and the hooks hold an installed gate_eval.py.
import gate_eval as ge  # noqa: E402
import early_boot as eb  # noqa: E402

# verify.py imports check_record from ~/.claude/hooks, which a runner does not have (3.2 review B1): a stub, set before
# the import so the laptop and CI run the same code. No case here calls check_record.
sys.modules["check_record"] = types.ModuleType("check_record")
import verify  # noqa: E402


CSHA = "931532000" + "1" * 31
CDESC = (f"RELEASE-COUNT ok sha={CSHA[:9]} classes=122/122 exceptions=1 tests=793 strict=12/12 boot=96s static=41/41 "
         "units=4810 op_new=0 mode=short")[:140]
CSTATUS = {"context": "release-count", "state": "success", "description": CDESC, "created_at": "2026-12-23T23:20:00Z",
           "target_url": "https://github.com/theryanct/rsmod/actions/runs/5", "creator": {"login": "github-actions[bot]"}}
CLOG = (f"RELEASE-COUNT-PR sha={CSHA} open_prs=1\n{CDESC} form=content integ_tests=None\n  FORM kind=content\n"
        "RELEASE-COUNT-STATUS state=success")
CTARGET = {"path": ".github/workflows/release-count.yml", "event": "workflow_run", "head_branch": "main",
           "status": "completed", "conclusion": "success", "log": CLOG,
           "run_started_at": "2026-12-23T23:19:30Z", "updated_at": "2026-12-23T23:20:10Z"}
CRUNS = [{"id": 1, "name": "Focused integration", "status": "completed", "updated_at": "2026-12-23T23:03:00Z"},
         {"id": 2, "name": "Batch boot", "status": "completed", "updated_at": "2026-12-23T23:19:00Z"}]


def count_case(statuses=None, state=None, desc=None, runs=None, target=False):
    s = dict(CSTATUS, **({"state": state} if state else {}), **({"description": desc} if desc else {}))
    return vl.release_count(CSHA, [s] if statuses is None else statuses, CRUNS if runs is None else runs,
                            CTARGET if target is False else target)


TWIN_UNITS = "2026-12-24T01:00:00.1Z BASE-EVIDENCE unit testcases=4810"


def reuse_run(unit_line, unit_job="skipped", twin_ok=True, message="Release R", twin_log=TWIN_UNITS, event="push"):
    """(E) 12-24: a Batch boot run whose base / unit was skipped for a core-ci twin. -> (reuse ok, jobs as rows see them).
    twin_log: the twin job's own log, which verify reads (3.2 review S1); event: the twin run's event."""
    tree, head = "a" * 40, "b" * 40
    jobs = [{"name": n, "conclusion": c, "databaseId": i} for i, (n, c) in enumerate(
        [("scope", "success"), ("reused", "success"), ("base / static", "success"), ("base / unit", unit_job),
         ("boot", "success")])]
    logs = {1: unit_line.format(tree=tree, head=head), 0: "SCOPE code=true", 131: twin_log}
    real = verify.sh

    def fake(*a, check=True):
        if a[:3] == ("gh", "run", "view"):
            return verify.json.dumps({"jobs": jobs})
        if a[0] == "git":
            return message
        path = a[2]
        if path.endswith("/logs"):
            return logs.get(int(path.rsplit("/", 2)[-2]), "")
        if path.endswith("/actions/runs/7"):
            return verify.json.dumps({"head_sha": head, "head_commit": {"tree_id": tree}})
        if path.endswith("/actions/runs/13"):
            return verify.json.dumps({"status": "completed", "conclusion": "success" if twin_ok else "failure",
                                      "path": ".github/workflows/batch-boot.yml", "head_sha": head,
                                      "head_commit": {"tree_id": tree}, "event": event})
        if path.endswith("/actions/jobs/131"):
            return verify.json.dumps({"run_id": 13, "name": "base / unit", "status": "completed", "conclusion": "success"})
        raise AssertionError(a)
    verify.sh = fake
    real_log, verify.read_log = verify.read_log, lambda repo, j: fake("gh", "api", f"repos/{repo}/actions/jobs/{j}/logs")
    try:
        r = verify.Run({"databaseId": 7, "status": "completed"})
        r._early = None
        state = r.reuse()
        return (state and state[0]), dict(r.jobs())["base / unit"]
    finally:
        verify.sh = real
        verify.read_log = real_log


UNIT_OK = "REUSED-UNIT run=13 job=131 sha={head} tree={tree} source=batch-boot.yml:base / unit"
BOOT_OK = "REUSED-BOOTSTATIC run=11 job=112 sha={head} tree={tree} source=focused-integ.yml:boot-static"


def bootstatic_log(names):
    """A focused boot-static job's own log: one LOCAL-CHECK ok line per step it ran, then its count (real shape:
    fixtures/bootstatic_ok_159203501303.txt)."""
    stamp = "2026-12-24T01:00:00.1Z "
    return "\n".join([f"{stamp}LOCAL-CHECK ok rc=0 1.2s {n}" for n in names]
                     + [f"{stamp}FOCUSED-BOOT-STATIC {len(names)}/{len(names)} green"])


def bootstatic_run(head_list="A step\nB step\n", main_list="A step\nB step\n", ran=("A step", "B step"),
                   steps=None, line=BOOT_OK):
    """3.4 reader: a Batch boot run whose job boot stood down the static steps for a focused boot-static twin.
    head_list / main_list: boot_checks.txt at R and at R^1 (git show), '' = unreadable; ran: the steps the twin's log
    proves; steps: job boot's own steps. -> (reuse ok, refs git show was asked for)."""
    tree, head = "a" * 40, "b" * 40
    steps = [("Set up job", "success"), ("A step", "skipped"), ("B step", "skipped")] if steps is None else steps
    jobs = [{"name": n, "conclusion": c, "status": "completed", "databaseId": i,
             "steps": [{"name": s, "conclusion": sc, "status": "completed"} for s, sc in (steps if n == "boot" else [])]}
            for i, (n, c) in enumerate([("scope", "success"), ("reused", "success"), ("base / static", "success"),
                                        ("base / unit", "success"), ("boot", "success")])]
    logs = {1: line.format(tree=tree, head=head), 0: "SCOPE code=true", 112: bootstatic_log(ran)}
    shown, real = [], verify.sh

    def fake(*a, check=True):
        if a[:3] == ("gh", "run", "view"):
            return verify.json.dumps({"jobs": jobs})
        if a[:2] == ("git", "show"):
            shown.append(a[2])
            return {f"{head}:{verify.rl.BOOT_CHECKS}": head_list, f"{head}^1:{verify.rl.BOOT_CHECKS}": main_list}.get(a[2], "")
        if a[0] == "git":
            return "Release R"
        path = a[2]
        if path.endswith("/logs"):
            return logs.get(int(path.rsplit("/", 2)[-2]), "")
        if path.endswith("/actions/runs/7"):
            return verify.json.dumps({"head_sha": head, "head_commit": {"tree_id": tree}})
        if path.endswith("/actions/runs/11"):
            return verify.json.dumps({"status": "completed", "conclusion": "success",
                                      "path": ".github/workflows/focused-integ.yml", "head_sha": head,
                                      "head_commit": {"tree_id": tree}, "event": "push"})
        if path.endswith("/actions/jobs/112"):
            return verify.json.dumps({"run_id": 11, "name": "boot-static", "status": "completed", "conclusion": "success"})
        raise AssertionError(a)
    verify.sh = fake
    real_log, verify.read_log = verify.read_log, lambda repo, j: fake("gh", "api", f"repos/{repo}/actions/jobs/{j}/logs")
    try:
        r = verify.Run({"databaseId": 7, "status": "completed"})
        r._early = None
        state = r.reuse()
        return (state and state[0]), sorted(shown)
    finally:
        verify.sh = real
        verify.read_log = real_log


def run_reads(delays):
    """12-23 (C): a Run whose job logs come back out of order (slow first job). -> (log, jobs, gh calls by kind)."""
    import time
    jobs = [{"name": n, "conclusion": c, "databaseId": i} for i, (n, c) in enumerate(
        [("scope", "success"), ("boot", "success"), ("full", "skipped"), ("rail-gate", "success")])]
    calls, real = [], verify.sh

    def fake(*a, check=True):
        calls.append("jobs" if a[:3] == ("gh", "run", "view") else "log")
        if a[:3] == ("gh", "run", "view"):
            return verify.json.dumps({"jobs": jobs})
        i = int(a[2].rsplit("/", 2)[-2])
        time.sleep(delays[i])
        return f"2026-12-23T00:00:0{i}.0000000Z line {i}a\nline {i}b"
    verify.sh = fake
    real_log, verify.read_log = verify.read_log, lambda repo, j: fake("gh", "api", f"repos/{repo}/actions/jobs/{j}/logs")
    try:
        r = verify.Run({"databaseId": 7, "status": "completed"})
        r._early = None
        return r.own_log(), r.own_jobs(), sorted(calls)
    finally:
        verify.sh = real
        verify.read_log = real_log

SHA = "f" * 40
FMAP = {
    "static-gates": {"paths": ["**"], "check": "ci-run", "job": "boot", "signals": ["questcheck: ", "BASELINE-RATCHET "]},
    "boot": {"paths": ["**"], "check": "ci-run", "job": "boot", "signals": ["BOOT OK after "]},
    "integration": {"paths": ["**"], "check": "ci-run", "job": "full / ", "signals": ["TEXTSHOT-EVIDENCE "]},
}
ROWS = dict(FMAP)


def raises(f):
    try:
        f()
    except RuntimeError:
        return "raises"
    return "no error"


def RR(wf, rid, status="completed", c="success", earlier=(), t=("10:00", "10:10")):
    """A round run as verify.round_row hands it to round_done (times on one day, compared as text)."""
    return {"workflow": wf, "id": rid, "status": status, "conclusion": c, "earlier": list(earlier),
            "created_at": f"2026-12-28T{t[0]}:00Z", "updated_at": f"2026-12-28T{t[1]}:00Z"}


def plan(route="normal", branch="feat/x", ci="full", local="full", rows=ROWS):
    return vl.plan_rows(rows, FMAP, route, branch, ci, local, vm.row_signals)


def keys(p):
    return sorted(p[2])


SUITE_JOBS = [("boot", "success"), ("full / shard (1)", "success"), ("full / shard (2)", "success"),
              ("full / report", "success")]
OWN = [("full / base", "skipped")]
CALLER = [("base / static", "success"), ("base / unit", "success"), ("base / verdict", "success"), ("base / ingame", "success")]
FOUND = {"TEXTSHOT-EVIDENCE ": "TEXTSHOT-EVIDENCE ok", "evidence: quests=": "evidence: quests=155"}
COUNTS = {"ATest": (3, 0), "BTest": (1, 0)}


# A short release's bundle row (scenario classes from the ticket's focused runs, 2026-12-22, #371).
TREE, OTHER = "e" * 40, "d" * 40
TICKET = {"sha": SHA, "ok": True, "focused": [5], "strict": [6]}
GREEN = {"databaseId": 5, "status": "completed", "conclusion": "success", "headSha": SHA, "tree": TREE}
TWIN = dict(GREEN, headSha="a" * 40)  # a twin commit with the same files (an item whose merge has its tree)
QC = "org.rsmod.content.bosses.ThermyFightTest"


def short(record=TICKET, runs=None, sha_tree=TREE):
    return vl.short_focused(record, SHA, sha_tree, {5: GREEN} if runs is None else runs)[0]


def bundle_counts_source(*a):
    return vl.bundle_counts_source(*a)


# 3.6 writer: the early record and the facts the gate reads for it
MAIN = "c" * 40
PR = ["content/quests/specs/x.toml"]
BLOBS = {p: "b" * 40 for p in ge.JUDGE_FILES}
EARLY_RUN = {"id": 11, "status": "completed", "conclusion": "success", "created_at": "2026-12-24T01:00:00Z", "main": MAIN,
             "short": True, "jobs": {j: "success" for j in ge.EARLY_JOBS}}
with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "gate_eval.py"), encoding="utf-8") as _f:
    GE_SRC = _f.read()


def early_rec():
    return vl.early_record(SHA, MAIN, 11, MAIN, {"sha": SHA, "ok": True, "at": 1000.0, "integ_shape": "ok", "focused": [5]},
                           dict(BLOBS), vl.EARLY_ROUTE)


def early_facts(**over):
    f = {"main": MAIN, "blobs": dict(BLOBS), "runs": [dict(EARLY_RUN)], "behind": 0,
         "ticket": {"sha": SHA, "ok": True, "at": 1000.0, "integ_shape": "ok"}, "max_age_h": 24, "now": 2000.0}
    f.update(over)
    return f


def fake_gh(runs=1, runs_total=None, arts_total=None, jobs_total=None, attempt=1, marks=(1,), fail=None):
    """GitHub for verify.early_facts_here and early_boot.runs_of: `runs` early runs of SHA (ids 11, 12, ...: 11 the newest),
    each with the early mark and rail-gate's short marks of the attempts in `marks`; rail-gate's newest attempt is
    `attempt`. *_total: a total_count above the list GitHub gave (a list cut short). fail: a path part whose read fails."""
    def api(path, *_):
        if fail and fail in path:
            raise RuntimeError("gh api failed")
        if path.endswith("/branches/main"):
            return {"commit": {"sha": MAIN}}
        if "/runs?head_sha=" in path:
            ws = [{"id": 11 + i, "head_sha": SHA, "head_branch": "early/r", "status": "completed", "conclusion": "success",
                   "created_at": f"2026-12-24T0{9 - i}:00:00Z"} for i in range(runs)]
            return {"total_count": runs_total or len(ws), "workflow_runs": ws}
        if path.endswith("/artifacts?per_page=100"):
            a = [{"name": f"early-{SHA}-{MAIN}"}] + [{"name": f"early-short-{SHA}-{MAIN}-a{m}"} for m in marks]
            return {"total_count": arts_total or len(a), "artifacts": a}
        if "/jobs?" in path:
            js = [{"name": j, "conclusion": "success", "run_attempt": attempt if j == "rail-gate" else 1}
                  for j in ge.EARLY_JOBS]
            return {"total_count": jobs_total or len(js), "jobs": js}
        if "/compare/" in path:
            return {"behind_by": 0}
        if "/contents/" in path:  # the gate's own judge-file read
            d = path.split("/contents/")[1].split("?")[0]
            return [{"type": "file", "path": p, "sha": b} for p, b in BLOBS.items() if p.startswith(d + "/")]
        raise RuntimeError("unexpected " + path)
    return api


def gate_facts(**kw):
    return ge.early_facts("o/r", SHA, api=lambda p, b: fake_gh(**kw)(p), budget=ge.Budget(), ticket=lambda s: None,
                          age=lambda: 12)


# Main's short_release.py output, as early run 51601579222 printed it (12-24), cut to one line of each kind.
SR_P = ("SHORT-RELEASE no\n"
        "  7e99f2a8b is a commit of its own on the release line, not a merge of a reviewed item\n"
        "  affected_tests.py says mode=full: the focused runs can't stand in for the release run\n"
        "  .github/workflows/batch-boot.yml: decides which tests run\n"
        "  tools/ci/verify.py: CI and its gates\n"
        "  release commit 7e99f2a8b: focused-integ.yml: no finished run on this commit or one with the same files\n"
        "  release commit 7e99f2a8b: strict-quests.yml: no finished run on this commit or one with the same files\n"
        "  the daily run on main: daily run 51543678680, 6 h ago: failure\n")
SR_NONE = ("SHORT-RELEASE no\n"
           "  release commit 7e99f2a8b: focused-integ.yml: no finished run on this commit or one with the same files\n")
SR_UNFINISHED = "SHORT-RELEASE no\n  release commit 7e99f2a8b: focused-integ.yml: run 5 on 7e99f2a8b is in_progress: not finished\n"
SR_RED = ("SHORT-RELEASE no\n  release commit 7e99f2a8b: focused-integ.yml: run 5 on 7e99f2a8b is failure, and no green run "
          "that started after it covers what it ran\n")


def sr(*reasons):
    return "SHORT-RELEASE no\n" + "".join(f"  {r}\n" for r in reasons)


UNKNOWN = sr("something main says that this does not know")
EF = {"main": "c" * 40, "pick": 11, "why": "run 11 booted this commit on this main", "early_main": "c" * 40, "count": 1,
      "short": True, "behind": 0}


def short_cli(text):
    """early_boot.main(["short-answer"]) with `text` on stdin -> (printed answer, exit code)."""
    import io  # noqa: PLC0415
    old, sys.stdin = sys.stdin, io.StringIO(text)
    try:
        out = io.StringIO()
        rc = eb.main(["short-answer"], out=out, err=io.StringIO())
        return out.getvalue().strip(), rc
    finally:
        sys.stdin = old


JOB_SETS = [[{"name": "boot", "run_attempt": 1}, {"name": "rail-gate", "run_attempt": 3}], [],
            [{"name": "rail-gate", "run_attempt": 1}, {"name": "rail-gate", "run_attempt": 2}], [{"name": "rail-gate"}],
            [{"name": "rail-gate", "run_attempt": True}], [{"name": "rail-gate", "run_attempt": "2"}]]
E_RUN = {"databaseId": 11, "conclusion": "success", "status": "completed", "event": "push", "headBranch": "early/r"}
I_RUN = {"databaseId": 12, "conclusion": "success", "status": "completed", "event": "push", "headBranch": "integ/b1"}


def suite(**over):
    kw = dict(run_id=1, event="push", conclusion="success", prefix="full / ", jobs=SUITE_JOBS, found=FOUND,
              artifact=f"junit-xml-{SHA}-1", counts=COUNTS, ev_rc=0, ev_summary=["integ-evidence: ok"])
    kw.update(over)
    return vl.suite(**kw)[0]


CASES = [
    # plan_rows: routing and row handling
    ("route: docs -> only docs-only", (plan("docs")[0], keys(plan("docs"))), ("docs", ["docs-only"])),
    ("route: integ/** -> bundle + integ jobs", plan(branch="integ/b1")[:2], ("bundle", "integ / ")),
    ("route: integ/** adds the bundle row", "bundle" in plan(branch="integ/b1")[2], True),
    ("route: integ/** keeps integration", "integration" in plan(branch="integ/b1")[2], True),
    ("route: integ/** with picked tests -> no suite, the choice recomputed", plan(branch="integ/b1", ci="affected", local="affected")[:2], ("affected", None)),
    ("route: integ/** with picked tests: test-mode and bundle rows, no integration row", [k in plan(branch="integ/b1", ci="affected")[2]
     for k in ("test-mode", "bundle", "boot", "static-gates", "integration")], [True, True, True, True, False]),
    ("route: integ/** with picked tests but none recomputed here fails", vl.dispatch("selected-tests",
     plan(branch="integ/b1", ci="affected")[2]["selected-tests"]["check"], "affected"), "none"),
    ("route: integ/** with picked tests keeps the recomputed ones", plan(branch="integ/b1", ci="affected",
     rows=dict(ROWS, **{"selected-tests": {"check": "junit", "tests": ["ATest"]}}))[2]["selected-tests"]["tests"], ["ATest"]),
    ("route: integ/** that says none or nothing needs the whole suite", [plan(branch="integ/b1", ci=c)[:2] for c in ("none", None, "full")],
     [("bundle", "integ / ")] * 3),
    ("route: a short release -> no suite, no integration row; short-release, ticket and bundle rows",
     [plan(branch="integ/b1", ci="short")[:2]] + [k in plan(branch="integ/b1", ci="short")[2] for k in ("short-release", "ticket", "bundle", "integration")],
     [("short", None), True, True, True, False]),
    ("route: short off a release gets no short rows, and its test-mode row fails (never recomputed as short)",
     ["ticket" in plan(branch="feat/x", ci="short")[2], "short-release" in plan(branch="feat/x", ci="short")[2],
      "test-mode" in plan(branch="feat/x", ci="short")[2], vl.test_mode("short", "affected")[0]], [False, False, True, False]),
    ("dispatch: the short rows have their own rule", [vl.dispatch(n, n, "short") for n in ("short-release", "ticket")], ["short-release", "ticket"]),
    # 12-28 (beside-route review 1): every release's merge reads the passed ticket; a long-run one also its own round
    ("route: every integ/ plan has the ticket row (short, affected, full, none)",
     ["ticket" in plan(branch="integ/b1", ci=c)[2] for c in ("short", "affected", "full", None)], [True] * 4),
    ("route: affected and full integ/ plans have the round row, a short one doesn't (its short-release row reads it)",
     ["round" in plan(branch="integ/b1", ci=c)[2] for c in ("affected", "full", None, "short")], [True, True, True, False]),
    ("route: no ticket or round row off integ/ (a worker, main)",
     [k in plan(branch=b)[2] for b in ("feat/x", "main") for k in ("ticket", "round")], [False] * 4),
    ("dispatch: the round row has its own rule", vl.dispatch("round", "round", "bundle"), "round"),
    ("round: focused + ticket-checks + strict green on the sha: done",
     vl.round_done("a" * 40, [RR("focused-integ.yml", 1), RR("ticket-checks.yml", 2), RR("strict-quests.yml", 3)], True)[0], True),
    ("round: no strict needed when no quest changed", vl.round_done("a" * 40, [RR("focused-integ.yml", 1),
                                                                               RR("ticket-checks.yml", 2)], False)[0], True),
    ("round (must-fail): a run still going, a missing workflow, a red one, a red attempt behind an unfinished rerun",
     [vl.round_done("a" * 40, runs, True)[0] for runs in (
         [RR("focused-integ.yml", 1, "in_progress", None), RR("ticket-checks.yml", 2), RR("strict-quests.yml", 3)],
         [RR("focused-integ.yml", 1), RR("strict-quests.yml", 3)],
         [RR("focused-integ.yml", 1), RR("ticket-checks.yml", 2), RR("strict-quests.yml", 3, c="failure")],
         [RR("focused-integ.yml", 1, "queued", None, earlier=["failure"]), RR("ticket-checks.yml", 2), RR("strict-quests.yml", 3)],
         [RR("focused-integ.yml", 1, c="cancelled", earlier=["failure"]), RR("ticket-checks.yml", 2), RR("strict-quests.yml", 3)],
         [RR("focused-integ.yml", 1, c="cancelled"), RR("ticket-checks.yml", 2), RR("strict-quests.yml", 3)],
         [])], [False] * 7),
    ("round: a red run is answered only by a green of the same workflow created after it ended",
     [vl.round_done("a" * 40, [RR("focused-integ.yml", 9, c="failure", t=("10:00", "10:20")), RR("focused-integ.yml", 1, t=g),
                               RR("ticket-checks.yml", 2), RR("strict-quests.yml", 3)], True)[0]
      for g in (("10:21", "10:40"), ("10:05", "10:40"))], [True, False]),
    ("round: a red ticket-checks is not answered by a later green focused run",
     vl.round_done("a" * 40, [RR("ticket-checks.yml", 9, c="failure", t=("10:00", "10:20")), RR("ticket-checks.yml", 2,
                   t=("09:00", "09:30")), RR("focused-integ.yml", 1, t=("11:00", "11:20"))], False)[0], False),
    ("round: a beside ticket (ok false) still fails the ticket row of a full plan",
     ["ticket" in plan(branch="integ/b1", ci="full")[2], vl.ticket({"sha": "a" * 40, "ok": False, "beside_ok": True}, "a" * 40)[0]],
     [True, False]),
    # (D) 12-23: the release-count status replaces the manager's hand count on short and affected releases
    ("route: short and affected releases get the release-count row; a full one (integ suite) and a worker don't",
     ["release-count" in plan(branch=b, ci=c)[2] for b, c in (("integ/b1", "short"), ("integ/b1", "affected"),
                                                              ("integ/b1", "full"), ("feat/x", "short"), ("main", None))]
     + [vl.dispatch("release-count", "release-count", "short")], [True, True, False, False, False, "release-count"]),
    ("release count: green, this sha, posted by release-count.yml on main, newer than every counted run",
     count_case()[0], True),
    ("release count (must-fail): missing, red, pending, another sha, no numbers, nothing counted, hand-posted (another "
     "workflow, a push event, another branch, unreadable), a counted run still going, a count older than the newest run",
     [count_case(statuses=[])[0], count_case(state="failure")[0], count_case(state="pending")[0],
      count_case(desc=CDESC.replace(CSHA[:9], "b" * 9))[0], count_case(desc="RELEASE-COUNT ok")[0],
      count_case(desc=CDESC.replace("tests=793", "tests=0"))[0],
      count_case(target=dict(CTARGET, path=".github/workflows/ci.yml"))[0], count_case(target=dict(CTARGET, event="push"))[0],
      count_case(target=dict(CTARGET, head_branch="item/x"))[0], count_case(target=None)[0],
      count_case(runs=CRUNS + [{"id": 9, "name": "Strict quests", "status": "in_progress", "updated_at": "2026-12-23T23:00:00Z"}])[0],
      count_case(runs=CRUNS + [{"id": 9, "name": "Batch boot", "status": "completed", "updated_at": "2026-12-23T23:30:00Z"}])[0]],
     [False] * 12),
    # 12-24 review prep: a status is tied to the real workflow run that counted this sha
    ("release count (must-fail): posted by a person's token with a real run's link; the linked run still going or red; "
     "its log counted another sha, never printed this verdict, or posted another state",
     [count_case(statuses=[dict(CSTATUS, creator={"login": "someone"})])[0],
      count_case(statuses=[{k: v for k, v in CSTATUS.items() if k != "creator"}])[0],
      count_case(target=dict(CTARGET, status="in_progress"))[0], count_case(target=dict(CTARGET, conclusion="failure"))[0],
      count_case(target=dict(CTARGET, log=CLOG.replace(f"sha={CSHA}", "sha=" + "b" * 40)))[0],
      count_case(target=dict(CTARGET, log=CLOG.replace(CDESC, "RELEASE-COUNT ok sha=931532000 classes=1/1")))[0],
      count_case(target=dict(CTARGET, log=CLOG.replace("state=success", "state=failure")))[0],
      count_case(target=dict(CTARGET, log=""))[0]],
     [False] * 8),
    ("release count: the newest status counts (a red one superseded by a green one passes; the reverse fails); runs of "
     "other workflows don't age it",
     [count_case(statuses=[dict(CSTATUS, state="failure", created_at="2026-12-23T23:10:00Z"), CSTATUS])[0],
      count_case(statuses=[CSTATUS, dict(CSTATUS, state="failure", created_at="2026-12-23T23:25:00Z")])[0],
      count_case(runs=CRUNS + [{"id": 9, "name": "Release count", "status": "in_progress", "updated_at": "2026-12-23T23:59:00Z"}])[0]],
     [True, False, True]),
    # B2 (3.2 review): the count is aged by its run, not by the time its poster chose
    ("release count (must-fail, B2): a replay of the green status posted after its run, over a run that ended later; a "
     "status posted before its run started; a count run without times; a run that ended after the count run started",
     [count_case(statuses=[dict(CSTATUS, created_at="2026-12-24T02:00:00Z")],
                 runs=CRUNS + [{"id": 999, "name": "Batch boot", "status": "completed", "updated_at": "2026-12-24T01:00:00Z"}])[0],
      count_case(statuses=[dict(CSTATUS, created_at="2026-12-24T02:00:00Z")])[0],
      count_case(statuses=[dict(CSTATUS, created_at="2026-12-23T23:19:00Z")])[0],
      count_case(target={k: v for k, v in CTARGET.items() if k != "run_started_at"})[0],
      count_case(target={k: v for k, v in CTARGET.items() if k != "updated_at"})[0],
      count_case(runs=CRUNS + [{"id": 9, "name": "Strict quests", "status": "completed", "updated_at": "2026-12-23T23:19:50Z"}])[0],
      count_case(runs=CRUNS + [{"id": 9, "name": "Strict quests", "status": "completed", "updated_at": None}])[0]],
     [False] * 7),
    ("release count (B2): clock slack of 5 s at each edge passes, 6 s doesn't",
     [count_case(statuses=[dict(CSTATUS, created_at=t)])[0] for t in (
         "2026-12-23T23:19:25Z", "2026-12-23T23:20:15Z", "2026-12-23T23:19:24Z", "2026-12-23T23:20:16Z")] +
     [count_case(runs=CRUNS + [{"id": 9, "name": "Batch boot", "status": "completed", "updated_at": t}])[0]
      for t in ("2026-12-23T23:19:35Z", "2026-12-23T23:19:36Z")],
     [True, True, False, False, True, False]),
    ("release count (L1): two statuses in one second: the higher id is the newer",
     [count_case(statuses=[dict(CSTATUS, id=2), dict(CSTATUS, id=3, state="failure")])[0],
      count_case(statuses=[dict(CSTATUS, id=3), dict(CSTATUS, id=2, state="failure")])[0]], [False, True]),
    # S5 (3.2 review): each rule refuses on its own, the log carrying the same description so the tie passes
    ("release count (must-fail, S5): another sha, tests=0, classes=0, a description not at the start, each with a log "
     "that carries it",
     [count_case(desc=d, target=dict(CTARGET, log=CLOG.replace(CDESC, d)))[0] for d in (
         CDESC.replace(CSHA[:9], "b" * 9, 1), CDESC.replace("tests=793", "tests=0"),
         CDESC.replace("classes=122/122", "classes=0/122"), "x " + CDESC)], [False] * 4),
    ("release count (must-fail, S5): the tie lines only at a line's start and whole: an echoed verdict, the STATUS line "
     "inside another, a 9-character PR sha",
     [count_case(target=dict(CTARGET, log=CLOG.replace(CDESC, "echo " + CDESC)))[0],
      count_case(target=dict(CTARGET, log=CLOG.replace("RELEASE-COUNT-STATUS state=success", "x RELEASE-COUNT-STATUS state=success")))[0],
      count_case(target=dict(CTARGET, log=CLOG.replace(f"sha={CSHA}", f"sha={CSHA[:9]}")))[0]], [False] * 3),
    ("release count (must-fail, S5): a newer Focused integration, Strict quests, Batch boot or Ticket checks run each "
     "ages the count", [count_case(runs=CRUNS + [{"id": 9, "name": n, "status": "completed",
                                                 "updated_at": "2026-12-23T23:19:50Z"}])[0] for n in vl.COUNTED_WORKFLOWS],
     [False] * 4),
    ("ticket: passed for exactly this sha", vl.ticket({"sha": "a" * 40, "ok": True, "focused": [1], "strict": [2]}, "a" * 40)[0], True),
    ("ticket: none, another sha's, or one that did not pass fails", [vl.ticket(r, "a" * 40)[0] for r in (
        None, {"sha": "b" * 40, "ok": True}, {"sha": "a" * 40, "ok": False, "missing": ["x"]}, {"sha": "a" * 40})], [False] * 4),
    # Ryan 12-28 (the full run beside the round): an early integ/ push may rest on a beside ticket, the merge never does.
    ("ticket: a beside ticket (ok not True, beside_ok, or ok as a string) never passes the merge's ticket row",
     [vl.ticket(r, "a" * 40)[0] for r in ({"sha": "a" * 40, "ok": False, "beside_ok": True, "focused": []},
                                          {"sha": "a" * 40, "beside_ok": True}, {"sha": "a" * 40, "ok": "true"})], [False] * 3),
    ("main: mode main, no suite", plan(branch="main")[:2], ("main", None)),
    ("main: integration dropped", "integration" in plan(branch="main")[2], False),
    ("main: static-gates + boot kept even when the diff touched nothing",
     keys(plan(branch="main", rows={})), ["boot", "static-gates"]),
    ("main: ratchet signal dropped", plan(branch="main")[2]["static-gates"]["signals"], ["questcheck: "]),
    ("main: fmap itself not mutated", FMAP["static-gates"]["signals"], ["questcheck: ", "BASELINE-RATCHET "]),
    ("worker: full keeps integration + adds test-mode and the rail rows", keys(plan()),
     ["boot", "ci-rail", "diff-requires", "integration", "ratchet-guard", "scenario-test", "static-gates", "test-mode"]),
    ("bundle: no test-mode or rail rows (constituents carry them)",
     [k for k in plan(branch="integ/b1")[2] if k in ("test-mode",) + vl.RAIL_ROWS], []),
    ("main: no test-mode or rail rows", [k for k in plan(branch="main")[2] if k in ("test-mode",) + vl.RAIL_ROWS], []),
    ("docs: no rail rows", [k for k in plan("docs")[2] if k in vl.RAIL_ROWS], []),
    ("worker: affected drops integration", "integration" in plan(ci="affected", local="affected")[2], False),
    ("worker: none drops integration", "integration" in plan(ci="none", local="none")[2], False),
    ("worker: CI mode wins over local", plan(ci="affected", local="full")[0], "affected"),
    ("worker: no CI mode -> local", plan(ci=None, local="full")[0], "full"),
    ("worker: mismatch adds failing docs-only", "docs-only" in plan("mismatch")[2], True),
    ("worker: empty adds non-empty-diff", "non-empty-diff" in plan("empty")[2], True),
    # run_gate
    ("gate: no run fails", vl.run_gate(None, None, SHA) is not None, True),
    ("gate: unfinished run fails", vl.run_gate(5, "in_progress", SHA), "batch-boot.yml run 5 still in_progress"),
    ("gate: finished run passes on", vl.run_gate(5, "completed", SHA), None),
    # dispatch
    ("dispatch: integration in full -> suite", vl.dispatch("integration", "ci-run", "full"), "suite"),
    ("dispatch: integration in bundle -> suite", vl.dispatch("integration", "ci-run", "bundle"), "suite"),
    ("dispatch: integration elsewhere -> no rule (fails)", vl.dispatch("integration", "ci-run", "affected"), "none"),
    ("dispatch: other ci-run rows", vl.dispatch("boot", "ci-run", "affected"), "ci-run"),
    ("dispatch: unknown check kind -> no rule (fails)", vl.dispatch("x", "mystery", "full"), "none"),
    ("dispatch: junit", vl.dispatch("selected-tests", "junit", "affected"), "junit"),
    ("dispatch: pass-through kinds", [vl.dispatch(k, k, "full") for k in ("test-mode", "docs-only", "non-empty-diff", "bundle") + vl.RAIL_ROWS],
     ["test-mode", "docs-only", "non-empty-diff", "bundle", "ratchet-guard", "ci-rail", "diff-requires", "scenario-test"]),
    ("dispatch: no check key -> no rule (fails)", vl.dispatch("x", None, "full"), "none"),
    ("junit src: affected + run failed -> fails", vl.junit_source("affected", SHA, 7, "failure"), ("fail", "run 7 failure")),
    # test-mode
    ("test-mode: equal passes", vl.test_mode("affected", "affected")[0], True),
    ("test-mode: differ fails", vl.test_mode("none", "affected"), (False, "CI mode none != recomputed affected")),
    ("test-mode: CI mode unknown fails", vl.test_mode(None, "full")[0], False),
    # ci-run
    ("ci-run: success + all signals", vl.ci_run(1, "push", "success", {"a": "a line"})[0], True),
    ("ci-run: missing signal fails", vl.ci_run(1, "push", "success", {"a": None})[0], False),
    ("ci-run: run failed fails", vl.ci_run(1, "push", "failure", {"a": "a line"})[0], False),
    ("ci-run: cancelled fails", vl.ci_run(1, "push", "cancelled", {})[0], False),
    # junit_source: which XML
    ("junit src: full -> suite XML", vl.junit_source("full", SHA, 7, "success"), ("suite", None)),
    ("junit src: bundle -> suite XML", vl.junit_source("bundle", SHA, 7, "success"), ("suite", None)),
    ("junit src: affected -> junit-affected-<sha>-<run>", vl.junit_source("affected", SHA, 7, "success"),
     ("artifact", f"junit-affected-{SHA}-7")),
    ("junit src: none -> fails", vl.junit_source("none", SHA, 7, "success")[0], "fail"),
    ("junit src: short -> the ticket's focused runs",
     vl.junit_source("short", SHA, 7, "success", {"sha": SHA, "ok": True, "focused": [5, "6"]}), ("focused", [5, 6])),
    ("junit src: short, no ticket -> fails", vl.junit_source("short", SHA, 7, "success")[0], "fail"),
    ("junit src: short, a ticket for another sha -> fails",
     vl.junit_source("short", SHA, 7, "success", {"sha": "b" * 40, "ok": True, "focused": [5]})[0], "fail"),
    ("junit src: short, a failed ticket -> fails",
     vl.junit_source("short", SHA, 7, "success", {"sha": SHA, "ok": False, "missing": ["x"], "focused": [5]})[0], "fail"),
    ("junit src: short, a ticket with no focused run -> fails",
     vl.junit_source("short", SHA, 7, "success", {"sha": SHA, "ok": True, "focused": []}), ("fail", f"the ticket for {SHA[:9]} names no focused run")),
    ("junit src: run failed -> fails", vl.junit_source("full", SHA, 7, "failure"), ("fail", "run 7 failure")),
    # junit
    ("junit: all ran green", vl.junit(["ATest", "BTest"], COUNTS, "n")[0], True),
    ("junit: a *Test with 0 testcases fails", vl.junit(["ATest", "CTest"], COUNTS, "n")[0], False),
    ("junit: a red class fails", vl.junit(["ATest"], {"ATest": (3, 1)}, "n")[0], False),
    ("junit: helper (non-Test) class with no cases passes", vl.junit(["ATest", "Deps"], COUNTS, "n")[0], True),
    ("junit: red helper class fails", vl.junit(["Deps"], {"Deps": (0, 1)}, "n")[0], False),
    # suite
    ("suite: green", suite(), True),
    ("suite: run not success", suite(conclusion="failure"), False),
    ("suite: no report job", suite(jobs=SUITE_JOBS[:3]), False),
    ("suite: only the report job (< 2 jobs)", suite(jobs=[("full / report", "success")]), False),
    ("suite: a shard red", suite(jobs=SUITE_JOBS[:1] + [("full / shard (1)", "failure")] + SUITE_JOBS[2:]), False),
    ("suite: jobs of another prefix do not count", suite(prefix="integ / "), False),
    ("suite: missing signal", suite(found=dict(FOUND, **{"evidence: quests=": None})), False),
    ("suite: no artifact", suite(artifact=None), False),
    ("suite: red class", suite(counts={"ATest": (3, 2)}), False),
    ("suite: integ_evidence missing files", suite(ev_rc=1), False),
    ("suite: its own base skipped, the caller's green", suite(jobs=SUITE_JOBS + OWN + CALLER), True),
    ("junit: a class whose every test is switched off did not run", vl.junit(["ATest", "BTest"], {"ATest": (3, 0), "BTest": (0, 0)}, "x")[0], False),
    ("junit: a listed one may be off when another ran, and is named", [(r[0], any("BotServerTest is switched off" in x for x in r[1]))
     for r in [vl.junit(["ATest", "BotServerTest"], {"ATest": (3, 0), "BotServerTest": (0, 0)}, "x")]], [(True, True)]),
    ("junit: a listed one alone, or red, fails", [vl.junit(c, n, "x")[0] for c, n in (
     (["BotServerTest"], {"BotServerTest": (0, 0)}), (["ATest", "BotServerTest"], {"ATest": (3, 0), "BotServerTest": (0, 1)}))],
     [False] * 2),
    ("junit (12-23): a listed one may have no result at all when another picked class ran (StrictQuestReportTest is left "
     "out of focused runs)", [vl.junit(["ATest", "BotServerTest"], {"ATest": (3, 0)}, "x")[0],
                              vl.selection_problems(["ATest", "StrictQuestReportTest"], {"ATest": (1, 0)})], [True, []]),
    ("junit (12-23): an unlisted class without a result is red; only switched-off classes, with or without a result, are red",
     [vl.selection_problems(["ATest", "BTest"], {"ATest": (1, 0)}),
      vl.selection_problems(["BotServerTest", "StrictQuestReportTest"], {}),
      vl.selection_problems(["StrictQuestReportTest"], {"StrictQuestReportTest": (0, 0)}),
      vl.selection_problems(["ATest", "StrictQuestReportTest"], {"ATest": (0, 0)})],
     [["BTest"], ["BotServerTest", "StrictQuestReportTest"], ["StrictQuestReportTest"], ["ATest", "StrictQuestReportTest"]]),
    ("reused (12-23): the early run a reused job names; none without one; a line elsewhere or a bad number names none",
     [vl.reused_from(x) for x in ([("reused", "mode=short (decided in scope)"), ("reused", "REUSED-BOOT run=51")],
                                  [("boot", "REUSED-BOOT run=51")], [("reused", "REUSED-BOOT run=5x")], [],
                                  [("reused", "  REUSED-BOOT run=7 ")])], [51, None, None, None, 7]),
    ("reused (12-23): two runs named is an error", raises(lambda: vl.reused_from([("reused", "REUSED-BOOT run=1"), ("reused", "REUSED-BOOT run=2")])),
     "raises"),
    ("reused tree (12-23 review): main's REUSED-TREE line names the release run and its sha; the script's echo line, a"
     " short sha, another job or no line name none",
     [vl.reused_tree_from(x) for x in (
         [("reused", "REUSED-TREE run=$REUSE sha=$REUSE_SHA"), ("reused", "REUSED-TREE run=51 sha=" + "a" * 40)],
         [("reused", "REUSED-TREE run=51 sha=abc")], [("boot", "REUSED-TREE run=51 sha=" + "a" * 40)], [],
         [("reused", "REUSED-BOOT run=51")])], [(51, "a" * 40), None, None, None, None]),
    ("reused tree (12-23 review): two release runs named is an error",
     raises(lambda: vl.reused_tree_from([("reused", "REUSED-TREE run=1 sha=" + "a" * 40), ("reused", "REUSED-TREE run=2 sha=" + "b" * 40)])),
     "raises"),
    ("reused (12-23): the early run's boot and base jobs and lines stand in for the skipped ones, the rest stays",
     [vl.with_reused([("scope", "success"), ("boot", "skipped"), ("base", "skipped"), ("reused", "success"), ("rail-gate", "success")],
                     [("scope", "success"), ("boot", "success"), ("base / static", "success"), ("base / unit", "failure"), ("rail-gate", "failure")]),
      vl.with_reused([("boot", "success")], None),
      vl.with_reused_log([("scope", "a"), ("reused", "b")], [("boot", "c"), ("base / unit", "d"), ("rail-gate", "e")])],
     [[("scope", "success"), ("reused", "success"), ("rail-gate", "success"), ("boot", "success"), ("base / static", "success"),
       ("base / unit", "failure")], [("boot", "success")], [("boot", "c"), ("base / unit", "d"), ("scope", "a"), ("reused", "b")]]),
    ("recomputed: a failed selector or a missing list gives no mode a run can have", [vl.recomputed(*a) for a in (
     (0, "affected", True), (0, "full", False), (1, "affected", True), (0, "affected", False), (0, None, True))],
     ["affected", "full", "unknown", "unknown", "unknown"]),
    ("suite: its own base skipped, no caller's base", suite(jobs=SUITE_JOBS + OWN), False),
    ("suite: its own base skipped, any part of the caller's missing, red or skipped", any(
        suite(jobs=SUITE_JOBS + OWN + [(n, c) for n, c in CALLER if n != part] + extra)
        for part, _ in CALLER for extra in ([], [(part, "failure")], [(part, "cancelled")], [(part, "skipped")])
        if (part, extra) != ("base / ingame", [("base / ingame", "skipped")])), False),
    ("suite: the caller left its in-game part to the six parts", suite(jobs=SUITE_JOBS + OWN + CALLER[:3] + [("base / ingame", "skipped")]), True),
    ("base with picked tests: a skipped in-game part is not green", [vl.base_ran(CALLER, ("success",)),
     vl.base_ran(CALLER[:3] + [("base / ingame", "skipped")], ("success",)), vl.base_ran(CALLER[:3], ("success",))], [True, False, False]),
    ("suite: its own base skipped, a part of the caller's listed twice", any(
        suite(jobs=SUITE_JOBS + OWN + x) for x in ([("base / unit", "failure")] + CALLER, CALLER + [("base / unit", "skipped")])), False),
    ("suite: the caller's base skipped as a whole", suite(jobs=SUITE_JOBS + OWN + [("base", "skipped")]), False),
    ("suite: a base of another prefix is no excuse", suite(jobs=SUITE_JOBS + OWN + [("integ / " + n, c) for n, c in CALLER]), False),
    ("suite: its base red", suite(jobs=SUITE_JOBS + CALLER + [("full / base / static", "failure")]), False),
    ("suite: its base cancelled", suite(jobs=SUITE_JOBS + CALLER + [("full / base", "cancelled")]), False),
    ("suite: a shard skipped", suite(jobs=SUITE_JOBS + OWN + CALLER + [("full / shard (9)", "skipped")]), False),
    ("suite: bundle prefix green", suite(prefix="integ / ", jobs=[(n.replace("full", "integ"), c) for n, c in SUITE_JOBS]), True),
    # bundle row, short release: its scenario classes come from the ticket's focused runs (the run itself has no XML)
    ("bundle counts: only a short run takes the ticket's focused runs; full, affected, bundle and unknown keep the run's XML",
     [bundle_counts_source(m) for m in ("short", "full", "affected", "bundle", "none", None)],
     ["focused", "run", "run", "run", "run", "run"]),
    ("short focused: a passed ticket and its green focused run on this sha", short(), [5]),
    ("short focused: a green focused run on a commit with the same tree", short(runs={5: TWIN}), [5]),
    ("short focused: two runs, both green", short(dict(TICKET, focused=[5, "7"]), {5: GREEN, 7: TWIN}), [5, 7]),
    ("short focused: no ticket", short(None), None),
    ("short focused: a ticket for another sha", short(dict(TICKET, sha="b" * 40)), None),
    ("short focused: a ticket that did not pass", short(dict(TICKET, ok=False, missing=["x"])), None),
    ("short focused: a ticket naming no focused run", short(dict(TICKET, focused=[])), None),
    ("short focused: the focused run is red", short(runs={5: dict(GREEN, conclusion="failure")}), None),
    ("short focused: the focused run is still running", short(runs={5: dict(GREEN, status="in_progress", conclusion=None)}), None),
    ("short focused: the focused run is on another tree", short(runs={5: dict(TWIN, tree=OTHER)}), None),
    ("short focused: the focused run's commit is not here (no tree)", short(runs={5: dict(TWIN, tree="")}), None),
    ("short focused: the focused run is not found", short(runs={}), None),
    ("short focused: one of two runs is on another tree", short(dict(TICKET, focused=[5, 7]), {5: GREEN, 7: dict(TWIN, tree=OTHER)}), None),
    ("short focused: no tree for the release commit", short(sha_tree=""), None),
    ("short focused: says why it refused", vl.short_focused(TICKET, SHA, TREE, {5: dict(TWIN, tree=OTHER)})[1][-1],
     f"focused run 5 on aaaaaaaaa: its tree ddddddddd is not {SHA[:9]}'s tree eeeeeeeee"),
    ("focused counts: one run's qualified classes", vl.merge_focused([(5, "focused-xml-x-1", {QC: (3, 0)})])[0], {QC: (3, 0)}),
    ("focused counts: two runs add up", vl.merge_focused([(5, "a", {QC: (3, 0)}), (7, "b", {QC: (2, 1)})])[0], {QC: (5, 1)}),
    ("focused counts: a run without its artifact gives none", vl.merge_focused([(5, "a", {QC: (3, 0)}), (7, None, {})])[0], None),
    ("focused counts: an artifact with no class gives none", vl.merge_focused([(5, "a", {})])[0], None),
    ("focused counts: no run gives none", vl.merge_focused([])[0], None),
    # W3 review of 40d749477: the artifact of the run's own (last) attempt, never attempt 1's of a rerun
    ("focused artifact: the run's own attempt", [vl.focused_artifact(SHA, a) for a in (1, 2, 4, "3")],
     [f"focused-xml-{SHA}-{a}" for a in (1, 2, 4, 3)]),
    ("focused artifact: no attempt, or not a number, gives none",
     [vl.focused_artifact(SHA, a) for a in (None, 0, "", "x", -1)], [None] * 5),
    ("short focused: a bad focused entry in the ticket is a gap, not a crash",
     short(dict(TICKET, focused=[5, "x"])), None),
    # (E) 12-24: verify reads the REUSED-* lines through reuse_lines (its own fixtures and mutants pin every refusal)
    ("reused: a skipped base / unit with a green core-ci twin on this tree reads as success",
     reuse_run(UNIT_OK), (True, "success")),
    ("reused (must-fail): the echo line, a red twin, Real-Run: in R's message, no line at all: refused, the job stays "
     "skipped; a line while base / unit ran: refused",
     [reuse_run("REUSED-UNIT run=$RUN"), reuse_run(UNIT_OK, twin_ok=False), reuse_run(UNIT_OK, message="R\n\nReal-Run: yes"),
      reuse_run("nothing here"), reuse_run(UNIT_OK, unit_job="success")],
     [(False, "skipped"), (False, "skipped"), (False, "skipped"), (False, "skipped"), (False, "success")]),
    ("reused: nothing skipped and no line: no reused-checks row at all", reuse_run("", unit_job="success"), (None, "success")),
    ("reused (must-fail, S1): verify reads the twin job's own log: no count, only the echoed script line, a pull_request "
     "twin: refused, base / unit stays skipped",
     [reuse_run(UNIT_OK, twin_log=t, event=ev) for t, ev in (
         ("", "push"), ('2026-12-24T01:00:00.1Z echo "BASE-EVIDENCE unit testcases=$cases"', "push"),
         (TWIN_UNITS, "pull_request"))], [(False, "skipped")] * 3),
    # 3.4 reader (contract 2, 2b): BOOTSTATIC is job boot's steps against R's list, the twin asked again for R^1's | R's
    ("reused BOOTSTATIC: job boot stood down every step of R's boot_checks.txt, the twin ran main's and R's: pass; "
     "verify reads the list at R and at R^1",
     bootstatic_run(), (True, sorted([f"{'b' * 40}:{verify.rl.BOOT_CHECKS}", f"{'b' * 40}^1:{verify.rl.BOOT_CHECKS}"]))),
    ("reused BOOTSTATIC (must-fail): a step R adds the twin never ran; a step main lists that R dropped and the twin "
     "never ran; a listed step that ran in job boot; R's list unreadable; main's list unreadable: each refused",
     [bootstatic_run(head_list="A step\nB step\nC step\n",
                     steps=[("A step", "skipped"), ("B step", "skipped"), ("C step", "skipped")])[0],
      bootstatic_run(main_list="A step\nB step\nC step\n")[0],
      bootstatic_run(steps=[("A step", "skipped"), ("B step", "success")])[0],
      bootstatic_run(head_list="")[0],
      bootstatic_run(main_list="")[0]],
     [False] * 5),
    ("reused BOOTSTATIC (must-fail): job boot stood its steps down with no REUSED-BOOTSTATIC line",
     bootstatic_run(line="")[0], False),
    # 12-23 (C): logs download side by side but keep the job list's order; one job list per run; skipped jobs not read
    ("run reads: logs in job order though the first is slowest, one job list, no skipped job's log",
     run_reads({0: 0.3, 1: 0.0, 3: 0.1}),
     ([("scope", "line 0a"), ("scope", "line 0b"), ("boot", "line 1a"), ("boot", "line 1b"),
       ("rail-gate", "line 3a"), ("rail-gate", "line 3b")],
      [("scope", "success"), ("boot", "success"), ("full", "skipped"), ("rail-gate", "success")],
      ["jobs", "log", "log", "log"])),
    # 3.6 writer: route "early" (a short release vouched for by its early run, no integ/ run)
    ("early route: bundle, short-release, ticket, release-count, early-run and recompute rows; no suite, no integration, "
     "no test-mode",
     (plan("early", branch="early/r")[:2], keys(plan("early", branch="early/r"))),
     (("early", None), sorted(set(ROWS) - {"integration"} | {"bundle", "short-release", "ticket", "release-count",
                                                              "early-run", "recompute"}))),
    ("early route: the early-run row has its own rule", vl.dispatch("early-run", "early-run", "early"), "early-run"),
    ("early route: junit rows read the ticket's focused runs, as a short release",
     vl.junit_source("early", SHA, 7, "success", TICKET), ("focused", [5])),
    ("early route: the bundle row's counts come from the ticket's focused runs", vl.bundle_counts_source("early"), "focused"),
    ("early pin: EARLY_ROUTE equals gate_eval's, and early_version reads it from gate_eval's own source",
     (vl.EARLY_ROUTE, vl.early_version(GE_SRC)), (ge.EARLY_ROUTE, ge.EARLY_ROUTE)),
    ("early version (must-fail): none, two, a string, a tuple, augmented, annotated or unparsable is no version",
     [vl.early_version(t) for t in ("X = 1\n", "EARLY_ROUTE = 1\nEARLY_ROUTE = 1\n", "EARLY_ROUTE = '1'\n",
                                    "EARLY_ROUTE, B = 1, 2\n", "EARLY_ROUTE = 1\nEARLY_ROUTE += 1\n", "EARLY_ROUTE: int = 1\n",
                                    "EARLY_ROUTE = True\n", "def (:\n", None)], [None] * 9),
    ("early record: exactly gate_eval's EARLY_FIELDS", sorted(early_rec()), sorted(ge.EARLY_FIELDS)),
    ("early round trip: the record verify writes passes gate_eval.early_problems on the facts it was written from",
     ge.early_problems({"early": early_rec()}, SHA, early_facts(), ["content/quests/specs/x.toml"]), []),
    ("early round trip (must-fail): no early run, a newer red one, another main, behind > 0, no short mark, a tools/ path, "
     "another judge copy: each refused by the gate",
     [bool(ge.early_problems({"early": early_rec()}, SHA, f, p)) for f, p in (
         (early_facts(runs=[]), PR), (early_facts(runs=[EARLY_RUN, dict(EARLY_RUN, id=12, created_at="2026-12-24T02:00:00Z",
                                                                           conclusion="failure")]), PR),
         (early_facts(main=OTHER), PR), (early_facts(behind=1), PR), (early_facts(runs=[dict(EARLY_RUN, short=False)]), PR),
         (early_facts(), PR + ["tools/ci/x.py"]), (early_facts(blobs=dict(BLOBS, **{"tools/ci/verify.py": "f" * 40})), PR))],
     [True] * 7),
    ("early row: the gate's pick, on this main, its short mark, behind_by 0 -> pass",
     vl.early_row(11, 11, "ok", MAIN, MAIN, True, 0, 1)[0], True),
    ("early row (must-fail): no pick (no early run / a newer red), another pick, judged on another main, no short mark, "
     "behind 1, behind unknown",
     [vl.early_row(11, *a, 1)[0] for a in ((None, "no early run of this commit", MAIN, MAIN, True, 0),
                                           (12, "ok", MAIN, MAIN, True, 0), (11, "ok", OTHER, MAIN, True, 0),
                                           (11, "ok", MAIN, MAIN, False, 0), (11, "ok", MAIN, MAIN, True, 1),
                                           (11, "ok", MAIN, MAIN, True, None))], [False] * 6),
    # 3.6 writer review (2): the gate reads at most EARLY_MAX_RUNS early runs of a commit; verify gives the same answer.
    ("early pin: EARLY_MAX_RUNS equals gate_eval's", vl.EARLY_MAX_RUNS, ge.EARLY_MAX_RUNS),
    ("early row: EARLY_MAX_RUNS early runs still pass; one more fails, as the gate reads none; no count fails",
     [vl.early_row(11, 11, "ok", MAIN, MAIN, True, 0, n)[0] for n in (vl.EARLY_MAX_RUNS, vl.EARLY_MAX_RUNS + 1, None, True)],
     [True, False, False, False]),
    ("early row (must-fail): the gate itself reads 5 early runs and refuses 6 (same cap, same answer)",
     (gate_facts(runs=5) is None, gate_facts(runs=6)), (False, None)),
    ("early facts: the gate and verify read the same short mark on the same fakes (attempt 1; rerun; rerun's own mark)",
     [(gate_facts(**k)["runs"][0]["short"], verify.early_facts_here(SHA, 11, fake_gh(**k))["short"])
      for k in ({}, {"attempt": 2}, {"attempt": 2, "marks": (1, 2)})], [(True, True), (False, False), (True, True)]),
    # 3.6 writer review (1): a failed affected_tests.py on the early route fails the recompute row.
    ("early route: a recompute row", "recompute" in plan("early", branch="early/r")[2], True),
    ("early recompute: a known mode passes, unknown (affected_tests.py failed) fails",
     [vl.early_recompute(m)[0] for m in ("affected", "full", "short", "unknown")], [True, True, True, False]),
    ("early recompute: dispatched to its own rule", vl.dispatch("recompute", "recompute", "early"), "recompute"),
    # 3.6 writer review (3): verify.py's own GitHub reads, on fakes.
    ("early facts here: read on the fakes, the whole answer", verify.early_facts_here(SHA, 11, fake_gh()),
     {"main": MAIN, "pick": 11, "why": eb.decide([dict(EARLY_RUN, short=None)], MAIN)[1], "early_main": MAIN, "count": 1,
      "short": True, "behind": 0}),
    ("early facts here (must-fail): a list GitHub cut short (runs, artifacts, jobs) or a failed read -> an error, no facts",
     [sorted(verify.early_facts_here(SHA, 11, fake_gh(**o))) for o in (
         {"runs_total": 101}, {"arts_total": 3}, {"jobs_total": 9}, {"fail": "/compare/"}, {"fail": "branches/main"})],
     [["error"]] * 5),
    ("early facts here: 6 early runs on one page are counted, and the row then fails",
     vl.early_row(11, *[verify.early_facts_here(SHA, 11, fake_gh(runs=6))[k] for k in
                        ("pick", "why", "early_main", "main", "short", "behind", "count")])[0], False),
    ("early facts here (must-fail): rail-gate rerun (attempt 2), only attempt 1's mark listed -> no short mark",
     verify.early_facts_here(SHA, 11, fake_gh(attempt=2))["short"], False),
    ("early facts here: rail-gate rerun with attempt 2's own mark -> the mark",
     verify.early_facts_here(SHA, 11, fake_gh(attempt=2, marks=(1, 2)))["short"], True),
    # 3.6 writer review (4): the mark carries rail-gate's attempt; only the newest attempt's counts.
    ("early short mark: only early-short-<sha>-<main>-a<attempt> of rail-gate's newest attempt",
     [vl.early_short_mark(n, SHA, MAIN, a) for n, a in (
         ([f"early-short-{SHA}-{MAIN}-a1"], 1), ([f"early-short-{SHA}-{MAIN}-a1"], 2), ([f"early-short-{SHA}-{OTHER}-a1"], 1),
         ([f"early-short-{SHA}-{MAIN}"], 1), ([f"early-{SHA}-{MAIN}"], 1), ([], 1),
         ([f"early-short-{SHA}-{MAIN}-a1"], None), ([f"early-short-{SHA}-{MAIN}-a1"], True),
         ([f"early-short-{SHA}-{MAIN}-a1"], "1"), ([f"early-short-{SHA}-{MAIN}-a0"], 0))],
     [True] + [False] * 9),
    ("early rail attempt: the same answer as gate_eval's on the same jobs",
     [vl.rail_attempt(j) == ge.rail_attempt(j) for j in JOB_SETS], [True] * len(JOB_SETS)),
    ("early rail attempt: one rail-gate job's run_attempt; none, two, missing, bool or string -> None",
     [vl.rail_attempt(j) for j in JOB_SETS], [3, None, None, None, None, None]),
    # 3.6 rail-gate time: a definite no from main's short_release ends the early wait at once; unknown text waits.
    ("early short answer: P's real output (rule 1, rule 2 and 'no finished run' together): definite wins, no wait",
     vl.early_short_answer(SR_P), "definite"),
    ("early short answer: each definite reason alone ends the wait",
     [vl.early_short_answer(sr(r)) for r in (
         "7e99f2a8b is a commit of its own on the release line, not a merge of a reviewed item",
         "merge 7e99f2a8b is not clean: a conflict was resolved by hand, or something came in",
         "tools/ci/verify.py: CI and its gates", ".github/workflows/x.yml: CI", "tools/rail/x.py: the gates",
         "tools/quest-check/x.py: the quest gates", "tools/quests/x.py: the quest tools the gates use",
         "content/x/src/integration/kotlin/Helper.kt: the test harness (in-game test code or data that is not a test class)",
         "no item and no release commit to judge",
         "affected_tests.py says mode=full: the focused runs can't stand in for the release run",
         "7e99f2a8b is not built on origin/main")], ["definite"] * 11),
    ("early short answer: 'no finished run' alone, a run not finished (both lanes): wait, every line known",
     [vl.early_short_answer(o) for o in (SR_NONE, SR_UNFINISHED, SR_UNFINISHED.replace("focused-integ", "strict-quests"))],
     ["wait"] * 3),
    ("early short answer (must-wait): an unknown line, no reason, no SHORT-RELEASE line, a yes, empty: wait-unknown",
     [vl.early_short_answer(o) for o in (sr("something new main says"), "SHORT-RELEASE no\n",
                                         "Traceback (most recent call last)\n", "SHORT-RELEASE yes\n", "", None)],
     ["wait-unknown"] * 6),
    ("early short answer (must-wait): a definite or wait text inside a longer or altered line is unknown",
     [vl.early_short_answer(sr(r)) for r in (
         "note: 7e99f2a8b is a commit of its own on the release line, not a merge of a reviewed item",
         "7e99f2a8b is a commit of its own on the release line, not a merge of a reviewed item, maybe",
         "tools/ci/verify.py: CI and its gates (soon)", "SHORT-RELEASE no",
         SR_NONE.split("\n")[1].strip() + " (for now)")], ["wait-unknown"] * 5),
    ("early short answer: only a red run or the daily run: no wait (waiting does not change them); with an unknown "
     "line beside them it waits, unknown; with 'no finished run' it waits, known",
     [vl.early_short_answer(o) for o in (SR_RED, sr("the daily run on main: daily run 5, 30 h ago: older than 26 hours"),
                                         SR_RED + "  something new\n", SR_RED + SR_NONE.split("\n", 1)[1])],
     ["now", "now", "wait-unknown", "wait"]),
    ("early short answer: 'no finished run' beside an unknown line is unknown (the workflow prints both lines)",
     vl.early_short_answer(SR_NONE + "  something new\n"), "wait-unknown"),
    ("early short answer: a first line other than exactly SHORT-RELEASE no (a yes after a wait) is never a stop",
     [vl.early_short_answer(o) for o in ("SHORT-RELEASE yes\n  x is a commit of its own on the release line, not a "
                                         "merge of a reviewed item\n", " SHORT-RELEASE  no\n" + SR_P.split("\n", 1)[1])],
     ["wait-unknown", "wait-unknown"]),
    ("early short answer: early_boot.py short-answer prints the answer for stdin, exit 0",
     [short_cli(o) for o in (SR_P, SR_NONE, SR_RED, UNKNOWN)],
     [("definite", 0), ("wait", 0), ("now", 0), ("wait-unknown", 0)]),
    # 3.6 review: verify.main()'s early lines, now early_run_row / early_recompute_row, each with cases.
    ("early run row: good facts, clean judge files -> pass, lines, and the record's early part from the facts",
     (lambda r: (r[0], r[2][0], r[3]))(verify.early_run_row(SHA, 11, "early/r", lambda: ([], BLOBS, EF, TICKET))),
     (True, "early run 11 branch=early/r", vl.early_record(SHA, MAIN, 11, MAIN, TICKET, BLOBS, vl.EARLY_ROUTE))),
    ("early run row (must-fail): a judge file not clean fails the row, named",
     verify.early_run_row(SHA, 11, "b", lambda: (["tools/ci/verify.py"], BLOBS, EF, TICKET))[:2],
     (False, "judge files not clean in this checkout: tools/ci/verify.py")),
    ("early run row (must-fail): facts with an error, a read that raises, no facts: failed, no early part",
     [(r[0], r[1].startswith("the early facts could not be read: "), r[3]) for r in (
         verify.early_run_row(SHA, 11, "b", lambda: ([], BLOBS, {"error": "cut short"}, TICKET)),
         verify.early_run_row(SHA, 11, "b", lambda: (_ for _ in ()).throw(RuntimeError("gh down"))),
         verify.early_run_row(SHA, 11, "b", lambda: ([], BLOBS, None, TICKET)))],
     [(False, True, None)] * 3),
    ("early run row (must-fail): the facts' answer is the row's (another pick fails it)",
     verify.early_run_row(SHA, 11, "b", lambda: ([], BLOBS, dict(EF, pick=12), TICKET))[0], False),
    ("early row (must-fail): GitHub's main unread (None, '', short) is a failed row, never a crash",
     [vl.early_row(11, 11, "ok", m, m, True, 0, 1)[0] for m in (None, "", "c" * 9, "C" * 40)], [False] * 4),
    ("early run row (must-fail): main None in the facts fails the row (no crash)",
     verify.early_run_row(SHA, 11, "b", lambda: ([], BLOBS, dict(EF, main=None, early_main=None), TICKET))[0], False),
    ("early recompute row: unknown fails, a mode passes; the line names the mode and rc",
     [verify.early_recompute_row("unknown", 1)[0], verify.early_recompute_row("short", 0)],
     [False, (True, vl.early_recompute("short")[1], ["recomputed mode=short (affected_tests.py rc=0)"])]),
    # 3.6 writer review (5): the route-opening glue in verify.py.
    ("choose route: an early/** run, version 1, a content diff -> the early run, open",
     verify.choose_route([E_RUN], PR, 1)[0:3:2], (E_RUN, None)),
    ("choose route (must-fail): an integ/** run wins over an early one",
     verify.choose_route([E_RUN, I_RUN], PR, 1)[0]["headBranch"], "integ/b1"),
    ("choose route (must-fail): no installed version, another version, a tools/ path, a .github/ path: shut, said why",
     [(verify.choose_route([E_RUN], p, v)[2] is None, (verify.choose_route([E_RUN], p, v)[3] or "").startswith("EARLY-ROUTE shut: "))
      for p, v in ((PR, None), (PR, 2), (PR + ["tools/ci/x.py"], 1), (PR + [".github/workflows/x.yml"], 1))],
     [(False, True)] * 4),
    ("choose route: no early run -> shut, nothing said", verify.choose_route([dict(E_RUN, headBranch="feat/x")], PR, 1)[2:],
     ("no early run", None)),
    ("early row (must-fail): a newer red early run makes the pick none (early_boot.decide, the gate's copy)",
     (eb.decide([EARLY_RUN, dict(EARLY_RUN, id=12, created_at="2026-12-24T02:00:00Z", conclusion="failure")], MAIN)[0],
      ge.early_pick([EARLY_RUN, dict(EARLY_RUN, id=12, created_at="2026-12-24T02:00:00Z", conclusion="failure")], MAIN)[0]),
     (None, None)),
]


def early_main(dirty=(), rc=0):
    """verify.main() on a made-up early release (3.6 review: its two early call sites pinned): an early/** run of SHA, the
    installed gate's version, a diff of one file no row maps; GitHub, git, the judge files and affected_tests.py made up.
    -> (the early-run and recompute results, the section written, the reads seen, main's exit code)."""
    import contextlib  # noqa: PLC0415
    import io  # noqa: PLC0415
    import shutil  # noqa: PLC0415
    import tempfile  # noqa: PLC0415

    class FakeRun:
        done = True

        def __init__(self, info):
            self.info, self.id = info, info["databaseId"]

        def mode(self):
            return "early"

        def jobs(self):
            return []

        def log(self):
            return []

        def reuse(self):
            return None

        def signals(self, signals, job=None):
            return {}

        def xml(self, names, tmp):
            return None, None
    seen, got = [], {}
    names = ("sh", "names", "push_runs", "installed_early_version", "Run", "judge_files", "early_facts_here",
             "ticket_record", "bundle_row", "short_release", "release_count_row", "subprocess")
    old = {n: getattr(verify, n) for n in names}
    old_cwd, old_env = os.getcwd(), {k: os.environ.get(k) for k in ("HOME", "USERPROFILE")}
    d = tempfile.mkdtemp(prefix="vmain-")

    def sh(*a, check=True):
        if a[:3] == ("git", "rev-parse", "--show-toplevel"):
            return d
        if a[:2] == ("git", "rev-parse"):
            return SHA
        return "b" * 40 if a[:2] == ("git", "merge-base") else ""

    def run(cmd, **k):
        seen.append(("affected_tests", os.path.basename(cmd[2])))
        return types.SimpleNamespace(stdout="mode=full (made up)\n" if rc == 0 else "", stderr="", returncode=rc)
    try:
        os.environ["HOME"] = os.environ["USERPROFILE"] = d
        verify.sh, verify.names = sh, lambda *a: ["zz-none/made-up.txt"]
        verify.push_runs = lambda sha: [dict(E_RUN)]
        verify.installed_early_version = lambda: vl.EARLY_ROUTE
        verify.Run = FakeRun
        verify.judge_files = types.SimpleNamespace(
            dirty=lambda root: (seen.append(("dirty", root)), list(dirty))[1],
            blobs=lambda root, ref: (seen.append(("blobs", root, ref)), dict(BLOBS))[1])
        verify.early_facts_here = lambda sha, rid: (seen.append(("facts", sha, rid)), dict(EF))[1]
        verify.ticket_record = lambda sha: (seen.append(("ticket", sha)), dict(TICKET))[1]
        verify.bundle_row = lambda *a, **k: (False, [], "made up")
        verify.short_release = types.SimpleNamespace(check=lambda s, m: (False, ["made up"]))
        verify.release_count_row = lambda sha: (False, [], "made up")
        verify.subprocess = types.SimpleNamespace(run=run)
        verify.check_record.write_section = lambda repo, sha, part, section: got.update(section)
        with contextlib.redirect_stdout(io.StringIO()):
            code = verify.main([SHA])
    except Exception as e:  # a crash is a failed case here, never a crashed file (a mutant must be caught, not crash)
        code = f"crashed: {type(e).__name__}: {e}"
    finally:
        for n, v in old.items():
            setattr(verify, n, v)
        os.chdir(old_cwd)
        for k, v in old_env.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v
        shutil.rmtree(d, ignore_errors=True)
    res = {r["feature"]: (r["status"], r["detail"]) for r in got.get("results", [])}
    return res.get("early-run"), res.get("recompute"), got, seen, code, d


CORE = [("engine/", "the game loop's own building blocks: every test runs on them"), ("tools/ci/uses.py", "decides which tests run"),
        ("tools/ci/base_checks.py", "decides which tests run and judges them")]
UNKNOWN_MODE = "affected_tests.py says mode=unknown: the focused runs can't stand in for the release run"
NONE_LINE = "release commit 7e99f2a8b: focused-integ.yml: no finished run on this commit or one with the same files"
CASES += [
    ("early short answer (3.6 review): a core-list reason is definite: a listed file, a file under a listed folder",
     [vl.early_short_answer(sr(x, NONE_LINE), CORE) for x in (
         "tools/ci/uses.py: decides which tests run", "engine/x/A.kt: the game loop's own building blocks: every test runs on them",
         "tools/ci/base_checks.py: decides which tests run and judges them")], ["definite"] * 3),
    ("early short answer (3.6 review, must-wait): the core reason on a path off the list, another file's reason, a path that"
     " only starts like a folder, or no core list given: not definite",
     [vl.early_short_answer(sr(x, NONE_LINE), c) for x, c in (
         ("content/x/A.kt: decides which tests run", CORE), ("tools/ci/uses.py: decides which tests run and judges them", CORE),
         ("engines/x.kt: the game loop's own building blocks: every test runs on them", CORE),
         ("tools/ci/uses.py: decides which tests run", ()))], ["wait-unknown"] * 4),
    ("early short answer (3.6 review, must-wait): mode=unknown (affected_tests failed once on the runner) waits, alone or"
     " beside a run not there; mode=full stays definite",
     [vl.early_short_answer(sr(*x), CORE) for x in ((UNKNOWN_MODE,), (UNKNOWN_MODE, NONE_LINE),
                                                    ("affected_tests.py says mode=full: the focused runs can't stand in for "
                                                     "the release run",))], ["wait", "wait", "definite"]),
]


EM_CLEAN, EM_DIRTY, EM_FAIL = early_main(), early_main(dirty=["tools/ci/verify.py"]), early_main(rc=1)
CASES += [
    ("verify.main() on an early release: the early-run row reads the judge files of this checkout, told clean, and the"
     " gate's facts of (sha, run); the record's early part is the facts'; the recompute row has main's own mode",
     ((EM_CLEAN[0] or (None,))[0], EM_CLEAN[1], EM_CLEAN[2].get("route"), EM_CLEAN[2].get("early"),
      [s for s in EM_CLEAN[3] if s[0] in ("dirty", "blobs", "facts", "ticket")]),
     ("pass", ("pass", "recomputed mode=full"), "early", vl.early_record(SHA, MAIN, 11, MAIN, TICKET, BLOBS, vl.EARLY_ROUTE),
      [("dirty", EM_CLEAN[5]), ("blobs", EM_CLEAN[5], "HEAD"), ("facts", SHA, 11), ("ticket", SHA)])),
    ("verify.main() (must-fail): a judge file not clean in the checkout fails the early-run row, named",
     EM_DIRTY[0], ("fail", "judge files not clean in this checkout: tools/ci/verify.py")),
    ("verify.main() (must-fail): affected_tests.py failing here fails the recompute row (its rc reaches the row)",
     ((EM_FAIL[1] or (None,))[0], EM_FAIL[2].get("local_mode")), ("fail", "unknown")),
    ("verify.main(): every early release row is written, and main fails while the made-up ones fail",
     ({"bundle", "short-release", "ticket", "release-count", "early-run", "recompute"} <= set(EM_CLEAN[2].get("touched", [])),
      EM_CLEAN[4]), (True, 1)),
]


HERE = os.path.dirname(os.path.abspath(__file__))
STEP = "      - name: Short release, main's answer (early run)\n"
# The step's own lines this harness swaps for fakes; each must be there exactly once, or every loop case is red.
LOOP_SWAPS = (
    ('git archive origin/main tools/ci | tar -x -C "$main_ci"\n', ":\n"),
    ("main=$(git rev-parse origin/main)\n", "main=M0\n"),
    ('if ! git merge-base --is-ancestor "$main" HEAD; then\n', "if false; then\n"),
    ('out=$(python3 -I "$main_ci/tools/ci/short_release.py" HEAD origin/main)', "out=$(fake_sr)"),
    ("python3 -I tools/ci/early_boot.py short-answer", '"$PY" -I "$EB" short-answer'),
)
LOOP_PRELUDE = ('sleep() { echo slept >> "$LOG"; }\n'
                'fake_sr() { n=$(cat "$FAKE/n"); echo $((n + 1)) > "$FAKE/n"; f="$FAKE/$n"; [ -f "$f" ] || f="$FAKE/last"; '
                'cat "$f"; head -n 1 "$f" | grep -qx "SHORT-RELEASE yes"; }\n')


def wait_loop(outputs, eb_path=None):
    """batch-boot.yml's early wait step as written, run by bash with main's short_release.py answering `outputs` in turn
    (the last one again after that) and sleep counted -> (sleeps, EARLY-SHORT lines, the mark output), or None when this
    machine has no bash to run it (the laptop: the Linux runner runs every loop case)."""
    import shutil  # noqa: PLC0415
    import subprocess  # noqa: PLC0415
    import tempfile  # noqa: PLC0415
    bash = shutil.which("bash")
    if os.name == "nt" or not bash:
        return None
    wf = open(os.path.join(HERE, "..", "..", ".github", "workflows", "batch-boot.yml"), encoding="utf-8").read()
    wf = wf.replace("\r\n", "\n")
    if wf.count(STEP) != 1:
        return "the step is not there once"
    after = wf.split(STEP, 1)[1].split("        run: |\n", 1)[1]
    lines = []
    for x in after.split("\n"):
        if x.strip() and not x.startswith(" " * 10):
            break
        lines.append(x[10:])
    script = "\n".join(lines) + "\n"
    for old, new in LOOP_SWAPS:
        if script.count(old) != 1:
            return f"not there once: {old.strip()}"
        script = script.replace(old, new)
    with tempfile.TemporaryDirectory() as d:
        fake = os.path.join(d, "fake")
        os.mkdir(fake)
        for i, o in enumerate(outputs, 1):
            open(os.path.join(fake, str(i)), "w", encoding="utf-8").write(o)
        open(os.path.join(fake, "last"), "w", encoding="utf-8").write(outputs[-1])
        open(os.path.join(fake, "n"), "w", encoding="utf-8").write("1")
        env = {"PATH": os.environ.get("PATH", ""), "HOME": d, "LOG": os.path.join(d, "log"), "FAKE": fake,
               "PY": sys.executable, "EB": eb_path or os.path.join(HERE, "early_boot.py"), "GITHUB_SHA": "S0",
               "GITHUB_RUN_ATTEMPT": "1", "GITHUB_OUTPUT": os.path.join(d, "out"), "RUNNER_TEMP": d}
        r = subprocess.run([bash, "-e", "-c", LOOP_PRELUDE + script], cwd=d, env=env, capture_output=True, text=True,
                           timeout=120)
        log = os.path.join(d, "log")
        sleeps = len(open(log).read().split()) if os.path.exists(log) else 0
        said = [x for x in r.stdout.splitlines() if x.startswith("EARLY-SHORT")]
        out = open(env["GITHUB_OUTPUT"]).read().strip() if os.path.exists(env["GITHUB_OUTPUT"]) else ""
        return (r.returncode, sleeps, said, out)


def loop_case(name, outputs, want, eb_path=None):
    got = wait_loop(outputs, eb_path)
    if got is None and os.environ.get("GITHUB_ACTIONS") == "true":
        return (name, "skipped on a runner", want)  # a runner always runs the loop
    if got is None:
        print(f"LOOP-SKIPPED {name}: no bash here (the Linux runner runs it)")
        return (name, want, want)
    return (name, got, want)


def said_unknown(o):
    """The step's named line for main's output `o`: its text on one line, cut at 200 characters."""
    return "EARLY-SHORT unknown answer: " + o.rstrip("\n").replace("\r", " ").replace("\n", " ")[:200]


DEFINITE = "EARLY-SHORT no: definite (no later run can change it)"
UNKNOWN_SAID = "EARLY-SHORT unknown answer: SHORT-RELEASE no   something main says that this does not know"
CASES += [
    loop_case("wait loop: P's real output (definite beside 'no finished run'): no sleep, no mark", [SR_P],
              (0, 0, [DEFINITE], "")),
    loop_case("wait loop (must-wait): 'no finished run' alone waits 4 sleeps, then the 5-minute no", [SR_NONE],
              (0, 4, ["EARLY-SHORT no: no focused or strict run of this commit in 5 min"], "")),
    loop_case("wait loop (must-wait): an unknown line for the whole window waits the short limit (4 sleeps), then ends "
              "with no mark and the named unknown-answer line", [UNKNOWN], (0, 4, [UNKNOWN_SAID], "")),
    loop_case("wait loop: an unknown line, then a yes inside the window, marks", [UNKNOWN, UNKNOWN, "SHORT-RELEASE yes\n"],
              (0, 2, ["EARLY-SHORT yes main=M0"], "mark=early-short-S0-M0-a1")),
    loop_case("wait loop: a run of this commit seen running waits the long wait (45 min), as before", [SR_UNFINISHED],
              (0, 45, ["EARLY-SHORT no: the focused and strict runs did not finish within 45 min"], "")),
    loop_case("wait loop: the unknown-answer line holds main's first 200 characters only", [sr("x" * 400)],
              (0, 4, ["EARLY-SHORT unknown answer: " + ("SHORT-RELEASE no   " + "x" * 400)[:200]], "")),
    loop_case("wait loop: a yes after waits still marks (this main, this attempt)", [SR_NONE, SR_UNFINISHED,
                                                                                     "SHORT-RELEASE yes\n"],
              (0, 2, ["EARLY-SHORT yes main=M0"], "mark=early-short-S0-M0-a1")),
    loop_case("wait loop: a red run alone ends at once, no mark", [SR_RED],
              (0, 0, ["EARLY-SHORT no: a red run or the daily run (waiting does not change it)"], "")),
    loop_case("wait loop (must-wait): the reader missing or crashing = an unknown answer (P's output waits its 5 "
              "minutes, both lines printed), never a stop or a yes", [SR_P],
              (0, 4, [said_unknown(SR_P), "EARLY-SHORT no: no focused or strict run of this commit in 5 min"], ""),
              eb_path="/nonexistent/early_boot.py"),
    loop_case("wait loop: an unknown line beside 'no finished run': the short limit, both lines printed",
              [SR_NONE + "  something new\n"],
              (0, 4, [said_unknown(SR_NONE + "  something new\n"),
                      "EARLY-SHORT no: no focused or strict run of this commit in 5 min"], "")),
    loop_case("wait loop: an unknown line beside a run seen running: the long wait, then both lines printed",
              [SR_UNFINISHED + "  something new\n"],
              (0, 45, [said_unknown(SR_UNFINISHED + "  something new\n"),
                       "EARLY-SHORT no: the focused and strict runs did not finish within 45 min"], "")),
    loop_case("wait loop (must-wait): a reader answer the step does not know waits the short limit, then the named line",
              [UNKNOWN], (0, 4, [UNKNOWN_SAID], ""), eb_path=os.path.join(HERE, "verify_logic.py")),
]


# ---- short_twin_signals (12-25): the real carrier run 51723858694 (c3c51b5a9, mode=short) and its BOOTSTATIC twin
# 51721391421 (focused-integ.yml:boot-static). Lines below are copied from those runs' logs.
CP = "CACHE-PRUNE-FIXTURES cases="
TWIN_OK = {"BOOTSTATIC": {"run": 51721391421, "job": 1, "sha": "c" * 40, "tree": "c" * 40,
                          "source": "focused-integ.yml:boot-static"}}
REAL_TWIN_LOG = [("boot-static", "LOCAL-CHECK ok rc=0 0.1s Metrics fixtures (M1)"),
                 ("boot-static", "FOCUSED-BOOT-STATIC 68/68 green")]
NEW_TWIN_LOG = REAL_TWIN_LOG + [("boot-static", "LOCAL-CHECK-SIGNAL Metrics fixtures (M1): CACHE-PRUNE-FIXTURES cases=12 ok=12")]


def sts(found=None, mode="short", state=(True, [], TWIN_OK, []), log=NEW_TWIN_LOG):
    got = vl.short_twin_signals(found if found is not None else {CP: None}, mode, state, log, vm.signal_hit)
    return {k: (v is not None) for k, v in got.items()}


CASES += [
    ("short twin: the real run as it stands (twin step ok, no signal line printed) stays missing: step-ok is no evidence",
     sts(log=REAL_TWIN_LOG), {CP: False}),
    ("short twin: the twin's boot-static printed the signal line -> found", sts(), {CP: True}),
    ("short twin: the line names the twin run", vl.short_twin_signals({CP: None}, "short", (True, [], TWIN_OK, []),
                                                                       NEW_TWIN_LOG, vm.signal_hit)[CP].startswith("twin run 51721391421 boot-static: "), True),
    ("short twin (must-fail): no twin (reuse None)", sts(state=None), {CP: False}),
    ("short twin (must-fail): reuse_lines red (twin red, other tree or not a real source)",
     sts(state=(False, ["REUSED-BOOTSTATIC: twin on another tree"], TWIN_OK, [])), {CP: False}),
    ("short twin (must-fail): only a STATIC twin, no BOOTSTATIC", sts(state=(True, [], {"STATIC": TWIN_OK["BOOTSTATIC"]}, [])),
     {CP: False}),
    ("short twin (must-fail): mode=affected never reads a twin", sts(mode="affected"), {CP: False}),
    ("short twin (must-fail): mode=full never reads a twin", sts(mode="full"), {CP: False}),
    ("short twin (must-fail): the twin log could not be read", sts(log=None), {CP: False}),
    ("short twin (must-fail): the signal in another job of the twin run",
     sts(log=[("static", "LOCAL-CHECK-SIGNAL Metrics fixtures (M1): CACHE-PRUNE-FIXTURES cases=12 ok=12")]), {CP: False}),
    ("short twin (must-fail): the signal on a line that is not a LOCAL-CHECK-SIGNAL line",
     sts(log=[("boot-static", "CACHE-PRUNE-FIXTURES cases=12 ok=12")]), {CP: False}),
    ("short twin (must-fail): an echoed script line never counts",
     sts(log=[("boot-static", 'LOCAL-CHECK-SIGNAL x: echo "CACHE-PRUNE-FIXTURES cases=$n"')]), {CP: False}),
    ("short twin (must-fail): a different signal in the twin does not stand for this one",
     sts(log=[("boot-static", "LOCAL-CHECK-SIGNAL Metrics fixtures (M1): METRICS-CI-FIXTURES cases=9 ok=9")]), {CP: False}),
    ("short twin: a signal already in the head's own log keeps the head's line",
     {k: v for k, v in vl.short_twin_signals({CP: "CACHE-PRUNE-FIXTURES cases=3 ok=3"}, "short", (True, [], TWIN_OK, []),
                                             NEW_TWIN_LOG, vm.signal_hit).items()}, {CP: "CACHE-PRUNE-FIXTURES cases=3 ok=3"}),
]


# ---- the WHOLE static-gates list on the real carrier run (review of f2625b766, blocker 1) ----
def _real_fixture():
    head, twin = [], []
    with open(os.path.join(HERE, "fixtures", "short-twin-51723858694.txt"), encoding="utf-8") as f:
        for line in f:
            if line.startswith("HEAD\t"):
                head.append(("boot", line[5:].rstrip("\n")))
            elif line.startswith("TWIN\t"):
                twin.append(("boot-static", line[5:].rstrip("\n")))
    return head, twin


REAL_HEAD, REAL_TWIN = _real_fixture()
GATES = tomllib.load(open(os.path.join(HERE, "features.toml"), "rb"))["feature"]["static-gates"]["signals"]
REAL_STATE = (True, [], {"BOOTSTATIC": dict(TWIN_OK["BOOTSTATIC"], run=51721391421)}, [])


def whole_list(head=REAL_HEAD, twin=REAL_TWIN, state=REAL_STATE, mode="short"):
    own = {s: next((t for j, t in head if vm.signal_hit(s, t)), None) for s in GATES}
    got = vl.short_twin_signals(own, mode, state, twin, vm.signal_hit, head)
    return sorted(s for s, v in got.items() if v is None)


def head_with(line):
    return [(j, t) for j, t in REAL_HEAD if not t.startswith("BOOT-STATIC twin=")] + [("boot", line)]


CASES += [
    ("real run 51723858694: the head alone misses most static-gates signals (today's red)",
     len(whole_list(twin=[], state=None)) > 30, True),
    ("real run 51723858694 + its twin: the WHOLE static-gates list is found", whole_list(), []),
    ("real run: BOOT-STATIC steps= stands on the head's own `twin=` line",
     vl.short_twin_signals({vl.BOOT_STATIC: None}, "short", REAL_STATE, REAL_TWIN, vm.signal_hit,
                           REAL_HEAD)[vl.BOOT_STATIC].startswith("head boot, steps by twin run 51721391421: "), True),
    ("BOOT-STATIC (must-fail): the twin= id is another run", whole_list(
        head=head_with("BOOT-STATIC twin=51721391422 steps=67 (all by run 51721391421)")), [vl.BOOT_STATIC]),
    ("BOOT-STATIC (must-fail): the `all by run` id is another run", whole_list(
        head=head_with("BOOT-STATIC twin=51721391421 steps=67 (all by run 51721391422)")), [vl.BOOT_STATIC]),
    ("BOOT-STATIC (must-fail): steps=0", whole_list(
        head=head_with("BOOT-STATIC twin=51721391421 steps=0 (all by run 51721391421)")), [vl.BOOT_STATIC]),
    ("BOOT-STATIC (must-fail): a line with more after it is not whole", whole_list(
        head=head_with("BOOT-STATIC twin=51721391421 steps=67 (all by run 51721391421) x")), [vl.BOOT_STATIC]),
    ("BOOT-STATIC (must-fail): the twin= line in the twin's log does not count (only the head's boot)",
     whole_list(head=head_with("x"), twin=REAL_TWIN + [("boot-static",
                "LOCAL-CHECK-SIGNAL y: BOOT-STATIC twin=51721391421 steps=67 (all by run 51721391421)")]), [vl.BOOT_STATIC]),
    ("BOOT-STATIC (must-fail): mode=affected never takes the twin= line", vl.BOOT_STATIC in whole_list(mode="affected"), True),
    ("not from a twin (must-fail): a fixture test name `op_coverage: FAIL ...` never stands for op_coverage",
     vl.short_twin_signals({"op_coverage: ": None}, "short", REAL_STATE,
                           [("boot-static", "LOCAL-CHECK-SIGNAL Bundle check fixtures: ok   fail (iv): C1 FAIL line: got "
                             "fail (1 constituent(s); bundle run: C1 failed: op_coverage: FAIL no runtime dump in x)")],
                           vm.signal_hit)["op_coverage: "], None),
]


def main():
    good_n = 0
    for name, got, want in CASES:
        good = got == want
        good_n += good
        print(f"{'ok  ' if good else 'BAD '} {name}" + ("" if good else f": got {got!r}, want {want!r}"))
    print(f"VERIFY-LOGIC-FIXTURES cases={len(CASES)} ok={good_n}")
    return 0 if good_n == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
