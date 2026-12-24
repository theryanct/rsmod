#!/usr/bin/env python3
"""The REUSED-STATIC / REUSED-BOOTSTATIC / REUSED-UNIT lines of a Batch boot run (12-24, tool release (E)): one reader,
used by verify.py (at the merge) and release_count.py (the release-count status), so both judge a reused check alike.

Batch boot's job `reused` prints, only for a check it skipped because GitHub already proved it on the same tree:
    REUSED-STATIC run=<id> job=<job id> sha=<40 hex> tree=<40 hex> source=focused-integ.yml:static
    REUSE-TWIN <CHECK> none: <why>        (nothing reused for that check)
`sha` is the source run's head, `tree` this run's own tree, which must equal the source's.

check(...) refuses (every problem listed, never only the first):
  1. a line that isn't exactly the format (the script's echo line `run=$RUN`, a non-digit id, a sha/tree not 40 hex);
  2. a line from any job but `reused`;
  3. two lines of one kind naming different runs (the same line twice counts once);
  4. a source outside the kind's allowed list;
  5. a tree that isn't this run's own tree;
  6. a source run that isn't completed+success now, a source job that isn't success, isn't that run's, or isn't the
     named job; a source run of another workflow file or another head sha; a twin that can't be looked up;
  7. a skipped base/static, base/unit or boot-static with no line;
  8. a line for a check whose own job is not listed exactly once, as skipped (it ran, or this run has no such job:
     one check, two claims, or a claim for nothing; 3.2 review S2);
  9. (3.2 review S1, S3) a twin that does not prove from its own job log that the work ran: a UNIT twin needs a
     `BASE-EVIDENCE [unit ]testcases=N` line, N at least min_units (1805, the release count's limit), a BOOTSTATIC
     twin a `FOCUSED-BOOT-STATIC N/N green` line (N > 0); each a whole line, never an echoed script line. A twin
     run started by `pull_request` is refused: it builds the PR's merge ref, not the head whose tree it reports;
  and any line at all when R's message says `Real-Run:`.
"""
import re

MIN_UNITS = 1805  # release_evidence.py --min-units: the fewest unit testcases a full unit run has
STAMP_RX = re.compile(r"^\ufeff?(?:\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?Z )?")
UNITS_LINE = re.compile(r"BASE-EVIDENCE (?:unit )?testcases=(\d+)\s*")
# What the one BOOTSTATIC source prints (base_checks.py boot-static, focused-integ.yml's boot-static job): ran/planned.
STATIC_LINE = re.compile(r"FOCUSED-BOOT-STATIC (\d+)/(\d+) (green|RED)\s*")


def proof(kind, log, min_units=MIN_UNITS):
    """[problems] of a twin job's own log (text) for what its kind claims; [] when it proves it."""
    if kind == "STATIC":
        return []
    if log is None:
        return ["its job log can't be read"]
    lines = [STAMP_RX.sub("", x, count=1) for x in log.splitlines()]
    if kind == "UNIT":
        n = [int(m.group(1)) for x in lines for m in [UNITS_LINE.fullmatch(x)] if m]
        if not n:
            return ["its log has no 'BASE-EVIDENCE testcases=' line (no unit test proven to have run)"]
        if len(n) > 1:
            return [f"its log has {len(n)} 'BASE-EVIDENCE testcases=' lines"]
        return [f"{n[0]} unit testcases, fewer than {min_units}"] if n[0] < min_units else []
    s = [m.groups() for x in lines for m in [STATIC_LINE.fullmatch(x)] if m]
    if len(s) != 1:
        return [f"its log has {len(s)} 'FOCUSED-BOOT-STATIC' lines, not one"]
    ran, planned, word = int(s[0][0]), int(s[0][1]), s[0][2]
    return [] if planned > 0 and ran == planned and word == "green" else [f"FOCUSED-BOOT-STATIC {ran}/{planned} {word}"]

KINDS = {  # kind -> (this run's job it stands for, allowed sources "file:job")
    "STATIC": ("base / static", ("focused-integ.yml:static", "batch-boot.yml:base / static")),
    "BOOTSTATIC": ("boot-static", ("focused-integ.yml:boot-static",)),
    # 12-24 (manager + W1): core-ci `build` is no UNIT twin (its pull_request run builds a merge ref and prints no count)
    "UNIT": ("base / unit", ("batch-boot.yml:base / unit",)),
}
JOB = "reused"
LINE_RX = re.compile(r"REUSED-(STATIC|BOOTSTATIC|UNIT) run=(\d+) job=(\d+) sha=([0-9a-f]{40}) tree=([0-9a-f]{40}) "
                     r"source=(.+)")
START_RX = re.compile(r"REUSED-(STATIC|BOOTSTATIC|UNIT)\b")
NONE_RX = re.compile(r"REUSE-TWIN (STATIC|BOOTSTATIC|UNIT) none: \S")


def lines_of(log):
    """The REUSED-* / REUSE-TWIN lines of a log [(job, text)], stripped: [(job, text)]."""
    return [(j, t.strip()) for j, t in log if START_RX.match(t.strip()) or t.strip().startswith("REUSE-TWIN ")]


