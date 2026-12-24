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
    if route == "early-shut":  # F4: a release with no integ run while the installed hook doesn't open the early route
        return "short", None, {"early-route": {"check": "early-route"}}
    if route == "early":  # F4 (12-24): a short release judged at the merge on its early run, no integ/ push
        rows.pop("integration", None)
        rows["early-route"] = {"check": "early-route"}  # V1-V4: route, main's short_release, the early run, the ticket
        rows["bundle"] = {"check": "bundle"}  # V5, with the early run as the head's push run
        rows["ticket"] = {"check": "ticket"}
        rows["release-count"] = {"check": "release-count"}
        return "short", None, rows
    if branch.startswith("integ/"):
        rows["bundle"] = {"check": "bundle"}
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
        # mode=full (bundle): release-count.yml has no selection to count and posts red; the integ suite row decides.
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
    if check in ("test-mode", "docs-only", "non-empty-diff", "bundle", "short-release", "ticket",
                 "release-count", "reused-checks", "early-route") + RAIL_ROWS:
        return check
    if name == "integration":
        return "suite" if mode in ("full", "bundle") else "none"
    if check == "ci-run":
        return "ci-run"
    if check == "junit":
        return "junit"
    return "none"


def ticket(record, sha):
    """A short release: the laptop's ticket (full_run_gate.py ticket) passed for exactly this sha. record: its JSON or None."""
    if record is None:
        return False, f"no ticket for {sha[:9]}: full_run_gate.py ticket <branch> first"
    if record.get("sha") != sha:
        return False, f"the ticket is for {str(record.get('sha'))[:9]}, not {sha[:9]}"
    if record.get("ok") is not True:
        return False, f"the ticket for {sha[:9]} did not pass: {(record.get('missing') or ['?'])[0]}"
    return True, f"ticket passed for {sha[:9]} (focused {record.get('focused')}, strict {record.get('strict')})"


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
    if mode == "short":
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
    return "focused" if mode == "short" else "run"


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


def release_count(sha, statuses, runs, target):
    """(D) 12-23: the release-count status replaces the manager's hand count. -> (ok, lines, detail).
    statuses: the commit's statuses (GitHub API, any order); runs: the workflow runs on sha [{name, status, updated_at,
    id}]; target: the run the newest count links to ({path, event, head_branch} or None when it can't be read).
    Refused: no count; not success; a count of another sha or without its numbers; a count not made by
    release-count.yml on main (a status anyone with a token posts is not one); a counted run still going; a count
    older than the newest counted run (it can't have seen that run)."""
    mine = sorted((s for s in statuses if s.get("context") == COUNT_CONTEXT), key=lambda s: s.get("created_at") or "")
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
    newer = [r for r in ours if (r.get("updated_at") or "") > at]
    if newer:
        n = max(newer, key=lambda r: r.get("updated_at") or "")
        return False, lines, f"the count ({at}) is older than run {n.get('id')} ({n.get('name')}, {n.get('updated_at')})"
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

# ---- F4 (release 3, 12-24): the early route, V1-V4 (design game-work/release3_f4_design.md) -------------------------
EARLY_ROUTE_VERSION = 1  # the record format this verify writes; the installed hook must declare the same number
INTEG_STEP = "push R to integ/<name> as today: the hook's ticket gate decides, and the integ run is the release run"
EARLY_JOBS = ("boot", "base / static", "base / unit", "base / verdict", "rail-gate")  # early_boot.NEEDED


def hook_int(text, name):
    """The int a module-level `name = <int literal>` sets in a hook file's text, read with ast, never run.
    -> (value or None, why). Refused: unparsable, no such name, two or more assignments (anywhere at module level,
    plain, annotated or augmented, or as a target among others), a value that isn't an int literal (True is a bool)."""
    import ast
    try:
        tree = ast.parse(text)
    except (SyntaxError, ValueError) as e:
        return None, f"the hook file does not parse: {e}"
    hits = []
    for n in ast.walk(tree):
        if isinstance(n, ast.Assign):
            for t in n.targets:
                names = [x.id for x in ast.walk(t) if isinstance(x, ast.Name)]
                hits += [n.value if isinstance(t, ast.Name) else None for x in names if x == name]
        elif isinstance(n, (ast.AnnAssign, ast.AugAssign)) and isinstance(n.target, ast.Name) and n.target.id == name:
            hits.append(None if isinstance(n, ast.AugAssign) else n.value)
        elif isinstance(n, (ast.FunctionDef, ast.ClassDef, ast.Import, ast.ImportFrom, ast.Global)):
            bound = [n.name] if isinstance(n, (ast.FunctionDef, ast.ClassDef)) else \
                [a.asname or a.name for a in n.names] if isinstance(n, (ast.Import, ast.ImportFrom)) else list(n.names)
            hits += [None for x in bound if x == name]
    if not hits:
        return None, f"no {name} in the hook file"
    if len(hits) > 1:
        return None, f"{name} is set {len(hits)} times in the hook file"
    v = hits[0]
    if not (isinstance(v, ast.Constant) and type(v.value) is int):
        return None, f"{name} is not an int literal"
    return v.value, f"{name} = {v.value}"


