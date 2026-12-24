#!/usr/bin/env python3
"""Fixtures for tools/ci/metrics_ci.py (pure functions over canned Actions API JSON; no network).
Prints one line per case and METRICS-CI-FIXTURES cases=N ok=M; exit 1 if any case fails."""
import os
import sys
from datetime import datetime, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import metrics_ci as m  # noqa: E402

NOW = datetime(2026, 12, 12, 12, 0, tzinfo=timezone.utc)


def job(name, conclusion, started, steps, completed=None):
    return {"id": hash(name) & 0xFFFF, "name": name, "conclusion": conclusion, "started_at": started,
            "completed_at": completed, "steps": steps}


def step(n, name, conclusion="success", a=None, b=None):
    return {"number": n, "name": name, "conclusion": conclusion, "started_at": a, "completed_at": b}


def case_first_failure_earliest():
    jobs = [job("full / (2)", "failure", "2026-12-12T10:05:00Z", [step(1, "Set up"), step(5, "Run tests", "failure")]),
            job("boot", "failure", "2026-12-12T10:00:00Z", [step(1, "Set up"), step(4, "Spec lint", "failure"),
                                                           step(9, "Later", "failure")]),
            job("scope", "success", "2026-12-12T09:59:00Z", [step(1, "Scope")])]
    j, s = m.first_failure(jobs)
    return j["name"] == "boot" and s["name"] == "Spec lint"


def case_first_failure_none_and_cancelled():
    ok = m.first_failure([job("boot", "success", "x", [])]) == (None, None)
    j, s = m.first_failure([job("boot", "cancelled", "x", [step(1, "Set up", "cancelled")])])
    return ok and j["name"] == "boot" and s is None


def case_classify():
    return (m.classify("Run tests", "e: file:///x/Foo.kt:3:1 Unresolved reference: bar") == "compile"
            and m.classify("Run tests", "> Task :content:quests:compileKotlin FAILED") == "compile"
            and m.classify("Affected integration tests", "120 tests completed, 2 failed") == "assert"
            and m.classify("Set up RS Mod (game cache)", "curl: (56) reset") == "setup"
            and m.classify("Quest spec lint", "SPECLINT 3 errors") == "other")


def case_failure_table_top():
    rows = [{"workflow": "Batch boot", "job": "boot", "step": "Spec lint", "class": "other"}] + [
        {"workflow": "Focused integration", "job": "focused", "step": "Run focused tests", "class": "assert"}] * 3
    by_step, by_class = m.failure_table(rows)
    return by_class[0] == ("assert", 3) and by_step[0][1] == 3 and by_step[-1][0][2] == "other"


def case_per_day_and_trigger():
    runs = [{"created_at": "2026-12-12T01:00:00Z"}] * 3 + [{"created_at": "2026-12-01T01:00:00Z"}]
    d = m.per_day(runs, NOW, 7)
    busy = {f"2026-12-{x:02d}": 101 for x in range(6, 13)}
    quiet = dict(busy, **{"2026-12-09": 100})
    return (len(d) == 7 and d["2026-12-12"] == 3 and sum(d.values()) == 3
            and m.trigger(busy) and not m.trigger(quiet) and not m.trigger({"2026-12-12": 500}))


def case_setup_share():
    steps = [step(1, "Set up Gradle", a="2026-12-12T10:00:00Z", b="2026-12-12T10:03:00Z"),
             step(2, m.FOCUSED_RUN_STEP, a="2026-12-12T10:03:00Z", b="2026-12-12T10:04:00Z"),
             step(3, "Upload", a="2026-12-12T10:04:00Z", b="2026-12-12T10:04:00Z")]
    share = m.setup_share([job("f", "success", "2026-12-12T10:00:00Z", steps, "2026-12-12T10:04:00Z")])
    return abs(share - 0.75) < 1e-9 and m.setup_share([]) is None


def case_pushes_flag():
    """must-fail: 6 pushes per green (or 6 reds, no green) is flagged; 5 per green is not."""
    def runs(branch, n, greens):
        return [{"event": "push", "status": "completed", "head_branch": branch,
                 "conclusion": "success" if i < greens else "failure"} for i in range(n)]
    p = m.pushes_per_green(runs("a", 6, 1) + runs("b", 5, 1) + runs("c", 6, 0) + runs("d", 3, 0)
                           + [{"event": "workflow_dispatch", "status": "completed", "head_branch": "b",
                               "conclusion": "failure"}])
    return p["a"][3] and not p["b"][3] and p["c"][3] and p["c"][2] is None and not p["d"][3] and p["b"][0] == 5