def check(log, jobs, own_tree, real_run, lookup, min_units=MIN_UNITS):
    """log: [(job, text)] of the run; jobs: [(name, conclusion)]; own_tree: this run's tree (from GitHub);
    real_run: R's message has `Real-Run:`; lookup(run_id, job_id) -> {"run": {status, conclusion, path, head_sha, tree,
    event}, "job": {run_id, name, status, conclusion}, "log": the job's log text or None} or None (unreadable).
    -> (ok, problems, twins {kind: {run, job, sha, tree, source}}, said [evidence lines])."""
    problems, said, twins = [], [], {}
    seen = lines_of(log)
    if real_run and any(START_RX.match(t) for _, t in seen):
        problems.append("R says Real-Run:, but the run reused checks")
    for j, t in seen:
        said.append(f"{j}: {t}")
        if t.startswith("REUSE-TWIN "):
            if j != JOB or not NONE_RX.match(t):
                problems.append(f"not a REUSE-TWIN line of job {JOB}: {j}: {t[:120]}")
            continue
        m = LINE_RX.fullmatch(t)
        if not m:
            problems.append(f"not a REUSED line (the format exactly): {t[:120]}")
            continue
        if j != JOB:
            problems.append(f"a REUSED line from job {j!r}, not {JOB!r}: {t[:120]}")
            continue
        kind, run, job, sha, tree, source = m.groups()
        got = {"run": int(run), "job": int(job), "sha": sha, "tree": tree, "source": source}
        if kind in twins and twins[kind] != got:
            problems.append(f"two REUSED-{kind} lines name different twins: run {twins[kind]['run']} and run {run}")
            continue
        twins[kind] = got
    by_name = {}
    for n, c in jobs:
        by_name.setdefault(n, []).append(c)
    for kind, (own, allowed) in KINDS.items():
        mine = by_name.get(own, [])
        t = twins.get(kind)
        if t is None:
            if "skipped" in mine:
                problems.append(f"{own} was skipped with no REUSED-{kind} line")
            continue
        if mine != ["skipped"]:
            problems.append(f"REUSED-{kind} names run {t['run']}, but {own} is {mine or 'not a job of this run'} "
                            "here (needs exactly one, skipped)")
        if t["source"] not in allowed:
            problems.append(f"REUSED-{kind} source {t['source']} is not one of {list(allowed)}")
            continue
        if t["tree"] != own_tree:
            problems.append(f"REUSED-{kind} tree {t['tree'][:9]} is not this run's tree {str(own_tree)[:9]}")
        try:
            got = lookup(t["run"], t["job"])
        except Exception as e:  # noqa: BLE001 - any failure to read is a refusal, never a pass
            got, err = None, e
        else:
            err = None
        if not got:
            problems.append(f"REUSED-{kind}: run {t['run']} job {t['job']} can't be read" + (f": {err}" if err else ""))
            continue
        r, jb = got.get("run") or {}, got.get("job") or {}
        wf, _, jname = t["source"].partition(":")
        said.append(f"twin {kind}: run {t['run']} {r} job {t['job']} {jb}")
        if r.get("path") != f".github/workflows/{wf}":
            problems.append(f"REUSED-{kind}: run {t['run']} is {r.get('path')}, not {wf}")
        if r.get("status") != "completed" or r.get("conclusion") != "success":
            problems.append(f"REUSED-{kind}: run {t['run']} is {r.get('status')}/{r.get('conclusion')}, not completed/success")
        if r.get("head_sha") != t["sha"]:
            problems.append(f"REUSED-{kind}: run {t['run']} is on {str(r.get('head_sha'))[:9]}, not {t['sha'][:9]}")
        if r.get("tree") != t["tree"]:
            problems.append(f"REUSED-{kind}: run {t['run']}'s tree is {str(r.get('tree'))[:9]}, not {t['tree'][:9]}")
        if jb.get("run_id") != t["run"] or jb.get("name") != jname:
            problems.append(f"REUSED-{kind}: job {t['job']} is {jb.get('name')!r} of run {jb.get('run_id')}, "
                            f"not {jname!r} of run {t['run']}")
        if jb.get("status") != "completed" or jb.get("conclusion") != "success":
            problems.append(f"REUSED-{kind}: job {t['job']} is {jb.get('status')}/{jb.get('conclusion')}, not success")
        if r.get("event") in (None, "pull_request", "pull_request_target"):
            problems.append(f"REUSED-{kind}: run {t['run']} was started by {r.get('event')!r} (it builds a merge ref)")
        problems += [f"REUSED-{kind}: job {t['job']}: {p}" for p in proof(kind, got.get("log"), min_units)]
    return not problems, problems, twins, said


def as_success(jobs, twins):
    """The run's jobs with each skipped check that a twin proved (check() passed) as success, for the rows that ask
    for that job's success. Use only after check() returned ok."""
    stood = {KINDS[k][0] for k in twins}
    return [(n, "success" if n in stood and c == "skipped" else c) for n, c in jobs]


def gh_lookup(api, job_log=None):
    """lookup() over GitHub: api(path) -> parsed JSON; job_log(job id) -> the job's log text or None."""
    def look(run, job):
        r, j = api(f"actions/runs/{run}"), api(f"actions/jobs/{job}")
        return {"run": {"status": r.get("status"), "conclusion": r.get("conclusion"), "path": r.get("path"),
                        "head_sha": r.get("head_sha"), "tree": (r.get("head_commit") or {}).get("tree_id"),
                        "event": r.get("event")},
                "job": {"run_id": j.get("run_id"), "name": j.get("name"), "status": j.get("status"),
                        "conclusion": j.get("conclusion")},
                "log": job_log(job) if job_log else None}
    return look
