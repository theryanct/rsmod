#!/usr/bin/env python3
"""Main's Batch boot reuses the release run of the very same tree (12-23, release-reuse).

After a squash on main whose tree is exactly the tree of a release commit R that Batch boot already ran on integ/**, main's
push run takes that run's boot and base instead of building and booting the same files again. Batch boot's scope asks:

  find <main sha>                 prints reuse=<run id> and reuse_sha=<R>, or reuse= when there is none, and why (stderr).
                                  Never fails the push: without a reuse main boots for itself.
  check <main sha> <run id>       rail-gate, at the end: the same answer again, now. Exit 1 when it is not <run id>.

Reused only when, among Batch boot push runs on integ/** of the last ARTIFACT_DAYS days whose commit has main's tree, the
NEWEST is finished and green (a newer red or unfinished one wins over an older green one), its rail-gate succeeded, its
boot succeeded or it reused an early run itself (job `reused` green, which rail-gate then checked), and it holds
server-install-<R> (the install main's run copies under its own name for the deploy). A tree that differs by one file is
no reuse: both trees are printed. A main commit whose message has a `Real-Run:` line always boots for itself, and so does
any run that is not a push (a dispatch) and every scheduled run. Any GitHub answer that can't be read: no reuse (find) or
red (check).
"""
import base64
import datetime
import json
import os
import re
import subprocess
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gh_logs  # noqa: E402

REPO = "theryanct/rsmod"
WORKFLOW = "batch-boot.yml"
ARTIFACT_DAYS = 3  # server-install-* keeps 3 days
PAGES = 3
REAL_RUN = "Real-Run:"
LINE = "REUSED-TREE"


GH_TIMEOUT = 60  # seconds, one GitHub call


def gh_json(path, run=subprocess.run, raw=False):
    m = re.fullmatch(r"repos/([\w.-]+/[\w.-]+)/actions/jobs/([0-9]+)/logs", path) if raw else None
    if m:  # a job log: the one reader (gh_logs, 12-24); its error is this function's error
        try:
            return gh_logs.job_log(m.group(1), m.group(2), run=run)
        except gh_logs.GhLogError as e:
            raise RuntimeError(f"GitHub said: {path}: {e}") from None
    try:
        r = run(["gh", "api", path], capture_output=True, text=True, timeout=GH_TIMEOUT)
    except subprocess.TimeoutExpired:
        raise RuntimeError(f"GitHub did not answer {path} in {GH_TIMEOUT} s")
    if r.returncode != 0:
        raise RuntimeError(f"GitHub said: {path}: {r.stderr.strip()[:200]}")
    return r.stdout if raw else json.loads(r.stdout)


def commit(sha, api):
    """(tree, message) of a commit."""
    c = api(f"repos/{REPO}/git/commits/{sha}")
    return c["tree"]["sha"], c.get("message", "")


def real_run_asked(message):
    return any(line.strip().startswith(REAL_RUN) for line in message.splitlines())


def integ_runs(api, now, prefixes=("integ/",)):
    since = (now - datetime.timedelta(days=ARTIFACT_DAYS)).strftime("%Y-%m-%dT%H:%M:%SZ")
    out = []
    for page in range(1, PAGES + 1):
        got = api(f"repos/{REPO}/actions/workflows/{WORKFLOW}/runs?event=push&created=%3E%3D{since}&per_page=100&page={page}")
        ws = got.get("workflow_runs", [])
        out += [w for w in ws if str(w.get("head_branch", "")).startswith(prefixes)]
        if page * 100 >= got.get("total_count", 0):
            return out
    raise RuntimeError(f"over {PAGES * 100} Batch boot push runs in {ARTIFACT_DAYS} days")


# PR CI (core-ci.yml `build`, 12-23): the PR head's tree was built and unit-tested by base / unit of a Batch boot run.
CI_LINE = "CI-REUSED"
UNIT_CMD = "./gradlew test assemble --continue"  # base.yml's unit step: what CI's `build` would build and test
CI_NEEDED = ("base / unit", "base / static", "rail-gate")


# A release PR (head = R, the commit integ/** carries) opens while R's own Batch boot run still goes. PR CI waits for it
# (3.4: the release run is the proof of the units, PR CI never is), then asks ci_answer once: reuse, or a real build.
# Found BY COMMIT, as the twins are: Batch boot push runs whose head_sha is the PR head itself, never a branch name. No
# such run, or all finished: no wait at all. One GitHub call per poll, each bounded (gh_json's timeout).
# CI_WAIT 45 min: the release run is ~19 min once it starts, and it can queue behind another release's boot lane first
# (one lane per integ run, but runners are shared); past that the PR builds for real rather than hold a runner longer.
CI_WAIT, CI_STEP = 45 * 60, 20