def case_strict():
    """must-fail: PASS falling, or baseline rows growing, is FAIL; unreadable is unknown, never ok."""
    log = ("x\nSTRICT-GATE rows=155 pass=40 baseline=100 regressed=0 filter=\n"
           "STRICT-GATE rows=155 pass=41 baseline=99 regressed=0 filter=\n")
    cur = m.strict_numbers(log)
    prev = {"rows": 155, "pass": 40, "baseline": 100}
    return (cur == {"rows": 155, "pass": 41, "baseline": 99}
            and m.strict_verdict(cur, prev) == "ok"
            and m.strict_verdict(dict(cur, **{"pass": 39}), prev) == "FAIL"
            and m.strict_verdict(dict(cur, baseline=101), prev) == "FAIL"
            and m.strict_verdict(None, prev) == "unknown" and m.strict_numbers("nothing") is None)


def case_unread_never_top():
    rows = [{"workflow": "w", "job": "j", "step": "s", "class": "unread"}] * 5 + [
        {"workflow": "w", "job": "j", "step": "s", "class": "assert"}]
    _, by_class = m.failure_table(rows)
    _, line, _ = m.render({"failures": rows, "focused_per_day": {}, "pushes": {}, "setup_share": None,
                           "focused_today": 0, "strict": {"cur": None, "prev": None, "runs": []}})
    return (m.top_class(by_class) == "assert" and m.top_class([("unread", 3)]) == "-"
            and "unread=5 top=assert" in line)


def case_strict_filtered_ignored():
    """A filtered dispatch's partial STRICT-GATE line is not a strict count."""
    full = "STRICT-GATE rows=155 pass=40 baseline=100 regressed=0 missing=0 new_fail=0 raised=0 held=0 pass_dropped=0 filter="
    part = full.replace("rows=155 pass=40", "rows=2 pass=1") + "Legends,Waterfall"
    return m.strict_numbers(full)["pass"] == 40 and m.strict_numbers(part) is None


def case_list_cap_fails():
    """r1 #1 must-fail: a day the list API truncates (1000 cap) raises instead of undercounting."""
    try:
        m.check_complete(1000, 1533, "batch-boot.yml 2026-12-11")
        return False
    except RuntimeError as ex:
        m.check_complete(200, 200, "ok day")
        return "1000 of 1533" in str(ex)


def case_inspect_caps():
    """r1 #2: only the newest JOBS_CAP failures cost a jobs call and LOG_CAP of those a log read; the
    rest are planned as unread, never dropped."""
    plan = m.inspect_plan(list(range(10)), jobs_cap=4, logs_cap=2)
    return (len(plan) == 10 and [p[1] for p in plan] == [True] * 4 + [False] * 6
            and [p[2] for p in plan] == [True] * 2 + [False] * 8
            and m.inspect_plan(list(range(3)), 4, 9)[2] == (2, True, True))


def case_real_failure_before_cancelled():
    """Manager: a cancelled job that started first is not the first failure when another job failed."""
    jobs = [job("full / (1)", "cancelled", "2026-12-12T10:00:00Z", [step(1, "Run", "cancelled")]),
            job("boot", "failure", "2026-12-12T10:01:00Z", [step(3, "Spec lint", "failure")])]
    j, s = m.first_failure(jobs)
    return j["name"] == "boot" and s["name"] == "Spec lint"


def case_classify_setup_and_task_failed():
    """r1 #5: a setup step whose log shows a failed Gradle task is setup; a non-test task failure is
    not an assertion."""
    return (m.classify("Set up RS Mod (game cache)", "> Task :tools:packCache FAILED") == "setup"
            # r2 #1 must-fail: setup runs gradlew install (first api/engine compile); a Kotlin break is compile
            and m.classify("Set up RS Mod (game cache)", "e: file:///x/Foo.kt:3:1 Unresolved reference") == "compile"
            and m.classify("Build server install", "> Task :server:app:installDist FAILED") == "other"
            and m.classify("Run focused tests", "FooTest > bar() FAILED\r") == "assert"
            # Actions log lines carry a timestamp ending in Z: "...Z > Task :x FAILED" is not a test.
            and m.classify("Affected integration tests",
                           "2026-12-12T08:09:27.29Z > Task :content:quests:integration FAILED") == "other")


