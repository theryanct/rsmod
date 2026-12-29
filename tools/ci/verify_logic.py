#!/usr/bin/env python3
"""Every decision tools/ci/verify.py makes, as pure functions (2026-12-12). verify.py keeps only the
I/O (git, gh, artifact downloads, the record write); tools/ci/verify_logic_test.py pins each
decision with must-fail and must-pass cases in Batch boot. Messages are verify.py's own.
"""
import re

RAIL_ROWS = ("ratchet-guard", "ci-rail", "diff-requires", "scenario-test")  # tools/ci/rail_rows.py; enforced on workers
FULL_JOB = "full / "
INTEG_JOB = "integ / "
BB = "batch-boot.yml"


def plan_rows(rows, fmap, route, branch, ci_mode, local_mode, row_signals):
    """-> (mode, suite job prefix or None, rows). rows: the diff-matched feature rows (copied).
    row_signals: verify_modes.row_signals (main drops the ratchet signal)."""
    rows = {n: dict(f) for n, f in rows.items()}
    if route == "docs":  # Q6: the only row
        return "docs", None, {"docs-only": {"check": "docs-only"}}
    if route == "early":  # 3.6 writer: a short release vouched for by its early run, no integ/ run (gate_eval early_problems)
        rows.pop("integration", None)
        for k in ("bundle", "short-release", "ticket", "release-count", "early-run", "recompute"):
            rows[k] = {"check": k}
        return "early", None, rows
    if branch.startswith("integ/"):
        rows["bundle"] = {"check": "bundle"}
        # 12-28 (beside-route review 1): every release's merge reads the laptop's passed ticket, and one with the long run
        # also its own round: the push to integ/ alone no longer proves the round ran first.
        rows["ticket"] = {"check": "ticket"}
        if ci_mode != "short":
            rows["round"] = {"check": "round"}
        if ci_mode == "short":  # a release that skipped its release run (Ryan 2026-12-20): what CI can't see is checked here
            rows.pop("integration", None)
            rows["short-release"] = {"check": "short-release"}
            rows["ticket"] = {"check": "ticket"}
            rows["release-count"] = {"check": "release-count"}  # (D) 12-23: the manager's hand count, as a status
            return "short", None, rows
        if ci_mode == "affected":  # a release that ran only the tests it touches: the choice is recomputed here
            rows.pop("integration", None)
            rows["test-mode"] = {"check": "test-mode"}
            rows["release-count"] = {"check": "release-count"}
        # mode=full (bundle): release-count.yml posts full_count.py's verdict on the long run; the integ suite row decides.
            rows.setdefault("selected-tests", {"check": "nothing picked"})  # no rule decides that: it fails
            return "affected", None, rows
        return "bundle", INTEG_JOB, rows
    if branch == "main":  # merged already: no suite runs on main; rail-gate there is boot == success
        rows.pop("integration", None)
        for n in ("static-gates", "boot"):  # base == sha on main, so the diff touches nothing
            rows.setdefault(n, dict(fmap[n]))
        rows["static-gates"]["signals"] = row_signals("static-gates", rows["static-gates"]["signals"], "main")
        return "main", None, rows
    mode = ci_mode or local_mode
    rows["test-mode"] = {"check": "test-mode"}
    for k in RAIL_ROWS:  # bundles: each constituent's own record carries them (bundle row)
        rows[k] = {"check": k}
    if mode != "full":  # the suite did not run, so its signals are not claimed
        rows.pop("integration", None)
    if route == "mismatch":  # CI skipped the work but the diff has code: fail loudly
        rows["docs-only"] = {"check": "docs-only"}
    if route == "empty":  # nothing since the merge base: a lone test-mode row must not pass it
        rows["non-empty-diff"] = {"check": "non-empty-diff"}
    return mode, FULL_JOB, rows


def run_gate(run_id, status, sha):
    """Before any row: -> detail when there is no finished run (the row fails), else None."""
    if run_id is None:
        return f"no {BB} push run on {sha[:9]}"
    if status != "completed":
        return f"{BB} run {run_id} still {status}"
    return None


def dispatch(name, check, mode):
    """Which rule decides a row. "none" = no rule: the row fails (never passes by default)."""
    if check in ("test-mode", "docs-only", "non-empty-diff", "bundle", "short-release", "ticket", "round",
                 "release-count", "reused-checks", "early-run", "recompute") + RAIL_ROWS:
        return check
    if name == "integration":
        return "suite" if mode in ("full", "bundle") else "none"
    if check == "ci-run":
        return "ci-run"
    if check == "junit":
        return "junit"
    return "none"