def early_capability(text):
    """V1's gate: the INSTALLED gate_eval.py declares EARLY_ROUTE = EARLY_ROUTE_VERSION. text None: no file."""
    if text is None:
        return False, "the installed hook has no gate_eval.py"
    v, why = hook_int(text, "EARLY_ROUTE")
    if v is None:
        return False, why
    if v != EARLY_ROUTE_VERSION:
        return False, f"the installed hook declares EARLY_ROUTE = {v}, this verify writes version {EARLY_ROUTE_VERSION}"
    return True, why


def release_chain(chain, main):
    """V1: R is a release when following first parents from R reaches origin/main through merges only.
    chain: [(sha, [parents])] from R down, as git gives them (at most a few). -> (ok, why)."""
    if not chain:
        return False, "no commits"
    for sha, parents in chain:
        if sha == main:
            return False, "R is main itself"
        if len(parents) < 2:
            return False, f"{sha[:9]} on R's first-parent line is not a merge (a worker head, or a hand-made commit)"
        if parents[0] == main:
            return True, f"{len(chain)} merge(s) on origin/main {main[:9]}"
    return False, f"R's first-parent line does not reach origin/main {main[:9]} within {len(chain)} commits"


def early_paths(paths):
    """D5 (review 12-24): the early route judges with R's own files, so R may change none of them: nothing under tools/
    or .github/ (the judge, its data lists, the workflows). Such a release takes the integ route. -> [problems]."""
    bad = [p for p in paths if p.startswith(("tools/", ".github/"))]
    return [f"R changes {len(bad)} file(s) under tools/ or .github/ (e.g. {bad[0]}): the early route judges with "
            "R's own copy of those"] if bad else []


def early_ticket(record, sha, now, max_age_h):
    """V4: the ticket for exactly R, as the hook's `judge` had it at the integ push: ok, at most max_age_h old (not from
    the future), integ_shape ok. -> (ok, why, {sha, age_h, integ_shape})."""
    if record is None:
        return False, f"no ticket for {sha[:9]}", None
    at = record.get("at")
    age = round((now - at) / 3600, 2) if isinstance(at, (int, float)) and not isinstance(at, bool) else None
    got = {"sha": record.get("sha"), "age_h": age, "integ_shape": record.get("integ_shape")}
    if record.get("sha") != sha:
        return False, f"the ticket is for {str(record.get('sha'))[:9]}, not {sha[:9]}", got
    if record.get("ok") is not True:
        return False, f"the ticket for {sha[:9]} did not pass", got
    if age is None:
        return False, "the ticket has no time", got
    if age < -0.05 or age > max_age_h:
        return False, f"the ticket is {age} h old (at most {max_age_h} h)", got
    if record.get("integ_shape") != "ok":
        return False, f"the ticket's integ_shape is {record.get('integ_shape')!r}, not 'ok'", got
    return True, f"ticket for {sha[:9]}, {age} h old, integ_shape ok", got


def early_run(runs, main, tree, decide):
    """V3: early_boot.decide on R's early runs (the newest decides; green, marked on this main, the five jobs success),
    then: its tree is R's, and every listed job is success (a skipped one only through a reuse_lines twin, already
    applied to `jobs` by the caller). runs: early_boot.runs_of rows plus `tree`. -> (ok, why, run row or None)."""
    rid, why = decide(runs, main)
    if rid is None:
        return False, why, None
    r = next(x for x in runs if x["id"] == rid)
    if r.get("tree") != tree:
        return False, f"early run {rid} is on tree {str(r.get('tree'))[:9]}, not R's {tree[:9]}", r
    bad = [f"{j} {r['jobs'].get(j, 'missing')}" for j in EARLY_JOBS if r["jobs"].get(j) != "success"]
    if bad:
        return False, f"early run {rid}: " + ", ".join(bad), r
    return True, why, r


def early_record(sha, main, run, ticket, short_line, judge_blobs):
    """The record's `early` section, each value as verify derived it (the hook re-derives each itself):
    sha = R; main = origin/main after verify's fetch (R^1 of the release line); early_run = the id early_boot.decide
    picked; early_main = the main that run's early-<R>-<main> artifact names; ticket = early_ticket's {sha, age_h,
    integ_shape}; short = the first line main's own short_release.py printed for R; judge_blobs = git blob ids of the
    judge files in the commit verify ran from."""
    return {"sha": sha, "main": main, "early_run": run["id"], "early_main": run["main"], "ticket": ticket,
            "short": short_line, "judge_blobs": judge_blobs, "version": EARLY_ROUTE_VERSION}
