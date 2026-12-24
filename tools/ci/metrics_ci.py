#!/usr/bin/env python3
"""CI metrics from the Actions API (v8 §4 M1, the "Scheduled workflow" and "Nightly log" rows).

Run daily by .github/workflows/metrics.yml (and by hand: `python3 -I tools/ci/metrics_ci.py`, needs gh).
Reports, to stdout and $GITHUB_STEP_SUMMARY, and as JSON to --out FILE:
  1 failed runs (Batch boot, Focused integration; 7 days) by first failing job/step, each classed
    compile / assert / setup / other from the step and its log; the top class gets the next tooling slot
  2 Focused runs per completed UTC day (the 7 before today) and the setup share (seconds before
    "Run focused tests" over the job); TRIGGER when each of those 7 days had more than 100 (v8 §5.2)
  Runs are listed one UTC day per query (the list API caps a query at 1000); a truncated day fails.
  Cancelled runs are counted apart (bumped runs are not faults).
  3 pushes per green run, per branch (push runs of Batch boot, last 24 h); FOCUSED-FIRST above 5
  4 strict: PASS count and baseline rows from the two newest completed Strict quests runs on main
    whose gate printed a full (unfiltered) STRICT-GATE line; FAIL when PASS fell or baseline rows
    grew; unknown until two such runs exist
The newest JOBS_CAP failed runs are inspected (jobs) and LOG_CAP of them have their failing job's log
read; the rest are classed `unread` (counted, never the top class). That keeps a run under the
GITHUB_TOKEN budget of 1000 API calls an hour.
Not here: escapes and the undeployed-merge age (tools/rail/metrics_local.py, laptop data); V3's
first-run reds (the grader's own record).

Exit 1 when the strict numbers fail, or when the API cannot be read (a metric that could not be read is
never reported as fine); every other flag is a report. Summary line:
  METRICS-CI failed_7d=N unread=U top=<class> focused_today=N trigger=0|1 setup_share=P pushes_flagged=N
             strict_pass=P strict_prev=Q strict_rows=B strict_rows_prev=C strict=ok|FAIL|unknown
             cancelled_7d=N api_calls=N
Pure functions take parsed API JSON; tools/ci/metrics_ci_test.py pins them in Batch boot.
"""
import json
import os
import re
import subprocess
import sys
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gh_logs  # noqa: E402

REPO = os.environ.get("GITHUB_REPOSITORY") or "theryanct/rsmod"
WATCHED = {"batch-boot.yml": "Batch boot", "focused-integ.yml": "Focused integration"}
FOCUSED_RUN_STEP = "Run focused tests"
SETUP_HINTS = ("set up", "checkout", "keep ephemeral", "scope")
TRIGGER_PER_DAY, TRIGGER_DAYS = 100, 7
PUSHES_PER_GREEN = 5
STRICT_RX = re.compile(r"STRICT-GATE rows=(\d+) pass=(\d+) baseline=(\d+)\b.*?filter=(\S*)")
STRICT_SCAN = 10  # newest completed main runs searched for two full (unfiltered) STRICT-GATE lines
JOBS_CAP = 400  # newest failed runs whose jobs are read (one call each)
LOG_CAP = 150  # of those, failed-job logs read (one call each)
SETUP_SAMPLE = 20  # completed Focused runs sampled for the setup share
# Budget: about 16 run-list pages + JOBS_CAP + LOG_CAP + SETUP_SAMPLE + ~21 strict calls < 700 of the
# token's 1000 per hour; the summary prints api_calls.


def ts(s):
    return datetime.fromisoformat(s.replace("Z", "+00:00")) if s else None


# ---- pure ----------------------------------------------------------------------------------------

def first_failure(jobs):
    """(job, step) of the earliest failing step in a run's jobs, or (job, None) for a job that failed
    without a failing step (cancelled, timed out), or (None, None) when nothing failed."""
    # A real failure first; a cancelled job (bumped, or cancelled because another job failed) only
    # when nothing failed outright.
    failed = [j for j in jobs if j.get("conclusion") in ("failure", "timed_out")] or \
        [j for j in jobs if j.get("conclusion") == "cancelled"]
    failed.sort(key=lambda j: j.get("started_at") or "")
    for j in failed:
        steps = [s for s in j.get("steps") or [] if s.get("conclusion") == "failure"]
        steps.sort(key=lambda s: s.get("number", 0))
        if steps:
            return j, steps[0]
    return (failed[0], None) if failed else (None, None)


COMPILE_RX = re.compile(r"(^|\s)e: (file:|/|[A-Za-z]:)|Compilation error|compileKotlin.*FAILED|"
                        r"Execution failed for task '[^']*compile", re.M)