def batch_boot_going(sha, api):
    """Batch boot push runs on commit [sha] itself that have not finished AND that ci_answer could reuse once they have
    (review Z3/Z4): only integ/** and early/** runs count (a feat/, fix/, ci/ branch run is never reused, so PR CI builds at
    once), and not a run whose base / unit OR base / static already stood down while its boot did not (a twin release:
    ci_answer asks both green (CI_NEEDED) and there is no early run's base to follow, so nothing to reuse either; review
    D4-1: the usual twin release stands down base / static, not base / unit)."""
    out = []
    for w in runs_on(sha, api):
        if wf_of(w) != WORKFLOW or w.get("event") != "push" or w.get("status") == "completed":
            continue
        if not str(w.get("head_branch", "")).startswith(("integ/", "early/")):
            continue
        jobs = jobs_of(w["id"], api)
        if (any(jobs.get(j, (None,))[0] == "skipped" for j in ("base / unit", "base / static"))
                and jobs.get("boot", (None,))[0] != "skipped"):
            continue
        out.append(w)
    return out


def ci_wait(sha, api, now, sleep, clock, wait=CI_WAIT, step=CI_STEP):
    """ci_answer once no Batch boot push run on [sha] itself is unfinished; polled every [step] s, at most [wait] s."""
    start = clock()
    while True:
        going = batch_boot_going(sha, api)
        if not going:
            return ci_answer(sha, api, now)
        if clock() - start + step > wait:
            return (None, None, None), "", (f"Batch boot run {going[0]['id']} on {sha[:9]} still {going[0].get('status')} "
                                            f"after {wait // 60} min: a real build")
        sleep(step)


def jobs_of(rid, api):
    js = api(f"repos/{REPO}/actions/runs/{rid}/jobs?per_page=100")
    return {j["name"]: (j["conclusion"], j["id"]) for j in js.get("jobs", [])}


def ci_answer(sha, api, now):
    """((run id, job id, run sha) or (None, None, None), tree, why) for a PR head."""
    tree, message = commit(sha, api)
    none = (None, None, None)
    if real_run_asked(message):
        return none, tree, f"{sha[:9]} asks for a real run ({REAL_RUN})"
    runs = integ_runs(api, now, ("integ/", "early/"))
    trees = {}
    for w in runs:
        if w["head_sha"] not in trees:
            trees[w["head_sha"]] = commit(w["head_sha"], api)[0]
    same = [w for w in runs if trees[w["head_sha"]] == tree]
    if not same:
        newest = max(runs, key=lambda w: (w["created_at"], w["id"]), default=None)
        other = f"; the newest is {newest['head_sha'][:9]} with tree {trees[newest['head_sha']][:12]}" if newest else ""
        return none, tree, f"no Batch boot run of the PR head's tree {tree[:12]}{other}"
    r = max(same, key=lambda w: (w["created_at"], w["id"]))
    who = f"the newest Batch boot of tree {tree[:12]}, {r['id']},"
    if r["status"] != "completed" or r["conclusion"] != "success":
        return none, tree, f"{who} is {r['conclusion'] or r['status']}"
    jobs = jobs_of(r["id"], api)
    if jobs.get("rail-gate", ("missing",))[0] != "success":
        return none, tree, f"{who} rail-gate {jobs.get('rail-gate', ('missing',))[0]}"
    held, holder = r, jobs
    if jobs.get("base / unit", ("missing",))[0] != "success" and jobs.get("reused", ("missing",))[0] == "success":
        # A short release run: its base is its early run's. Followed once; that run must have the same tree too.
        log = api(f"repos/{REPO}/actions/jobs/{jobs['reused'][1]}/logs", raw=True)
        # Digits only: the log also shows the script's own line, `echo "REUSED-BOOT run=$REUSE"`.
        ids = set(re.findall(r"REUSED-BOOT run=(\d+)", log))
        if len(ids) != 1:
            return none, tree, f"{who} reused {len(ids)} early runs"
        held = api(f"repos/{REPO}/actions/runs/{ids.pop()}")
        if commit(held["head_sha"], api)[0] != tree:
            return none, tree, f"{who} reused early run {held['id']}, whose tree is another"
        if held["status"] != "completed" or held["conclusion"] != "success":
            return none, tree, f"its early run {held['id']} is {held['conclusion'] or held['status']}"
        holder = jobs_of(held["id"], api)
    bad = [f"{j} {holder.get(j, ('missing',))[0]}" for j in CI_NEEDED if holder.get(j, ("missing",))[0] != "success"]
    if bad:
        return none, tree, f"run {held['id']}: " + ", ".join(bad)
    unit = holder["base / unit"][1]
    log = api(f"repos/{REPO}/actions/jobs/{unit}/logs", raw=True)
    if UNIT_CMD not in log:
        return none, tree, f"run {held['id']}'s base / unit did not run `{UNIT_CMD}`"
    # The twins' proof too (3.4): the job printed the tree it tested, and only the PR head's.
    trees, odd = tested_trees(bodies(log))
    if odd or set(trees) != {tree}:
        return none, tree, f"run {held['id']}'s base / unit names tested tree(s) {sorted({t[:12] for t in trees}) or '(none)'}, not only {tree[:12]}"
    return (held["id"], unit, held["head_sha"]), tree, f"run {held['id']} built and unit-tested tree {tree[:12]}"