ROUND_WORKFLOWS = ("focused-integ.yml", "ticket-checks.yml", "strict-quests.yml")
ROUND_RED = ("failure", "timed_out", "startup_failure", "action_required")


def round_done(sha, runs, quests):
    """A release with the long run (mode=full, or affected): its round on EXACTLY this sha finished, none red (Ryan 12-28:
    with the full run beside the round, the merge still waits for every run). runs: this sha's own runs of
    ROUND_WORKFLOWS, each {"workflow", "id", "status", "conclusion", "created_at", "updated_at", "earlier":
    [conclusions of its earlier attempts]}. Every run must have finished. A red run (or a rerun whose earlier attempt was
    red and whose latest is not green) stands until a green run of the same workflow on this sha CREATED after it ended
    (whether that green covers what the red ran is the ticket row's covers(), which the same plan asks for). A cancelled
    run proves nothing and blocks nothing. focused-integ and ticket-checks each need a green run; strict-quests too when
    quests changed (quests: True/False). Times are GitHub's ISO strings, compared as text. -> (ok, detail)."""
    need = ["focused-integ.yml", "ticket-checks.yml"] + (["strict-quests.yml"] if quests else [])
    green, reds, problems = {wf: [] for wf in ROUND_WORKFLOWS}, [], []
    for r in runs:
        wf, rid, c = r.get("workflow"), r.get("id"), r.get("conclusion")
        if wf not in green:
            continue
        if r.get("status") != "completed":
            problems.append(f"{wf} run {rid} still {r.get('status')}")
        elif c in ROUND_RED or (c != "success" and any(e in ROUND_RED for e in r.get("earlier") or [])):
            reds.append(r)
        elif c == "success":
            green[wf].append(r)
    for r in reds:
        ended = r.get("updated_at") or ""
        if not ended or not any((g.get("created_at") or "") >= ended for g in green[r["workflow"]]):
            problems.append(f"{r['workflow']} run {r.get('id')} red ({r.get('conclusion')}), no green run started after it")
    problems += [f"no green {wf} run on {sha[:9]}" for wf in need if not green[wf]]
    if problems:
        return False, "; ".join(problems)
    return True, "round on " + sha[:9] + " green: " + ", ".join(f"{wf} {[g['id'] for g in green[wf]]}" for wf in need)


def ticket(record, sha):
    """A short release: the laptop's ticket (full_run_gate.py ticket) passed for exactly this sha. record: its JSON or None."""
    if record is None:
        return False, f"no ticket for {sha[:9]}: full_run_gate.py ticket <branch> first"
    if record.get("sha") != sha:
        return False, f"the ticket is for {str(record.get('sha'))[:9]}, not {sha[:9]}"
    if record.get("ok") is not True:
        return False, f"the ticket for {sha[:9]} did not pass: {(record.get('missing') or ['?'])[0]}"
    return True, f"ticket passed for {sha[:9]} (focused {record.get('focused')}, strict {record.get('strict')})"


# 3.6 writer: the early record format this verify writes; it is written only when the installed gate_eval declares the same.
EARLY_ROUTE = 1


def early_version(text):
    """EARLY_ROUTE of a gate_eval.py source, read with ast (never imported): exactly one top-level `EARLY_ROUTE = <int>`,
    else None (the route stays shut)."""
    import ast
    try:
        tree = ast.parse(text or "")
    except (SyntaxError, ValueError):
        return None
    binds = [n for n in tree.body if isinstance(n, (ast.Assign, ast.AnnAssign, ast.AugAssign))
             and any(isinstance(x, ast.Name) and x.id == "EARLY_ROUTE"
                     for t in (n.targets if isinstance(n, ast.Assign) else [n.target]) for x in ast.walk(t))]
    if len(binds) != 1:
        return None
    n = binds[0]
    ok = (isinstance(n, ast.Assign) and len(n.targets) == 1 and isinstance(n.targets[0], ast.Name)
          and isinstance(n.value, ast.Constant) and type(n.value.value) is int)
    return n.value.value if ok else None


EARLY_MAX_RUNS = 5  # gate_eval's: over this many early runs of a commit, the gate reads none (verify_logic_test pins it)


def rail_attempt(jobs):
    """The attempt of the run's newest rail-gate job (jobs: GitHub's filter=latest job objects), or None: none, two, or
    no plain int >= 1 (3.6 review (4); the same as gate_eval.rail_attempt)."""
    a = [j.get("run_attempt") for j in jobs if j.get("name") == "rail-gate"]
    return a[0] if len(a) == 1 and type(a[0]) is int and a[0] >= 1 else None


