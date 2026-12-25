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

THE TWINS LINE CONTRACT (W1 + devops, 12-24; the same text in tools/ci/tree_reuse.py). Every line is read with GitHub's
stamp stripped and compared whole.
1. `REUSED-<STATIC|BOOTSTATIC|UNIT> run=<digits> job=<digits> sha=<40 hex> tree=<40 hex> source=<file>:<job>`: printed
   ONLY by Batch boot's job `reused`, to stdout, one per granted twin, at most one per kind per run (two of a kind: red).
   The job's echoed script line (`echo ...`, in colour) never matches the format, and must not.
2. The unit that stood down, in the same run, latest attempt: STATIC = job `base / static`, UNIT = job `base / unit`,
   each listed exactly once and "skipped" (not cancelled). BOOTSTATIC is no job: job `boot` completed/success, and every
   step named in the RUN's own head commit's tools/ci/boot_checks.txt present in its steps[] and "skipped"; a listed step
   missing, or success or failure, is red.
2b. The writer's side of BOOTSTATIC (W1 + devops, 12-24): scope grants it only when the source run has a
   `LOCAL-CHECK ok rc=0` line for every step named in main's tools/ci/boot_checks.txt UNION the head commit's (R's) own
   copy, so every step the consuming run stands down ran green in the source. Either list unreadable or empty: no twin.
   A step R adds that the source never ran, a step main still lists that R dropped, or a listed step whose source line
   is not ok: no twin.
3. Everything else this script prints about twins starts with `TWIN-`: `TWIN-LOOKUP <CHECK> <run|none>: <why>` (scope,
   stderr) and `TWIN-RECHECK ...` (rail-gate). The reader ignores TWIN-* everywhere and is red on any REUSED-* or
   REUSE-TWIN line outside job `reused`; a run that named no twin prints only TWIN-LOOKUP ... none lines, and passes.
4. The release count: release_evidence.py puts boot.reuse = job `reused`'s REUSED-* lines + the latest attempt's jobs with
   their steps; release_count.py judges them with reuse_lines.check.

The reader asks 2b again (3.4, devops): the BOOTSTATIC source's own log must hold `LOCAL-CHECK ok rc=0 <secs> <name>`, a
whole line, for every name of `boot["union"]` (main's list UNION the head's, given by the caller), and its
FOCUSED-BOOT-STATIC count must cover them. So a twin the writer granted wrongly is still red at the count and the merge.
"""
import re

MIN_UNITS = 1805  # release_evidence.py --min-units: the fewest unit testcases a full unit run has
STAMP_RX = re.compile(r"^\ufeff?(?:\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?Z )?")
UNITS_LINE = re.compile(r"BASE-EVIDENCE (?:unit )?testcases=(\d+)\s*")
# What the one BOOTSTATIC source prints (base_checks.py boot-static, focused-integ.yml's boot-static job): ran/planned.
STATIC_LINE = re.compile(r"FOCUSED-BOOT-STATIC (\d+)/(\d+) (green|RED)\s*")
# local_check.py: one whole line per step that ran green (contract 2b).
OK_LINE = re.compile(r"LOCAL-CHECK ok rc=0 \S+ (.+?)\s*")
BOOT_JOB = "boot"  # BOOTSTATIC stands for steps of this job, never for a job (contract 2)
BOOT_CHECKS = "tools/ci/boot_checks.txt"  # the list of those steps, read at the run's head and at its first parent


def step_names(text):
    """The step names of a boot_checks.txt text (blank lines and # comments left out); [] when None."""
    return [x.strip() for x in (text or "").replace("\r\n", "\n").split("\n") if x.strip() and not x.lstrip().startswith("#")]


def proof(kind, log, min_units=MIN_UNITS, union=None):
    """[problems] of a twin job's own log (text) for what its kind claims; [] when it proves it. union: the names a
    BOOTSTATIC source must each have run green (contract 2b)."""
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
    if not (planned > 0 and ran == planned and word == "green"):
        return [f"FOCUSED-BOOT-STATIC {ran}/{planned} {word}"]
    if not union:
        return ["main's and the head's boot_checks.txt can't be read (contract 2b: no twin)"]
    green = {m.group(1) for x in lines for m in [OK_LINE.fullmatch(x)] if m}
    gone = [n for n in union if n not in green]
    if gone:  # the names first: they say what to fix
        return [f"{len(gone)} step(s) of main's and the head's boot_checks.txt have no LOCAL-CHECK ok line there: "
                f"{', '.join(gone)[:160]}"]
    if ran < len(union):
        return [f"FOCUSED-BOOT-STATIC ran {ran}, fewer than the {len(union)} steps main and the head list"]
    return []

KINDS = {  # kind -> (this run's job it stands for, allowed sources "file:job")
    "STATIC": ("base / static", ("focused-integ.yml:static", "batch-boot.yml:base / static")),
    "BOOTSTATIC": (None, ("focused-integ.yml:boot-static",)),  # no job: steps of job boot (contract 2)
    # 12-24 (manager + W1): core-ci `build` is no UNIT twin (its pull_request run builds a merge ref and prints no count)
    "UNIT": ("base / unit", ("batch-boot.yml:base / unit",)),
}
JOB = "reused"
LINE_RX = re.compile(r"REUSED-(STATIC|BOOTSTATIC|UNIT) run=(\d+) job=(\d+) sha=([0-9a-f]{40}) tree=([0-9a-f]{40}) "
                     r"source=(.+)")
START_RX = re.compile(r"REUSED-(STATIC|BOOTSTATIC|UNIT)\b")
NONE_RX = re.compile(r"REUSE-TWIN (STATIC|BOOTSTATIC|UNIT) none: \S")


def whole(text):
    """A log line as the contract reads it: GitHub's stamp (and a BOM) off the front, line-end whitespace off the back,
    nothing else. An indented line (`  TWINS: REUSED-...`, the env block) or a coloured echo never starts with REUSED."""
    return STAMP_RX.sub("", text or "", count=1).rstrip()


def lines_of(log):
    """The REUSED-* / REUSE-TWIN lines of a log [(job, text)], each read whole: [(job, text)]."""
    return [(j, whole(t)) for j, t in log if START_RX.match(whole(t)) or whole(t).startswith("REUSE-TWIN ")]


def boot_problems(boot):
    """[problems] of the consuming run's job boot for a BOOTSTATIC twin (contract 2). boot = {status, conclusion,
    steps: [(name, conclusion)] of the latest attempt, listed: the run's head commit's boot_checks.txt names}."""
    if not boot:
        return ["job boot and its steps are not given"]
    out = []
    if boot.get("status") != "completed" or boot.get("conclusion") != "success":
        out.append(f"job boot is {boot.get('status')}/{boot.get('conclusion')}, not completed/success")
    listed = boot.get("listed") or []
    if not listed:
        out.append("the head commit's boot_checks.txt can't be read or names no step")
    by = {}
    for n, c in boot.get("steps") or []:
        by.setdefault(n, []).append(c)
    for n in listed:
        if by.get(n) != ["skipped"]:
            out.append(f"boot step {n!r} is {by.get(n) or 'missing'}, not one step, skipped")
    return out


def boot_stood_down(boot):
    """True when job boot finished with every listed step skipped (it stood down its static steps)."""
    if not boot or boot.get("status") != "completed" or not boot.get("listed"):
        return False
    by = {}
    for n, c in boot.get("steps") or []:
        by.setdefault(n, []).append(c)
    return all(by.get(n) == ["skipped"] for n in boot["listed"])


def check(log, jobs, own_tree, real_run, lookup, min_units=MIN_UNITS, boot=None):
    """log: [(job, text)] of the run; jobs: [(name, conclusion)]; own_tree: this run's tree (from GitHub);
    real_run: R's message has `Real-Run:`; lookup(run_id, job_id) -> {"run": {status, conclusion, path, head_sha, tree,
    event}, "job": {run_id, name, status, conclusion}, "log": the job's log text or None} or None (unreadable).
    boot: {status, conclusion, steps [(name, conclusion)], listed [head's boot_checks names], union [main's | head's]}
    of this run's job boot (contract 2, 2b); None when not given (then a BOOTSTATIC line is red).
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
        if kind in twins:  # contract 1: at most one per kind per run, the same line twice too
            problems.append(f"two REUSED-{kind} lines (run {twins[kind]['run']} and run {run}): at most one per kind")
            continue
        twins[kind] = got
    by_name = {}
    for n, c in jobs:
        by_name.setdefault(n, []).append(c)
    for kind, (own, allowed) in KINDS.items():
        mine = by_name.get(own, [])
        t = twins.get(kind)
        if own is None:  # BOOTSTATIC: the steps of job boot
            if t is None:
                if boot_stood_down(boot):
                    problems.append(f"job boot skipped every step of boot_checks.txt with no REUSED-{kind} line")
                continue
            problems += [f"REUSED-{kind}: {p}" for p in boot_problems(boot)]
        elif t is None:
            if "skipped" in mine:
                problems.append(f"{own} was skipped with no REUSED-{kind} line")
            continue
        elif mine != ["skipped"]:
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
        union = (boot or {}).get("union") if kind == "BOOTSTATIC" else None
        problems += [f"REUSED-{kind}: job {t['job']}: {p}" for p in proof(kind, got.get("log"), min_units, union)]
    return not problems, problems, twins, said


def as_success(jobs, twins):
    """The run's jobs with each skipped check that a twin proved (check() passed) as success, for the rows that ask
    for that job's success. Use only after check() returned ok."""
    stood = {KINDS[k][0] for k in twins} - {None}  # BOOTSTATIC flips no job: boot ran, its steps stood down
    return [(n, "success" if n in stood and c == "skipped" else c) for n, c in jobs]


def boot_of(raw_jobs, listed, union):
    """boot for check() from GitHub's job list (latest attempt, steps included): the one job named boot; None when there
    is not exactly one."""
    b = [j for j in raw_jobs or [] if j.get("name") == BOOT_JOB]
    if len(b) != 1:
        return None
    return {"status": b[0].get("status"), "conclusion": b[0].get("conclusion"),
            "steps": [(s.get("name"), s.get("conclusion")) for s in b[0].get("steps") or []],
            "listed": list(listed or []), "union": list(union or [])}


def union_of(main_names, head_names):
    """main's boot_checks names, then the head's new ones; [] when either list is empty (contract 2b: no twin)."""
    if not main_names or not head_names:
        return []
    return list(main_names) + [n for n in head_names if n not in main_names]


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