# No check twice on one tree (owner 12-23: "Stop the duplicate tests"). A release run's base / static, base / unit and the
# boot job's build-free steps stand down when a GREEN run of the SAME check on the SAME tree is named: the item's focused
# run (static, boot-static) or an earlier Batch boot base / unit on R's commits (unit; never PR CI, 3.4). `twins <sha>` finds them; the `reused` job prints one line each.
#
# Looked up BY COMMIT (review of part 1, B1/B2/S1): only runs whose head is R itself or an item tip R merges (R's further
# parents) count, and a tip only when it holds R's first parent (today's main): main only moves forward, so the main such a
# run compared with (progress pins, ratchet trailers, part tests, internal API scan) was this same main. No list of all runs,
# no cap, no window. The job must print the tree it really checked out (TESTED-TREE; a pull_request run checks out its merge
# commit), and that tree must be R's.
# THE TWINS LINE CONTRACT (W1 + devops, 12-24; the same text at the top of tools/ci/reuse_lines.py). Every line is read
# with GitHub's stamp stripped and compared whole.
# 1. `REUSED-<STATIC|BOOTSTATIC|UNIT> run=<digits> job=<digits> sha=<40 hex> tree=<40 hex> source=<file>:<job>`: printed
#    ONLY by Batch boot's job `reused`, to stdout, one per granted twin, at most one per kind per run (two of a kind: red).
#    The job's echoed script line (`echo ...`, in colour) never matches the format, and must not.
# 2. The unit that stood down, in the same run, latest attempt: STATIC = job `base / static`, UNIT = job `base / unit`,
#    each listed exactly once and "skipped" (not cancelled). BOOTSTATIC is no job: job `boot` completed/success, and every
#    step named in the RUN's own head commit's tools/ci/boot_checks.txt present in its steps[] and "skipped"; a listed step
#    missing, or success or failure, is red.
# 2b. The writer's side of BOOTSTATIC (W1 + devops, 12-24): scope grants it only when the source run has a
#    `LOCAL-CHECK ok rc=0` line for every step named in main's tools/ci/boot_checks.txt UNION the head commit's (R's) own
#    copy, so every step the consuming run stands down ran green in the source. Either list unreadable or empty: no twin.
#    A step R adds that the source never ran, a step main still lists that R dropped, or a listed step whose source line
#    is not ok: no twin.
# 3. Everything else this script prints about twins starts with `TWIN-`: `TWIN-LOOKUP <CHECK> <run|none>: <why>` (scope,
#    stderr) and `TWIN-RECHECK ...` (rail-gate). The reader ignores TWIN-* everywhere and is red on any REUSED-* or
#    REUSE-TWIN line outside job `reused`; a run that named no twin prints only TWIN-LOOKUP ... none lines, and passes.
# 4. The release count: release_evidence.py puts boot.reuse = job `reused`'s REUSED-* lines + the latest attempt's jobs with
#    their steps; release_count.py judges them with reuse_lines.check.
TWIN_LINE = "REUSED-{check} run={run} job={job} sha={sha} tree={tree} source={wf}:{name}"  # job `reused` only
TWIN_FOUND = "TWIN-LOOKUP {check} {run}: job={job} sha={sha} tree={tree} source={wf}:{name}"
TWIN_NONE = "TWIN-LOOKUP {check} none: {why}"
TESTED = "Tested tree"
# How every job log line is read (the same rule as devops' 3.2 reader, reuse_lines.py): GitHub's stamp stripped, the rest
# compared WHOLE. So an echoed script line (`##[group]Run ...`, or the same in colour) never counts as the step's output.
STAMP_RX = re.compile(r"^\ufeff?(?:\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?Z )?")
# The Tested tree step's script, as every source job carries it (a fixture pins the five workflow copies to this text).
TESTED_SCRIPT = "echo \"TESTED-TREE $(git rev-parse 'HEAD^{tree}')\""
# GitHub prints a step's script twice before its output: these two lines, whole, are the only ones holding the word that
# are not read as a tree (X1). Any other line with TESTED-TREE must be exactly `TESTED-TREE <40 hex>`, and R's.
TESTED_ECHOES = ("##[group]Run " + TESTED_SCRIPT, "\x1b[36;1m" + TESTED_SCRIPT + "\x1b[0m")
TESTED_RX = re.compile(r"TESTED-TREE ([0-9a-f]{40})\s*")
STATIC_RX = re.compile(r"BASE static: green\s*")
BOOT_RX = re.compile(r"FOCUSED-BOOT-STATIC (\d+)/(\d+) (green|RED)\s*")  # base_checks.py boot-static's summary
OK_RX = re.compile(r"LOCAL-CHECK ok rc=0 \S+ (.+?)\s*")  # local_check.py: one per step that ran green
UNITS_RX = re.compile(r"BASE-EVIDENCE (?:unit )?testcases=(\d+)\s*")  # base.yml unit's "Unit tests actually ran"
MIN_UNITS = 1805  # release_evidence.py --min-units: the release count's floor, the same for a twin's own log
NO_TWIN_EVENTS = (None, "pull_request", "pull_request_target")  # a PR run checks out a merge commit, not R's commits
# check -> [(workflow file, job name, steps that must be green in it, the kind of proof its own log must hold)]
TWINS = {
    # The same two steps in both (focused-integ.yml's static job copies base.yml's).
    "STATIC": [("focused-integ.yml", "static", (TESTED, "Base fixtures (must-pass and must-fail)", "Static checks"), "static"),
               ("batch-boot.yml", "base / static", (TESTED, "Base fixtures (must-pass and must-fail)", "Static checks"), "static")],
    # Every build-free step of the boot job (local_check.py reads them from batch-boot.yml): ran/planned all green, and
    # each name of main's boot_checks.txt with its own `LOCAL-CHECK ok` line (the run also holds local-only steps).
    "BOOTSTATIC": [("focused-integ.yml", "boot-static", (TESTED, "Boot static steps"), "boot")],
    # Only Batch boot's own base / unit (3.4): PR CI's `build` prints no unit evidence and on a pull_request can end green
    # with no unit test run (it reuses this very run, or stood down), so it is never the proof.
    "UNIT": [("batch-boot.yml", "base / unit", (TESTED, "Unit tests", "Unit tests actually ran"), "unit")],
}
RUN_PAGES = 5
BOOT_CHECKS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "boot_checks.txt")