def early_short_mark(names, sha, main, attempt):
    """The early run left main's short_release yes for exactly [sha] on exactly [main], in rail-gate's newest attempt
    (batch-boot.yml names the mark early-short-<sha>-<main>-a<attempt>; the same name gate_eval.short_mark reads). An
    earlier attempt's mark stays listed after a rerun and is not this one; an unknown attempt is no mark (3.6 review (4))."""
    if type(attempt) is not int or attempt < 1:
        return False
    return f"early-short-{sha}-{main}-a{attempt}" in names


# Main's short_release.py reasons that no later run can change, for this commit on this main (rule 1: the release line;
# its merges; rule 2: a blocked path; nothing to judge; not built on main). Whole lines, exactly as it prints them.
EARLY_SHORT_DEFINITE = tuple(re.compile(p) for p in (
    r"[0-9a-f]{9} is a commit of its own on the release line, not a merge of a reviewed item",
    r"merge [0-9a-f]{9} is not clean: a conflict was resolved by hand, or something came in",
    r"\S+: (CI|CI and its gates|the gates|the quest gates|the quest tools the gates use"
    r"|the test harness \(in-game test code or data that is not a test class\))",
    r"no item and no release commit to judge",
    r"affected_tests\.py says mode=full: the focused runs can't stand in for the release run",
    r"[0-9a-f]{9} is not built on \S+",
))


# Reasons that are no NOW and that only a new run, not the wait, could change: a red focused or strict run (the early
# run does not rerun it), the daily run on main red or too old. Known, so the wait ends (no mark), as before 3.6's fix.
EARLY_SHORT_NOW = tuple(re.compile(p) for p in (
    r".*: (focused-integ|strict-quests)\.yml: run \d+ on [0-9a-f]{9} is (failure|timed_out|startup_failure|action_required)"
    r", and .*",
    r"the daily run on main: .*",
))
# The texts that mean "wait": a run of this commit not finished, or none there yet; or affected_tests.py failing once
# on the runner (mode=unknown: the next read may give a mode, so it is never definite; 3.6 review). Known, so not unknown.
EARLY_SHORT_WAIT = re.compile(r".*: (focused-integ|strict-quests)\.yml: (no finished run on this commit or one with the "
                              r"same files|run \d+ on [0-9a-f]{9} is \S+: not finished)"
                              r"|affected_tests\.py says mode=unknown: the focused runs can't stand in for the release run")


def core_line(line, core):
    """A reason line `<path>: <why>` that main's short_release prints for a file on affected_tests' core list (rule 2):
    it comes from the diff's paths, so no run can change it (3.6 review). core: [(path or folder/, why)], core_paths.tsv."""
    return any(line.endswith(": " + w) and (line[:-len(w) - 2] == p or p.endswith("/") and line[:-len(w) - 2].startswith(p))
               for p, w in core)


def early_short_answer(out, core=()):
    """What batch-boot.yml's early wait does with main's short_release.py output, whose first line is not a yes:
    "definite" (a reason no later run can change: stop at once, no mark), "now" (only reasons it knows that waiting does
    not change: stop, no mark), "wait" (a run not finished or not there yet, every line known) or "wait-unknown" (a
    text it does not know: no `SHORT-RELEASE no` first line, no reason, or a line it does not know; the workflow waits
    the short limit and prints main's text in a named line). Fails toward waiting, never toward a stop or a yes (3.6
    writer review, rail-gate time). Only main's own `SHORT-RELEASE yes` first line, read in the workflow before this,
    leaves the mark. core: affected_tests' core list, whose reason lines are definite too (core_line)."""
    lines = (out or "").splitlines()
    if not lines or lines[0].strip() != "SHORT-RELEASE no":
        return "wait-unknown"
    why = [x.strip() for x in lines[1:] if x.strip()]
    if any(p.fullmatch(x) for x in why for p in EARLY_SHORT_DEFINITE) or any(core_line(x, core) for x in why):
        return "definite"
    if why and all(any(p.fullmatch(x) for p in EARLY_SHORT_NOW) for x in why):
        return "now"
    known = EARLY_SHORT_NOW + (EARLY_SHORT_WAIT,)
    if why and all(any(p.fullmatch(x) for p in known) for x in why):
        return "wait"
    return "wait-unknown"


def early_recompute(local_mode):
    """-> (ok, detail) for the `recompute` row of the early route: affected_tests.py must have run cleanly here, as on
    every other route a failed recompute fails a row (3.6 review (1))."""
    if local_mode == "unknown":
        return False, "affected_tests.py failed here (or wrote no list): the commit's own selection could not be recomputed"
    return True, f"recomputed mode={local_mode}"