# Test failures only: a Gradle test line ("FooTest > bar() FAILED") or the test task summary; not any
# "> Task :x:y FAILED" (a pack or install task failing is not an assertion).
ASSERT_RX = re.compile(r"\d+ tests? completed, \d+ failed|There were failing tests|AssertionError|"
                       r"AssertionFailedError|expected:<|\w*(Test|Tests|IT)\w* > .+ FAILED\s*$", re.M)


def classify(step_name, log):
    """compile / setup / assert / other for one failing step. Compile first: the setup action runs
    `gradlew install`, the first compile of api/ and engine/, so a Kotlin break there is compile."""
    name = (step_name or "").lower()
    if COMPILE_RX.search(log or ""):
        return "compile"
    if any(h in name for h in SETUP_HINTS):
        return "setup"
    if ASSERT_RX.search(log or ""):
        return "assert"
    return "other"


def failure_table(rows):
    """rows: [{"workflow", "job", "step", "class"}] -> (counts by (workflow, job/step, class) desc,
    counts by class desc)."""
    by_step, by_class = {}, {}
    for r in rows:
        where = "(not inspected)" if r["job"] is None else f"{r['job']} / {r['step'] or '(no failing step)'}"
        k = (r["workflow"], where, r["class"])
        by_step[k] = by_step.get(k, 0) + 1
        by_class[r["class"]] = by_class.get(r["class"], 0) + 1
    return (sorted(by_step.items(), key=lambda kv: (-kv[1], kv[0])),
            sorted(by_class.items(), key=lambda kv: (-kv[1], kv[0])))


def top_class(by_class):
    """The most frequent class among failures whose log was read ("unread" never wins)."""
    return next((c for c, _ in by_class if c != "unread"), "-")


def per_day(runs, now, days):
    """{YYYY-MM-DD: count} of runs created in the last `days` UTC days, every day present."""
    out = {(now - timedelta(days=d)).strftime("%Y-%m-%d"): 0 for d in range(days)}
    for r in runs:
        day = (r.get("created_at") or "")[:10]
        if day in out:
            out[day] += 1
    return dict(sorted(out.items()))


def trigger(days_counts):
    """The §5.2 trigger: TRIGGER_DAYS full days, each above TRIGGER_PER_DAY."""
    vals = list(days_counts.values())
    return len(vals) >= TRIGGER_DAYS and all(v > TRIGGER_PER_DAY for v in vals[-TRIGGER_DAYS:])


def setup_share(jobs):
    """Seconds spent before FOCUSED_RUN_STEP over the jobs' total seconds (None when unreadable)."""
    setup = total = 0.0
    for j in jobs:
        a, b = ts(j.get("started_at")), ts(j.get("completed_at"))
        if not a or not b:
            continue
        total += (b - a).total_seconds()
        for s in j.get("steps") or []:
            if s.get("name") == FOCUSED_RUN_STEP:
                break
            sa, sb = ts(s.get("started_at")), ts(s.get("completed_at"))
            if sa and sb:
                setup += (sb - sa).total_seconds()
    return None if total <= 0 else setup / total


def pushes_per_green(runs):
    """{branch: (runs, greens, ratio or None, flagged)} over push runs; ratio None when no green.
    Flagged when runs/greens > PUSHES_PER_GREEN, or no green after more than that many runs."""
    out = {}
    for r in runs:
        if r.get("event") != "push" or r.get("status") != "completed":
            continue
        n, g = out.get(r.get("head_branch"), (0, 0))
        out[r.get("head_branch")] = (n + 1, g + (r.get("conclusion") == "success"))
    res = {}
    for b, (n, g) in sorted(out.items()):
        ratio = n / g if g else None
        res[b] = (n, g, ratio, (ratio is None and n > PUSHES_PER_GREEN) or (ratio is not None and ratio > PUSHES_PER_GREEN))
    return res


def strict_numbers(log):
    """The last full-run STRICT-GATE line of a gate log; a filtered run (partial rows) gives None."""
    m = None
    for m in STRICT_RX.finditer(log or ""):
        pass
    if m is None or m.group(4):
        return None
    return {"rows": int(m.group(1)), "pass": int(m.group(2)), "baseline": int(m.group(3))}


def strict_verdict(cur, prev):
    """ok / FAIL / unknown: PASS must not fall and baseline rows must not grow."""
    if cur is None or prev is None:
        return "unknown"
    if cur["pass"] < prev["pass"] or cur["baseline"] > prev["baseline"]:
        return "FAIL"
    return "ok"


# ---- I/O -----------------------------------------------------------------------------------------

CALLS = [0]  # API calls this run (GITHUB_TOKEN: 1000 / hour / repo)