def step_names_of(text, where):
    names = [x.strip() for x in text.splitlines() if x.strip() and not x.lstrip().startswith("#")]
    if not names:
        raise RuntimeError(f"{where} names no step")
    return names


def boot_step_names(path=BOOT_CHECKS):
    """Main's boot_checks.txt (the copy scope runs from)."""
    with open(path, encoding="utf-8") as f:
        return step_names_of(f.read(), path)


def head_step_names(sha, api):
    """The head commit's own tools/ci/boot_checks.txt, read from GitHub (contract 2b); RuntimeError when unreadable."""
    path = f"repos/{REPO}/contents/tools/ci/boot_checks.txt?ref={sha}"
    got = api(path)
    if not isinstance(got, dict) or got.get("encoding") != "base64" or not isinstance(got.get("content"), str):
        raise RuntimeError(f"{sha[:9]}'s boot_checks.txt is unreadable")
    try:
        text = base64.b64decode(got["content"]).decode("utf-8")
    except (ValueError, UnicodeDecodeError) as e:
        raise RuntimeError(f"{sha[:9]}'s boot_checks.txt is unreadable: {e}") from e
    return step_names_of(text, f"{sha[:9]}'s boot_checks.txt")


def bodies(log):
    """Each line of a job log without GitHub's stamp (and a CR)."""
    return [STAMP_RX.sub("", l, count=1) for l in log.replace("\r\n", "\n").split("\n")]


def boot_missing(lines, names):
    """The names of [names] with no `LOCAL-CHECK ok rc=0 <secs> <name>` line of their own in [lines]."""
    ok = {m.group(1) for m in map(OK_RX.fullmatch, lines) if m}
    return [n for n in names if n not in ok]