def case_render_cancelled_and_calls():
    base = {"failures": [], "focused_per_day": {}, "pushes": {}, "setup_share": None, "focused_today": 0,
            "cancelled": {"Batch boot": 7, "Focused integration": 2}, "api_calls": 321,
            "strict": {"cur": None, "prev": None, "runs": []}}
    md, line, _ = m.render(base)
    return "cancelled_7d=9 api_calls=321" in line and "Batch boot 7" in md and "failed_7d=0" in line


def case_render_exit():
    base = {"failures": [], "focused_per_day": {"2026-12-12": 1}, "pushes": {}, "setup_share": None,
            "focused_today": 1, "strict": {"cur": {"pass": 39, "baseline": 100}, "prev": {"pass": 40, "baseline": 100}, "runs": [1, 2]}}
    _, line, verdict = m.render(base)
    ok_m = dict(base, strict={"cur": None, "prev": None, "runs": []})
    _, line2, v2 = m.render(ok_m)
    return verdict == "FAIL" and "strict=FAIL" in line and line.startswith("METRICS-CI failed_7d=0") and v2 == "unknown"


def _dead_log(fn):
    """Run fn with gh_logs refusing every job log as gh 2.107.0 did (3.2b, 12-24); fakes restored after."""
    real = (m.gh_logs.job_log, m.gh_json, m.jobs_of)

    def dead(repo, job_id, **kw):
        raise m.gh_logs.GhLogError(f"gh api .../jobs/{job_id}/logs: rc 1: the response contains terminal escape sequences")
    m.gh_logs.job_log = dead
    try:
        return fn()
    finally:
        m.gh_logs.job_log, m.gh_json, m.jobs_of = real


def case_unreadable_log_is_unread():
    def body():
        before = m.CALLS[0]
        return m.job_text(77) is None and m.CALLS[0] == before + 1
    return _dead_log(body)


def case_unreadable_strict_gate_raises():
    def body():
        m.gh_json = lambda path, paginate=True: [{"workflow_runs": [{"id": 5}]}]
        m.jobs_of = lambda rid: [{"id": 51, "name": "strict", "steps": [{"name": "Strict progress gate"}]}]
        try:
            m.strict_latest_two()
        except RuntimeError as e:
            return "strict gate log unreadable (run 5)" in str(e)
        return False
    return _dead_log(body)


CASES = [
    ("a job log gh can't give: None (the row says unread), the call counted", case_unreadable_log_is_unread),
    ("must fail: the strict gate's log unreadable: the metrics run stops red", case_unreadable_strict_gate_raises),
    ("first failing step: earliest job, lowest step number", case_first_failure_earliest),
    ("first failing step: none; a cancelled job with no failing step", case_first_failure_none_and_cancelled),
    ("classify: compile / assert / setup / other", case_classify),
    ("failure table: top class and step counts", case_failure_table_top),
    ("Focused per day, every day present; the 7-day >100 trigger", case_per_day_and_trigger),
    ("setup share: seconds before the test step over the job", case_setup_share),
    ("fail: pushes per green above 5 (or no green after 6) flagged", case_pushes_flag),
    ("fail: strict PASS falls or rows grow; unreadable is unknown", case_strict),
    ("render: summary line and the strict exit verdict", case_render_exit),
    ("unread logs are counted, never the top class", case_unread_never_top),
    ("strict: a filtered dispatch's partial line is ignored", case_strict_filtered_ignored),
    ("fail: a day truncated by the 1000-run list cap", case_list_cap_fails),
    ("API budget: jobs and log reads capped, the rest planned unread", case_inspect_caps),
    ("first failure: a real failure before an earlier cancelled job", case_real_failure_before_cancelled),
    ("classify: setup name wins; a non-test task failure is not assert", case_classify_setup_and_task_failed),
    ("render: cancelled runs and API calls reported", case_render_cancelled_and_calls),
]


def main():
    ok = 0
    for name, fn in CASES:
        try:
            res = bool(fn())
        except Exception as ex:  # a crash is a failed case
            res = False
            name += f"  [{type(ex).__name__}: {ex}]"
        ok += res
        print(f"{'ok  ' if res else 'FAIL'} {name}")
    print(f"METRICS-CI-FIXTURES cases={len(CASES)} ok={ok}")
    return 0 if ok == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