def early_row(run_id, pick, pick_why, early_main, main, short, behind, count):
    """-> (ok, detail) for the `early-run` row: the early run this record names is the one the gate will pick (the NEWEST
    early run of the commit, finished, green, every needed job green, judged on this main), it left main's short_release
    yes for this commit on this main (the mark), and R lacks none of main's commits (GitHub's compare). The gate reads each
    of these again itself; this row only says no first."""
    out = []
    if type(main) is not str or not re.fullmatch(r"[0-9a-f]{40}", main):  # 3.6 review: a failed row, never a crash
        out.append(f"GitHub's main could not be read ({main!r})")
    if type(count) is not int or count > EARLY_MAX_RUNS:
        out.append(f"{count!r} early runs of this commit: the gate reads at most {EARLY_MAX_RUNS}, so it would take none")
    if pick is None:
        out.append(f"no early run the gate would take: {pick_why}")
    elif pick != run_id:
        out.append(f"the gate would take early run {pick}, not {run_id}")
    if early_main != main:
        out.append(f"the early run was judged on main {str(early_main)[:9]}, main is {str(main)[:9]}")
    if short is not True:
        out.append("the early run left no mark of main's short_release yes on this main")
    if type(behind) is not int or behind != 0:
        out.append(f"R is not built on main ({behind!r} commit(s) of main missing)")
    if out:
        return False, "; ".join(out)
    return True, f"early run {run_id} booted this commit on main {main[:9]}, main's short_release said yes, behind_by 0"


def early_record(sha, main, run_id, early_main, ticket_record, judge_blobs, version):
    """The `early` part of the check record gate_eval.early_problems reads (EARLY_FIELDS, nothing else)."""
    t = ticket_record if isinstance(ticket_record, dict) else {}
    return {"sha": sha, "main": main, "early_run": run_id, "early_main": early_main,
            "ticket": {k: t.get(k) for k in ("sha", "ok", "at", "integ_shape")}, "judge_blobs": judge_blobs,
            "version": version}


def test_mode(ci_mode, local_mode):
    ok = ci_mode == local_mode
    return ok, (f"mode={local_mode}" if ok else f"CI mode {ci_mode} != recomputed {local_mode}")


def ci_run(run_id, event, conclusion, found):
    """found: {signal: matching line or None} from the row's jobs."""
    lines = [f"run {run_id} {BB} event={event} conclusion={conclusion}"]
    lines += [f"{s!r}: {v}" for s, v in found.items()]
    missing = [s for s, v in found.items() if v is None]
    ok = conclusion == "success" and not missing
    return ok, lines, f"run {run_id} {conclusion}" + (f"; missing signal(s) {missing}" if missing else "")


def junit_source(mode, sha, run_id, conclusion, ticket_record=None):
    """-> ("suite", None) | ("artifact", name) | ("focused", [run ids]) | ("fail", detail): where a junit row's XML comes
    from. A short release ran no in-game tests itself: its picked classes must have run in the release commit's own
    green focused runs, the ones its passed ticket names (content-a3 50724387266 failed here for want of this)."""
    if conclusion != "success":
        return "fail", f"run {run_id} {conclusion}"
    if mode in ("short", "early"):  # 3.6: an early-route release ran no in-game tests either
        ok, detail = ticket(ticket_record, sha)
        if not ok:
            return "fail", detail
        ids = [int(i) for i in ticket_record.get("focused") or []]
        return ("focused", ids) if ids else ("fail", f"the ticket for {sha[:9]} names no focused run")
    if mode in ("full", "bundle"):
        return "suite", None
    if mode == "affected":
        return "artifact", f"junit-affected-{sha}-{run_id}"
    return "fail", f"mode={mode}: no integration tests ran for this row"


def bundle_counts_source(mode):
    """Where the bundle row's scenario-class counts come from: "focused" (the ticket's focused runs) only for a short
    release, which ran no in-game tests and so has no JUnit XML of its own (#371); "run" (the release run's XML) else."""
    return "focused" if mode in ("short", "early") else "run"