def gh_json(path, paginate=True):
    CALLS[0] += 1
    r = subprocess.run(["gh", "api"] + (["--paginate"] if paginate else []) + [path], capture_output=True,
                       text=True, encoding="utf-8", errors="replace")
    if r.returncode != 0:
        raise RuntimeError(f"gh api {path}: {r.stderr.strip()[:200]}")
    # --paginate concatenates JSON documents; split them.
    docs, dec, s, i = [], json.JSONDecoder(), r.stdout.strip(), 0
    while i < len(s):
        doc, i = dec.raw_decode(s, i)
        docs.append(doc)
        while i < len(s) and s[i].isspace():
            i += 1
    CALLS[0] += max(len(docs) - 1, 0)  # --paginate: one call per page
    return docs


def gh_text(path):
    CALLS[0] += 1
    r = subprocess.run(["gh", "api", path], capture_output=True, text=True, encoding="utf-8", errors="replace")
    return r.stdout if r.returncode == 0 else None


def job_text(job_id):
    """A job's log, or None when it can't be read (as gh_text: the row says unread)."""
    CALLS[0] += 1
    try:
        return gh_logs.job_log(REPO, job_id)
    except gh_logs.GhLogError:
        return None


def runs_on_day(workflow, day):
    """Every run created on one UTC day. The list API returns at most 1000 per query, so the query is
    per day, and a day it truncates fails the run (a count that silently drops runs is never reported)."""
    docs = gh_json(f"repos/{REPO}/actions/workflows/{workflow}/runs?per_page=100&created={day}")
    # Dedupe by id: today's pages can shift while runs are being created.
    runs = list({r["id"]: r for d in docs for r in d.get("workflow_runs", [])}.values())
    total = max((d.get("total_count", 0) for d in docs), default=0)
    check_complete(len(runs), total, f"{workflow} {day}")
    return runs


def check_complete(got, total, what):
    if got < total:
        raise RuntimeError(f"{what}: the API returned {got} of {total} runs (list cap); metrics would undercount")


def jobs_of(run_id):
    return [j for d in gh_json(f"repos/{REPO}/actions/runs/{run_id}/jobs?per_page=100") for j in d.get("jobs", [])]


def inspect_plan(failed, jobs_cap, logs_cap):
    """Newest first: the first jobs_cap failed runs get a jobs call, the first logs_cap of those a log
    read. -> [(run, inspect_jobs, read_log)]. The rest are counted as `unread`, never dropped."""
    return [(r, i < jobs_cap, i < min(logs_cap, jobs_cap)) for i, r in enumerate(failed)]


def collect(now):
    days = [(now - timedelta(days=d)).strftime("%Y-%m-%d") for d in range(8)]  # today + 7 full days
    day_ago = now - timedelta(hours=24)
    out, rows, cancelled = {}, [], {}
    focused_runs, failed = [], []
    for wf, label in WATCHED.items():
        runs = [r for d in days for r in runs_on_day(wf, d)]
        week = [r for r in runs if (r.get("created_at") or "")[:10] in days[:7]]  # rolling: today + 6
        if wf == "focused-integ.yml":
            focused_runs = runs
        cancelled[label] = sum(1 for r in week if r.get("conclusion") == "cancelled")
        failed += [(label, r) for r in week if r.get("conclusion") == "failure"]
        if wf == "batch-boot.yml":
            recent = [r for r in runs if ts(r.get("created_at")) and ts(r["created_at"]) >= day_ago]
            out["pushes"] = pushes_per_green(recent)
    failed.sort(key=lambda lr: lr[1].get("created_at") or "", reverse=True)
    for (label, r), (_, jobs_ok, log_ok) in zip(failed, inspect_plan([r for _, r in failed], JOBS_CAP, LOG_CAP)):
        row = {"workflow": label, "job": None, "step": None, "class": "unread", "run": r["id"],
               "created_at": r.get("created_at")}
        if jobs_ok:
            job, step = first_failure(jobs_of(r["id"]))
            row.update(job=job and job.get("name"), step=step and step.get("name"))
            if job is not None and step is not None and log_ok:
                log = job_text(job['id'])
                if log is not None:
                    row["class"] = classify(step.get("name"), log[-200_000:])
            elif step is None:
                row["class"] = "other"  # timed out, or no failed job at all
                if job is None:
                    row["job"] = "(no failed job)"
        rows.append(row)
    out["failures"] = rows
    out["cancelled"] = cancelled
    out["focused_per_day"] = per_day(focused_runs, now - timedelta(days=1), 7)  # 7 completed days
    out["focused_today"] = sum(1 for r in focused_runs if (r.get("created_at") or "")[:10] == days[0])
    sample = [r for r in focused_runs if r.get("status") == "completed"][:SETUP_SAMPLE]
    out["setup_share"] = setup_share([j for r in sample for j in jobs_of(r["id"])])
    out["strict"] = strict_latest_two()
    out["api_calls"] = CALLS[0]
    return out