def release_commits(sha, api):
    """(tree, message, [commits a twin may sit on], [item tips left out and why]) of release commit [sha]."""
    c = api(f"repos/{REPO}/git/commits/{sha}")
    parents = [p["sha"] for p in c.get("parents") or []]
    if not parents:
        raise RuntimeError(f"{sha[:9]} has no parent")
    on, off = [sha], []
    for tip in parents[1:]:
        # base...head: "ahead" = the tip holds R^1 (today's main) and more. The other way round an old commit already in
        # main would read "ahead" too: that is the B2 hole, so the direction is pinned by a fixture. A tip equal to main
        # (`identical`) merges nothing: no release does that, so it is not taken (X3).
        status = api(f"repos/{REPO}/compare/{parents[0]}...{tip}").get("status")
        if status == "ahead":
            on.append(tip)
        else:
            off.append(f"{tip[:9]} is {status} of main {parents[0][:9]}")
    return c["tree"]["sha"], c.get("message", ""), on, off


def listed(path, key, api, what):
    """Every item of a paged GitHub list (`key`), its count checked against total_count; over RUN_PAGES pages: an error."""
    out = []
    for page in range(1, RUN_PAGES + 1):
        got = api(f"{path}&per_page=100&page={page}")
        out += got.get(key, [])
        total = got.get("total_count", 0)
        if page * 100 >= total:
            if len(out) != total:
                raise RuntimeError(f"GitHub listed {len(out)} of {total} {what}")
            return out
    raise RuntimeError(f"over {RUN_PAGES * 100} {what}")


def runs_on(sha, api):
    """Every workflow run on commit [sha], all of them."""
    return listed(f"repos/{REPO}/actions/runs?head_sha={sha}", "workflow_runs", api, f"runs on {sha[:9]}")


def wf_of(w):
    return str(w.get("path", "")).split("@")[0].rsplit("/", 1)[-1]


def stood_down(job, steps):
    """A job that did not run its check: skipped, or (once finished) every one of the check's steps skipped. An unfinished
    job has not stood down: it is the newest, and not green."""
    if job.get("conclusion") == "skipped":
        return True
    got = {s.get("name"): s.get("conclusion") for s in job.get("steps") or []}
    # The Tested tree step always runs: it prints the tree, it checks nothing.
    return job.get("status") == "completed" and all(got.get(s) == "skipped" for s in steps if s != TESTED)


def tested_trees(lines):
    """(trees named by TESTED-TREE output lines, count of other lines holding TESTED-TREE that are not the step's echo)."""
    trees, bad = [], 0
    for l in lines:
        if "TESTED-TREE" in l and l not in TESTED_ECHOES:
            m = TESTED_RX.fullmatch(l)
            if m:
                trees.append(m.group(1))
            else:
                bad += 1
    return trees, bad


def proof(kind, lines, boot_names):
    """None when a source job's own log lines hold the proof of [kind], else why not."""
    if kind == "static":
        return None if any(STATIC_RX.fullmatch(l) for l in lines) else "its log has no `BASE static: green` line"
    if kind == "unit":
        got = [int(m.group(1)) for m in map(UNITS_RX.fullmatch, lines) if m]
        if len(got) != 1:
            return f"its log has {len(got)} BASE-EVIDENCE lines, not one"
        return None if got[0] >= MIN_UNITS else f"it ran {got[0]} unit testcases, fewer than {MIN_UNITS}"
    got = [m for m in map(BOOT_RX.fullmatch, lines) if m]
    if len(got) != 1:
        return f"its log has {len(got)} FOCUSED-BOOT-STATIC lines, not one"
    ran, planned, word = int(got[0].group(1)), int(got[0].group(2)), got[0].group(3)
    if word != "green" or ran != planned or planned < 1 or not boot_names or ran < len(boot_names):
        return f"it ran {ran}/{planned} boot steps, {word}"
    gone = boot_missing(lines, boot_names)
    if gone:
        return f"{len(gone)} step(s) of main's and the head's boot_checks.txt did not run green there: {', '.join(gone)[:120]}"
    return None