def short_focused(record, sha, sha_tree, runs):
    """A short release's focused runs for its bundle row -> (run ids, lines) or (None, lines). The ticket must have
    passed for exactly this sha, and every focused run it names must be finished, green, and on this sha or on a
    commit with the same tree. runs: {run id: {"status", "conclusion", "headSha", "tree"}} ("tree" is the run
    commit's tree, "" when that commit isn't here). Any gap gives None: the row then fails as before."""
    ok, detail = ticket(record, sha)
    if not ok:
        return None, [detail]
    try:
        ids = [int(i) for i in record.get("focused") or []]
    except (TypeError, ValueError):
        return None, [f"the ticket for {sha[:9]} names a focused run that is not a run id: {record.get('focused')}"]
    if not ids:
        return None, [f"the ticket for {sha[:9]} names no focused run"]
    if not sha_tree:
        return None, [f"no tree for {sha[:9]}"]
    lines = [detail]
    for i in ids:
        r = runs.get(i)
        if r is None:
            return None, lines + [f"focused run {i}: not found"]
        if r.get("status") != "completed" or r.get("conclusion") != "success":
            return None, lines + [f"focused run {i}: {r.get('status')}/{r.get('conclusion')}, not green"]
        head, tree = r.get("headSha") or "", r.get("tree") or ""
        if tree != sha_tree:
            return None, lines + [f"focused run {i} on {head[:9]}: its tree {tree[:9] or '(commit not here)'} "
                                  f"is not {sha[:9]}'s tree {sha_tree[:9]}"]
        lines.append(f"focused run {i} on {head[:9]}: green, tree {tree[:9]} = {sha[:9]}'s")
    return ids, lines


def focused_artifact(head_sha, attempt):
    """The focused-xml artifact of a run's own attempt (focused-integ.yml uploads it with `if: always()` and the
    suffix run_attempt): a run red on attempt 1 and green on a rerun is judged by its green attempt, never attempt 1's
    red XML, and an attempt past 3 is read too (W3's review of 40d749477). None when the attempt is unknown."""
    try:
        a = int(attempt)
    except (TypeError, ValueError):
        return None
    return f"focused-xml-{head_sha}-{a}" if a >= 1 else None


def merge_focused(results):
    """results: [(run id, artifact name or None, {qualified class: (tests that ran, failures+errors)})] -> (counts or
    None, lines). Every run must give its focused-xml artifact with at least one class; the counts add up."""
    counts, lines = {}, []
    for rid, name, c in results:
        if not name or not c:
            return None, lines + [f"focused run {rid}: no focused-xml artifact with a test class"]
        lines.append(f"focused run {rid}: artifact {name}, {len(c)} classes")
        for k, (t, r) in c.items():
            t0, r0 = counts.get(k, (0, 0))
            counts[k] = (t0 + t, r0 + r)
    return (counts or None), lines


# Switched off unless asked for, so in CI they have a result but no test that ran. Any other such class is red.
SWITCHED_OFF = {"BotServerTest": "plays for a person at the keyboard, only with RSMOD_BOT=1",
                "StrictQuestReportTest": "the strict run's own report, only with STRICT_QUESTS=1"}


def recomputed(rc, mode, listed):
    """The mode affected_tests.py gave here; "unknown" (which equals no run's mode) when it failed or wrote no list."""
    return mode if rc == 0 and mode and (mode != "affected" or listed) else "unknown"


REUSED = "REUSED-BOOT run="


def reused_from(log):
    """The early run a run's `reused` job names (its log as (job, text)), or None. Two different ones: an error."""
    ids = {int(t.strip()[len(REUSED):]) for j, t in log
           if j == "reused" and t.strip().startswith(REUSED) and t.strip()[len(REUSED):].isdigit()}
    if len(ids) > 1:
        raise RuntimeError(f"a reused job names {len(ids)} runs")
    return ids.pop() if ids else None


REUSED_TREE = "REUSED-TREE run="


def reused_tree_from(log):
    """The release run main's `reused` job names (`REUSED-TREE run=<id> sha=<sha>`, tree_reuse.py), or None. Two
    different ones: an error. -> (id, sha)."""
    got = set()
    for j, t in log:
        t = t.strip()
        if j != "reused" or not t.startswith(REUSED_TREE):
            continue
        parts = t[len(REUSED_TREE):].split()
        if len(parts) == 2 and parts[0].isdigit() and parts[1].startswith("sha=") and len(parts[1]) == 44:
            got.add((int(parts[0]), parts[1][4:]))
    if len(got) > 1:
        raise RuntimeError(f"a reused job names {len(got)} release runs")
    return got.pop() if got else None


def _stands(name):
    return name in ("boot", "base") or name.startswith("base / ")  # "base": the whole called workflow, skipped


def with_reused(own, early):
    """A run's jobs [(name, conclusion)] with the early run's boot and base jobs in place of its own (skipped) ones."""
    if early is None:
        return own
    return [x for x in own if not _stands(x[0])] + [x for x in early if _stands(x[0])]


def with_reused_log(own, early):
    """The same for the log [(job, text)]: the early run's boot and base lines first, then this run's other lines."""
    if early is None:
        return own
    return [x for x in early if _stands(x[0])] + [x for x in own if not _stands(x[0])]