def strict_latest_two():
    """The two newest completed main Strict quests runs whose gate printed a full STRICT-GATE line
    (older runs predate the gate; filtered dispatches are partial)."""
    runs = [r for d in gh_json(f"repos/{REPO}/actions/workflows/strict-quests.yml/runs?branch=main&status=completed&per_page={STRICT_SCAN}",
                               paginate=False)
            for r in d.get("workflow_runs", [])][:STRICT_SCAN]
    found = []
    for r in runs:
        gate = next((j for j in jobs_of(r["id"]) if any(s.get("name") == "Strict progress gate" for s in j.get("steps") or [])), None)
        if gate is None:
            continue  # older runs predate the gate
        log = job_text(gate['id'])
        if log is None:
            raise RuntimeError(f"strict gate log unreadable (run {r['id']})")
        nums = strict_numbers(log)
        if nums:
            found.append((r["id"], nums))
        if len(found) == 2:
            break
    return {"cur": found[0][1] if found else None, "prev": found[1][1] if len(found) > 1 else None,
            "runs": [i for i, _ in found], "scanned": len(runs)}


def render(m):
    by_step, by_class = failure_table(m["failures"])
    top = top_class(by_class)
    trig = trigger(m["focused_per_day"])
    flagged = [b for b, v in m["pushes"].items() if v[3]]
    s = m["strict"]
    verdict = strict_verdict(s["cur"], s["prev"])
    share = m["setup_share"]
    md = ["## CI metrics (v8 M1)", "",
          f"### Failed runs, 7 days: {len(m['failures'])} (top class: **{top}**, gets the next tooling slot; "
          f"the newest {JOBS_CAP} are inspected and {LOG_CAP} logs read, the rest are `unread`)", "",
          "Cancelled runs (bumped by the lane rule or by hand; not faults): "
          + (", ".join(f"{w} {n}" for w, n in m.get("cancelled", {}).items()) or "-"), "",
          "| class | runs |", "|---|---|"] + [f"| {c} | {n} |" for c, n in by_class] + [
          "", "| workflow | first failing job / step | class | runs |", "|---|---|---|---|"] + [
          f"| {w} | {st} | {c} | {n} |" for (w, st, c), n in by_step[:25]] + [
          "", f"### Focused runs per completed day (trigger: {TRIGGER_DAYS} days above {TRIGGER_PER_DAY}; "
              f"today so far {m['focused_today']}): "
              f"{'**TRIGGER**' if trig else 'no'}; setup share {'-' if share is None else f'{share:.0%}'}", "",
          "| day | runs |", "|---|---|"] + [f"| {d} | {n} |" for d, n in m["focused_per_day"].items()] + [
          "", f"### Pushes per green run, Batch boot, 24 h (above {PUSHES_PER_GREEN}: Focused-first)", "",
          "| branch | runs | green | per green | |", "|---|---|---|---|---|"] + [
          f"| {b} | {n} | {g} | {'-' if r is None else f'{r:.1f}'} | {'**FOCUSED-FIRST**' if f else ''} |"
          for b, (n, g, r, f) in m["pushes"].items()] + [
          "", f"### Strict (runs {', '.join(map(str, s['runs'])) or '-'}): **{verdict}**", "",
          f"PASS {s['cur'] and s['cur']['pass']} (previous {s['prev'] and s['prev']['pass']}); "
          f"baseline rows {s['cur'] and s['cur']['baseline']} (previous {s['prev'] and s['prev']['baseline']}). "
          "PASS must not fall; rows only shrink."]
    unread = sum(n for c, n in by_class if c == "unread")
    line = (f"METRICS-CI failed_7d={len(m['failures'])} unread={unread} top={top} focused_today={m['focused_today']} "
            f"trigger={int(trig)} setup_share={'-' if share is None else f'{share:.2f}'} "
            f"pushes_flagged={len(flagged)} strict_pass={s['cur'] and s['cur']['pass']} "
            f"strict_prev={s['prev'] and s['prev']['pass']} strict_rows={s['cur'] and s['cur']['baseline']} "
            f"strict_rows_prev={s['prev'] and s['prev']['baseline']} strict={verdict} "
            f"cancelled_7d={sum(m.get('cancelled', {}).values())} api_calls={m.get('api_calls', '-')}")
    return "\n".join(md) + "\n", line, verdict


def main(argv):
    now = datetime.now(timezone.utc)
    try:
        m = collect(now)
    except (RuntimeError, ValueError, KeyError) as ex:
        print(f"METRICS-CI FAIL cannot read the Actions API: {ex}")
        return 1
    md, line, verdict = render(m)
    print(md)
    print(line)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as f:
            f.write(md)
    if "--out" in argv:
        with open(argv[argv.index("--out") + 1], "w", encoding="utf-8") as f:
            json.dump(m, f, indent=1, default=str)
    return 1 if verdict == "FAIL" else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