def twin(check, tree, runs, jobs, api, skip_run=None, boot_names=None):
    """((run, job, sha, wf, name) or None, why) for one check among [runs] (the runs on the release's own commits).

    "Before this run" = created before this attempt of it started (run_started_at moves with a re-run attempt, X4); a run
    this one never saw at its scope job does not change the answer (X5), except that a red one still vetoes. Among the
    runs from before, the NEWEST source run whose job for that check ran decides. It is stopped by a newer unfinished run
    of ANY workflow from before (its jobs may not be listed yet), and by a newer job of the same name from ANY run (another
    caller of base.yml, or a source run started since) that ran and is not green. It counts only when the run is
    completed and green and no pull_request run, the job and its named steps green, every TESTED-TREE output line of its
    log names R's tree, and the log holds the check's proof."""
    srcs = {(wf, name): (steps, kind) for wf, name, steps, kind in TWINS[check]}
    names = {name for _wf, name in srcs}
    mine = [x for x in runs if x["id"] == skip_run]
    start = (mine[0].get("run_started_at") or mine[0]["created_at"]) if mine else None

    def before(x):  # surely before: a run made in the very second this attempt started is no source (x5b)
        return start is None or x["created_at"] < start

    def maybe_before(x):  # ... but its unfinished run still stands in the way: both fail closed
        return start is None or x["created_at"] <= start
    have, others = [], []
    for w in runs:
        if w["id"] == skip_run:
            continue
        for j in jobs(w["id"]):
            if j.get("name") not in names:
                continue
            src = srcs.get((wf_of(w), j["name"]))
            if src and before(w) and not stood_down(j, src[0]):
                have.append((w, wf_of(w), j["name"], src[0], src[1], j))
            elif (not src or not before(w)) and not (src and stood_down(j, src[0])) and j.get("conclusion") != "skipped":
                others.append(((w["created_at"], w["id"]), w, j))
    if not have:
        return None, f"no run on R or its item tips has {' or '.join(f'{wf}:{n}' for wf, n in srcs)}"
    best = max((h[0]["created_at"], h[0]["id"]) for h in have)
    picked = [h for h in have if (h[0]["created_at"], h[0]["id"]) == best]
    w, wf, name, steps, kind, job = picked[0]
    who = f"{wf} run {w['id']} on {w['head_sha'][:9]} (the newest on R's commits with {name})"
    if len(picked) != 1:
        return None, f"{who}: {len(picked)} jobs named {name}"
    newer = [x for x in runs if x["id"] != skip_run and (x["created_at"], x["id"]) > best
             and x.get("status") != "completed" and maybe_before(x)]
    if newer:
        return None, f"{who}: a newer {wf_of(newer[0])} run {newer[0]['id']} is still {newer[0].get('status')}"
    # A finished job only: an unfinished one from before this run is vetoed by its run above; one started since is not
    # an answer yet (X5).
    red = [(w2, j) for k, w2, j in others if k > best and j.get("conclusion") and j.get("conclusion") != "success"]
    if red:
        return None, f"{who}: a newer {red[0][1]['name']} in {wf_of(red[0][0])} run {red[0][0]['id']} is {red[0][1].get('conclusion') or red[0][1].get('status')}"
    if w.get("event") in NO_TWIN_EVENTS:
        return None, f"{who} is a {w.get('event')} run"
    if w["status"] != "completed" or w["conclusion"] != "success":
        return None, f"{who} is {w['conclusion'] or w['status']}"
    if job.get("conclusion") != "success":
        return None, f"{who}: {name} is {job.get('conclusion')}"
    by_step = {s.get("name"): s.get("conclusion") for s in job.get("steps", [])}
    bad = [f"{s} {by_step.get(s, 'missing')}" for s in steps if by_step.get(s) != "success"]
    if bad:
        return None, f"{who}: " + ", ".join(bad)
    lines = bodies(api(f"repos/{REPO}/actions/jobs/{job['id']}/logs", raw=True))
    trees, odd = tested_trees(lines)
    if odd or not trees or set(trees) != {tree}:
        return None, (f"{who}: its TESTED-TREE lines name {sorted({t[:12] for t in trees}) or '(none)'}"
                      f"{f' and {odd} malformed' if odd else ''}, not only R's {tree[:12]}")
    why = proof(kind, lines, boot_names)
    if why:
        return None, f"{who}: {why}"
    return (w["id"], job["id"], w["head_sha"], wf, name), f"{who}: green"


def twins(sha, api, now=None, skip_run=None, boot_names=None):
    """{check: ((run, job, sha, wf, name) or None, why)} and the commit's tree. boot_names: main's list (default: the
    file beside this script); the head commit's own list is always read too, and BOOTSTATIC asks for both (contract 2b)."""
    tree, message, on, off = release_commits(sha, api)
    if real_run_asked(message):
        return {c: (None, f"{sha[:9]} asks for a real run ({REAL_RUN})") for c in TWINS}, tree
    runs = []
    for s in on:
        runs += runs_on(s, api)
    cache = {}

    def jobs(rid):
        if rid not in cache:
            cache[rid] = listed(f"repos/{REPO}/actions/runs/{rid}/jobs?filter=latest", "jobs", api, f"jobs of run {rid}")
        return cache[rid]
    out = {}
    for c in TWINS:
        try:
            both = None
            if c == "BOOTSTATIC":
                both = list(dict.fromkeys((boot_names if boot_names is not None else boot_step_names()) + head_step_names(sha, api)))
            out[c] = twin(c, tree, runs, jobs, api, skip_run, both)
        except (RuntimeError, ValueError, KeyError, OSError) as e:
            out[c] = (None, f"no reuse: {e}")
        if not out[c][0] and off:
            out[c] = (None, out[c][1] + " (not on today's main: " + "; ".join(off) + ")")
    return out, tree