def selection_problems(classes, counts):
    """The picked classes that didn't pass in these results (verify.py's selected-tests row and short_release rule 5
    judge alike). counts: {class: (tests that ran, failures+errors)}. A selected helper class (a test file's non-test
    class) has no testcases of its own; every *Test class must have run, and none may be red. A class of SWITCHED_OFF
    may have no test that ran, or no result at all (12-23: focused runs leave StrictQuestReportTest out, it is the strict
    run's own report), as long as another picked class did run. Any other class without a result is red."""
    get = lambda c: counts.get(c, (0, 0))  # noqa: E731
    bad = [c for c in classes if (c.endswith("Test") and get(c)[0] < 1) or get(c)[1] > 0]
    if any(get(c)[0] for c in classes):
        bad = [c for c in bad if not (c in SWITCHED_OFF and get(c) == (0, 0))]
    return bad


def junit(classes, counts, name):
    """counts: {class: (tests that ran, failures+errors)}; selection_problems() judges."""
    get = lambda c: counts.get(c, (0, 0))  # noqa: E731
    bad = selection_problems(classes, counts)
    lines = [f"artifact {name}"] + [f"{c}: tests={get(c)[0]} failures={get(c)[1]}" for c in classes]
    lines += [f"{c} is switched off: {SWITCHED_OFF[c]}" for c in classes if c in SWITCHED_OFF and not get(c)[0]]
    return (not bad), lines, f"{len(classes)} class(es) from {name}" + (f"; not run/red: {bad}" if bad else "")


COUNT_CONTEXT = "release-count"
COUNT_WORKFLOW = ".github/workflows/release-count.yml"
COUNT_POSTER = "github-actions[bot]"  # who posts with a workflow's GITHUB_TOKEN
COUNT_LOOKBACK_H = 24  # runs created this long before the count are read: a job ends within 6 h (GitHub's limit)
COUNTED_WORKFLOWS = ("Focused integration", "Strict quests", "Batch boot", "Ticket checks")  # release-count.yml's `on:`
COUNT_RX = re.compile(r"RELEASE-COUNT ok sha=([0-9a-f]{9}) classes=(\d+)/(\d+) exceptions=(\d+) tests=(\d+) "
                      r"strict=(\d+)/(\d+)")


COUNT_SLACK_S = 5  # seconds of clock difference allowed between a status's time and its run's start/end


def _utc(x):
    """Epoch seconds of a GitHub `YYYY-MM-DDTHH:MM:SSZ` time, or None."""
    import datetime
    try:
        return datetime.datetime.strptime(x, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=datetime.timezone.utc).timestamp()
    except (TypeError, ValueError):
        return None


def count_statuses(statuses):
    """The release-count statuses, oldest first by (time, id): two in one second go by id, never by the API's order
    (3.2 review L1). verify.py reads its target from the last one."""
    return sorted((s for s in statuses if s.get("context") == COUNT_CONTEXT),
                  key=lambda s: (s.get("created_at") or "", s.get("id") or 0))


def release_count(sha, statuses, runs, target):
    """(D) 12-23: the release-count status replaces the manager's hand count. -> (ok, lines, detail).
    statuses: the commit's statuses (GitHub API, any order); runs: the workflow runs on sha [{name, status, updated_at,
    id}]; target: the run the newest count links to ({path, event, head_branch} or None when it can't be read).
    Refused: no count; not success; a count of another sha or without its numbers; a count not made by
    release-count.yml on main (a status anyone with a token posts is not one); a counted run still going; a count
    older than the newest counted run (it can't have seen that run)."""
    mine = count_statuses(statuses)
    if not mine:
        return False, [], f"no {COUNT_CONTEXT} status on {sha[:9]}: the count has not run"
    s = mine[-1]
    desc, at = s.get("description") or "", s.get("created_at") or ""
    lines = [f"status {s.get('state')} at {at} by {(s.get('creator') or {}).get('login')}: {desc}",
             f"target {s.get('target_url')}: {({k: v for k, v in (target or {}).items() if k != 'log'}) if target else None}"]
    if s.get("state") != "success":
        return False, lines, f"{COUNT_CONTEXT} is {s.get('state')}: {desc[:120]}"
    m = COUNT_RX.match(desc)
    if not m:
        return False, lines, f"{COUNT_CONTEXT} success without its numbers: {desc[:120]!r}"
    if m.group(1) != sha[:9]:
        return False, lines, f"{COUNT_CONTEXT} counted {m.group(1)}, not {sha[:9]}"
    if (s.get("creator") or {}).get("login") != COUNT_POSTER:
        # 12-24 review prep: a personal token can post this context with a real run's target_url; only the workflow's
        # GITHUB_TOKEN posts as github-actions[bot].
        return False, lines, f"{COUNT_CONTEXT} was posted by {(s.get('creator') or {}).get('login')!r}, not {COUNT_POSTER}"
    t = {k: v for k, v in (target or {}).items() if k != "log"}
    if not target or target.get("path") != COUNT_WORKFLOW or target.get("event") != "workflow_run" \
            or target.get("head_branch") != "main" or target.get("status") != "completed" \
            or target.get("conclusion") != "success":
        return False, lines, f"{COUNT_CONTEXT} was not posted by a finished green {COUNT_WORKFLOW} run on main: {t}"
    # The linked run must be the one that counted THIS sha and posted THIS verdict (its own log says so).
    log = [x.strip() for x in (target.get("log") or "").splitlines()]
    tied = (any(x.startswith(f"RELEASE-COUNT-PR sha={sha} open_prs=") for x in log)
            and any(x.startswith(desc) for x in log) and "RELEASE-COUNT-STATUS state=success" in log)
    if not tied:
        return False, lines, (f"run {s.get('target_url', '').rsplit('/', 1)[-1]} did not count {sha[:9]} to this verdict "
                              "(no RELEASE-COUNT-PR line for it, the verdict line or STATUS state=success in its log)")
    counted, picked, exc, tests, sok, sall = (int(x) for x in m.groups()[1:])
    if not tests or not counted:
        return False, lines, f"{COUNT_CONTEXT} counted nothing: classes={counted}/{picked} tests={tests}"
    ours = [r for r in runs if r.get("name") in COUNTED_WORKFLOWS]
    going = [r for r in ours if r.get("status") != "completed"]
    if going:
        return False, lines, f"run {going[0].get('id')} ({going[0].get('name')}) on {sha[:9]} is still {going[0].get('status')}"
    # B2 (3.2 review): the poster picks the status's time, so the count is aged by its run. The status must have been
    # posted while the target run ran (a replay of an old green status, posted later by any workflow token, is refused),
    # and every counted run must have ended before the counting run STARTED (it collected at its start).
    started, ended, posted = (_utc(x) for x in (target.get("run_started_at"), target.get("updated_at"), at))
    if None in (started, ended, posted):
        return False, lines, f"{COUNT_CONTEXT}: no time for the count or its run (started {target.get('run_started_at')}, " \
                             f"ended {target.get('updated_at')}, posted {at})"
    if not (started - COUNT_SLACK_S <= posted <= ended + COUNT_SLACK_S):
        return False, lines, (f"{COUNT_CONTEXT} was posted at {at}, outside its run's {target.get('run_started_at')} to "
                              f"{target.get('updated_at')} (a replayed status)")
    newer = [r for r in ours if _utc(r.get("updated_at")) is None or _utc(r.get("updated_at")) > started + COUNT_SLACK_S]
    if newer:
        n = max(newer, key=lambda r: r.get("updated_at") or "9")
        return False, lines, (f"the count (run started {target.get('run_started_at')}) is older than run {n.get('id')} "
                              f"({n.get('name')}, {n.get('updated_at')})")
    return True, lines, (f"counted {sha[:9]}: classes={counted}/{picked} exceptions={exc} tests={tests} "
                         f"strict={sok}/{sall}, newer than every counted run ({len(ours)})")


BASE_PARTS = ("base / static", "base / unit", "base / verdict")
INGAME = "base / ingame"


def base_ran(jobs, ingame):
    """Batch boot's own base succeeded in this run, every part listed once. ingame: what its in-game part may say. It is
    skipped when the six parts of the whole suite run those tests; "base / verdict" has checked that."""
    return (all([c for n, c in jobs if n == p] == ["success"] for p in BASE_PARTS)
            and [c for n, c in jobs if n == INGAME] in [[c] for c in ingame])


def suite_jobs(jobs, prefix):
    """The called suite's jobs. It lists its own `base` as skipped when Batch boot already ran base: that one row
    is left out, but only when every part of Batch boot's own base succeeded in this same run (so on this sha)."""
    ran = base_ran(jobs, ("success", "skipped"))
    return [(n, c) for n, c in jobs if n.startswith(prefix) and not (ran and (n, c) == (prefix + "base", "skipped"))]