def twin_lines(found, tree):
    """-> (scope's own TWIN-LOOKUP lines, scope's outputs). The outputs: static=, bootstatic=, unit= (the source run id or
    empty) and twin_lines= the REUSED-* lines for job `reused` to print, joined by "|" (no line holds one). Scope itself
    never prints a REUSED-* line (contract 1)."""
    lines, outs, reused = [], [], []
    for c, (t, why) in found.items():
        if t:
            run, job, sha, wf, name = t
            lines.append(TWIN_FOUND.format(check=c, run=run, job=job, sha=sha, tree=tree, wf=wf, name=name))
            reused.append(TWIN_LINE.format(check=c, run=run, job=job, sha=sha, tree=tree, wf=wf, name=name))
        else:
            lines.append(TWIN_NONE.format(check=c, why=why))
        outs.append(f"{c.lower()}={t[0] if t else ''}")
    outs.append("twin_lines=" + "|".join(reused))
    return lines, outs


def decide(tree, runs, newest_any):
    """runs: same-tree candidates [{id, head_sha, status, conclusion, created_at, jobs {name: c}, artifacts [names]}];
    newest_any: the newest integ run of any tree as (sha, tree) or None. -> (id, sha) or (None, None), why."""
    if not runs:
        other = f"; the newest release run is {newest_any[0][:9]} with tree {newest_any[1][:12]}" if newest_any else ""
        return (None, None), f"no release run with main's tree {tree[:12]}{other}"
    r = max(runs, key=lambda r: (r["created_at"], r["id"]))
    who = f"the newest release run of tree {tree[:12]}, {r['id']} on {r['head_sha'][:9]},"
    if r["status"] != "completed":
        return (None, None), f"{who} is {r['status']}"
    if r["conclusion"] != "success":
        return (None, None), f"{who} is {r['conclusion']}"
    j = r["jobs"]
    bad = [] if j.get("rail-gate") == "success" else [f"rail-gate {j.get('rail-gate', 'missing')}"]
    if j.get("boot") != "success" and j.get("reused") != "success":
        bad.append(f"boot {j.get('boot', 'missing')} and reused {j.get('reused', 'missing')}")
    if f"server-install-{r['head_sha']}" not in r["artifacts"]:
        bad.append(f"no server-install-{r['head_sha'][:9]} (expired or never uploaded)")
    if bad:
        return (None, None), f"{who} " + ", ".join(bad)
    return (r["id"], r["head_sha"]), f"run {r['id']} booted tree {tree[:12]} on {r['head_sha'][:9]} ({r['created_at']})"


def answer(sha, api, now):
    tree, message = commit(sha, api)
    if real_run_asked(message):
        return (None, None), f"{sha[:9]} asks for a real run ({REAL_RUN})"
    # Release 3 F4: a short release may have no integ run, only its early/** run. The integ runs of the tree decide when
    # there is one; the early runs only when there is none. Within each, the newest decides, by the same rules.
    runs = integ_runs(api, now, ("integ/", "early/"))
    trees, same = {}, {"integ/": [], "early/": []}
    for w in runs:
        if w["head_sha"] not in trees:
            trees[w["head_sha"]] = commit(w["head_sha"], api)[0]
        if trees[w["head_sha"]] == tree:
            arts = api(f"repos/{REPO}/actions/runs/{w['id']}/artifacts?per_page=100")
            js = api(f"repos/{REPO}/actions/runs/{w['id']}/jobs?per_page=100")
            kind = "integ/" if str(w.get("head_branch", "")).startswith("integ/") else "early/"
            same[kind].append({"id": w["id"], "head_sha": w["head_sha"], "status": w["status"], "conclusion": w["conclusion"],
                               "created_at": w["created_at"], "jobs": {x["name"]: x["conclusion"] for x in js.get("jobs", [])},
                               "artifacts": [a["name"] for a in arts.get("artifacts", [])]})
    integ = [w for w in runs if str(w.get("head_branch", "")).startswith("integ/")]
    newest = max(integ, key=lambda w: (w["created_at"], w["id"]), default=None)
    got = decide(tree, same["integ/"] or same["early/"], (newest["head_sha"], trees[newest["head_sha"]]) if newest else None)
    return newer_early_veto(got, same["integ/"], same["early/"])