def suite(run_id, event, conclusion, prefix, jobs, found, artifact, counts, ev_rc, ev_summary):
    """The whole suite as a called job of the run (`full / *` worker, `integ / *` bundle).
    jobs: [(name, conclusion)] of the run; found: signals in the prefix jobs' logs; artifact: the
    junit-xml name or None when it did not download; counts: xml counts; ev_rc: integ_evidence rc."""
    jobs = suite_jobs(jobs, prefix)
    lines = [f"run {run_id} {BB} event={event} conclusion={conclusion}"] + [f"job {n}: {c}" for n, c in jobs]
    problems = []
    if conclusion != "success":
        problems.append(f"run {conclusion}")
    if not any(n == prefix + "report" for n, _ in jobs) or len(jobs) < 2:
        problems.append(f"no `{prefix}*` shards + report jobs ({len(jobs)} found)")
    problems += [f"{n}={c}" for n, c in jobs if c != "success"]
    lines += [f"{s!r}: {v}" for s, v in found.items()]
    missing = [s for s, v in found.items() if v is None]
    if missing:
        problems.append(f"missing signal(s) {missing}")
    if not artifact:
        problems.append("no junit-xml artifact")
    else:
        red = sorted(c for c, (_, f) in counts.items() if f)
        lines += [f"artifact {artifact}: {len(counts)} classes, {sum(t for t, _ in counts.values())} testcases, red={red}"]
        lines += ev_summary
        if red:
            problems.append(f"red classes {red[:5]}")
        if ev_rc:
            problems.append("integration test files without results (integ_evidence)")
    detail = f"run {run_id} {prefix.strip(' /')} suite" + (f": {'; '.join(problems)}" if problems else " green")
    return (not problems), lines, detail


# A short release run stands its boot job's static steps down on a BOOTSTATIC twin (focused-integ.yml's boot-static job, the
# same tree): the signal lines those steps print are then in the twin's log, not the head's (12-25, carrier c3c51b5a9 / run
# 51723858694). local_check.py prints them there as `LOCAL-CHECK-SIGNAL <step>: <line>`, only for a step that ran green.
SIGNAL_PREFIX = "LOCAL-CHECK-SIGNAL "
TWIN_JOB = "boot-static"
# Signals no static step makes: the release's own boot must print them, never a twin (a test name such as "op_coverage:
# FAIL ..." in a green fixture step's output would otherwise stand in for the real line; review of f2625b766).
NOT_FROM_TWIN = ("op_coverage: ", "C1 FIXTURE OK: ", "BOOT OK after ")
# failures.py in the head's own boot, when its static steps stood down on a twin (failures.py:120), in place of
# `BOOT-STATIC steps=N`; the twin's boot-static job never runs failures.py.
BOOT_STATIC = "BOOT-STATIC steps="
BOOT_STATIC_TWIN_RX = re.compile(r"BOOT-STATIC twin=(\d+) steps=(\d+) \(all by run (\d+)\)")


def short_twin_signals(found, mode, reuse_state, twin_log, hit, head_log=()):
    """found {signal: text or None} from the head's own log (job boot). In mode=short, with reuse_lines.check ok and a
    BOOTSTATIC twin (green, same tree, a real source: reuse_lines decides all three), a missing signal counts when the
    twin's boot-static job printed it on a LOCAL-CHECK-SIGNAL line, except NOT_FROM_TWIN. hit = verify_modes.signal_hit
    (echo lines never count). A missing `BOOT-STATIC steps=` counts on the head's own boot line (head_log [(job, text)]),
    whole: `BOOT-STATIC twin=<id> steps=<N> (all by run <id>)`, both ids the twin's run, N > 0.
    twin_log [(job, text)] or None. Anything else leaves every missing signal missing. -> found, with those filled."""
    out = dict(found)
    if mode != "short" or not reuse_state or reuse_state[0] is not True or twin_log is None:
        return out
    twin = (reuse_state[2] or {}).get("BOOTSTATIC")
    if not twin:
        return out
    texts = [t for j, t in twin_log if j == TWIN_JOB and t.startswith(SIGNAL_PREFIX)]
    for s, v in found.items():
        if v is not None or s in NOT_FROM_TWIN:
            continue
        if s == BOOT_STATIC:
            for j, t in head_log:
                m = BOOT_STATIC_TWIN_RX.fullmatch(t.strip())
                if (j == "boot" and m and int(m.group(1)) == int(twin["run"]) == int(m.group(3))
                        and int(m.group(2)) > 0):
                    out[s] = f"head boot, steps by twin run {twin['run']}: {t.strip()}"
                    break
            continue
        t = next((t for t in texts if hit(s, t)), None)
        if t is not None:
            out[s] = f"twin run {twin['run']} {TWIN_JOB}: {t}"
    return out