def newer_early_veto(got, integ, early):
    """3.6 D9: an integ run of the tree is taken, but an early run of the same tree made after it that is not green (red,
    cancelled, unfinished) stops it: before F4 the newest run of the tree decided, and it still does for a red one."""
    (rid, _sha), _why = got
    if not rid or not integ:
        return got
    key = next((r["created_at"], r["id"]) for r in integ if r["id"] == rid)
    bad = sorted((r for r in early if (r["created_at"], r["id"]) > key
                  and (r["status"] != "completed" or r["conclusion"] != "success")), key=lambda r: (r["created_at"], r["id"]))
    if bad:
        r = bad[-1]
        return (None, None), (f"the early run {r['id']} of the same tree, newer than release run {rid}, is "
                              f"{r['conclusion'] if r['status'] == 'completed' else r['status']}")
    return got


def main(argv, api=gh_json, now=None, out=sys.stdout, err=sys.stderr, sleep=time.sleep, clock=time.monotonic):
    now = now or datetime.datetime.now(datetime.timezone.utc)
    if len(argv) == 2 and argv[0] == "find":
        try:
            (rid, rsha), why = answer(argv[1], api, now)
        except (RuntimeError, ValueError, KeyError) as e:
            (rid, rsha), why = (None, None), f"no reuse: {e}"
        print(f"{LINE} reuse={rid or ''}: {why}", file=err)
        print(f"reuse={rid or ''}", file=out)
        print(f"reuse_sha={rsha or ''}", file=out)
        return 0
    if len(argv) in (2, 3) and argv[0] == "ci":
        # ci <PR head sha> [event]: anything but a pull_request event is a real build. Never fails the PR.
        tree = ""
        try:
            if len(argv) == 3 and argv[2] != "pull_request":
                (rid, job, rsha), why = (None, None, None), f"a {argv[2]} event builds for real"
            else:
                (rid, job, rsha), tree, why = ci_wait(argv[1], api, now, sleep, clock)
        except (RuntimeError, ValueError, KeyError) as e:
            (rid, job, rsha), why = (None, None, None), f"no reuse: {e}"
        print(f"{CI_LINE} reuse={rid or ''}: {why}", file=err)
        print(f"reuse={rid or ''}", file=out)
        print(f"reuse_job={job or ''}", file=out)
        if rid:
            print(f"{CI_LINE} run={rid} job={job} tree={tree} sha={rsha}", file=err)
        return 0
    if len(argv) in (2, 3) and argv[0] == "twins":
        # twins <sha> [this run's id]: never fails the push; without a twin a check runs for itself.
        try:
            found, tree = twins(argv[1], api, now, int(argv[2]) if len(argv) == 3 else None)
        except (RuntimeError, ValueError, KeyError) as e:
            found, tree = {c: (None, f"no reuse: {e}") for c in TWINS}, ""
        lines, outs = twin_lines(found, tree)
        for x in lines:
            print(x, file=err)
        for x in outs:
            print(x, file=out)
        return 0
    if len(argv) == 4 and argv[0] == "twins-check":
        # twins-check <sha> <check>=<run>,... <this run's id>: rail-gate, at the end: the same twins again, now (this run's
        # own jobs left out, as in scope); exit 1 on any change.
        try:
            want = dict(x.split("=", 1) for x in argv[2].split(",") if x)
            found, _tree = twins(argv[1], api, now, int(argv[3]))
        except (RuntimeError, ValueError, KeyError) as e:
            print(f"TWIN-RECHECK failed: {e}", file=out)
            return 1
        bad = []
        for c in TWINS:
            got = str(found[c][0][0]) if found[c][0] else ""
            # Red only when scope named a twin that no longer stands (review S5): a check that ran for itself while a
            # twin appeared meanwhile was done twice, never skipped.
            if want.get(c.lower(), "") and want.get(c.lower(), "") != got:
                bad.append(f"{c}: scope said {want.get(c.lower(), '') or 'none'}, now {got or 'none'} ({found[c][1]})")
        print("TWIN-RECHECK " + ("; ".join(bad) if bad else "same as scope"), file=out)
        return 1 if bad else 0
    if len(argv) == 3 and argv[0] == "check":
        try:
            (rid, _), why = answer(argv[1], api, now)
        except (RuntimeError, ValueError, KeyError) as e:
            rid, why = None, str(e)
        print(f"{LINE} check reuse={rid or ''} (scope said {argv[2]}): {why}", file=out)
        return 0 if str(rid) == argv[2] else 1
    print(__doc__, file=err)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
