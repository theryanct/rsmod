#!/usr/bin/env python3
"""Shared merge/deploy gate (v8 §4 R2a, decision 2; 2026-12-12). One evaluation for the merge hook
(~/.claude/hooks/merge_gate.py) and the deploy script, so the two can never judge a commit apart.

Pure core (no git, gh, files or clock; pinned by tools/ci/gate_eval_test.py in Batch boot):
  eval_head(rec, *, sha, pinned, pr_paths, pr_checks, evidence_ok, require) -> {"ok", "problems"}
      merge_gate.gate()'s rules, same order, same messages. The hook keeps its own PR lookup, the
      "#num @ sha" prefix and the record path in its deny text.
  eval_range(live_head, steps) -> {"ok", "last_good", "stop", "steps"}
      every first-parent commit from the live HEAD (exclusive) to the target (inclusive), oldest
      first: a step passes iff it maps to a PR head, that head passes eval_head, and the head's tree
      equals the merged commit's tree. last_good ends the longest passing prefix (live_head when none
      passes or the range is empty). Overrides are not here: the deploy script applies and logs them.

I/O adapter (not pure, not run in fixtures except ancestry_error): collect(), ancestry_error().
The runtime copy the hook and deploy script import is installed from origin/main, never a branch.
"""
import json
import os
import subprocess


# Release 3 F4: verify.py may vouch for a short release by its early run (route "early", no integ/ push). verify opens that
# route only when the installed gate_eval declares this version (read with ast: one int assignment), so the hook can never
# take an early record without the refusals below. A later record format bumps it.
EARLY_ROUTE = 1
# 3.6 review (2): no `short` field: the record's own word is never evidence. The early run asks MAIN's short_release.py and
# leaves the mark early-short-<sha>-<main>-a<attempt> only on its yes (batch-boot.yml, rail-gate); early_facts reads it.
EARLY_FIELDS = ("sha", "main", "early_run", "early_main", "ticket", "judge_blobs", "version")
# 3.6 D5: a release that changes anything here is never early (rule 2 of a short release), checked by the gate itself on
# the PR's own file list, so an R can't bring its own judge or workflows.
EARLY_SHUT_PATHS = ("tools/", ".github/")
# tools/ci/early_boot.py's NEEDED and its artifact mark, copied: this file is installed alone (gate_eval_test.py pins both).
EARLY_JOBS = ("boot", "base / static", "base / unit", "base / verdict", "rail-gate")
EARLY_MAX_RUNS = 5


def early_mark(names, sha):
    """The main an early run was judged on, from its artifact names (early-<sha>-<main>); None: none; "two": more."""
    pre = f"early-{sha}-"
    hits = sorted(n[len(pre):] for n in names if n.startswith(pre) and len(n) == len(pre) + 40)
    return hits[-1] if len(hits) == 1 else (None if not hits else "two")


def rail_attempt(jobs):
    """The attempt of the run's newest rail-gate job (GitHub's filter=latest job objects), or None: none, two, or no plain
    int >= 1. tools/ci/verify_logic.rail_attempt, copied (3.6 writer review (4))."""
    a = [j.get("run_attempt") for j in jobs if j.get("name") == "rail-gate"]
    return a[0] if len(a) == 1 and type(a[0]) is int and a[0] >= 1 else None


def short_mark(names, sha, main, attempt):
    """Whether an early run left main's short_release yes for exactly [sha] on exactly [main] (3.6 review (2)), in
    rail-gate's newest attempt: the mark is early-short-<sha>-<main>-a<attempt> (batch-boot.yml). An earlier attempt's
    mark stays listed after a rerun and does not count; an unknown attempt is no mark (3.6 writer review (4))."""
    if type(attempt) is not int or attempt < 1:
        return False
    return f"early-short-{sha}-{main}-a{attempt}" in names


def early_pick(runs, main):
    """tools/ci/early_boot.decide, copied (gate_eval_test.py runs both on the same runs): the NEWEST push run on early/** of
    the commit decides, also an unfinished or unmarked one. -> (id or None, why)."""
    if not runs:
        return None, "no early run of this commit"
    r = max(runs, key=lambda r: (r["created_at"], r["id"]))
    if r["status"] != "completed":
        return None, f"the newest early run {r['id']} is {r['status']}"
    if r["conclusion"] != "success":
        return None, f"the newest early run {r['id']} is {r['conclusion']}"
    if r.get("main") is None:
        return None, f"the newest early run {r['id']} has no early mark"
    if r["main"] != main:
        return None, f"the newest early run {r['id']} was judged on main {str(r['main'])[:9]}, main is {main[:9]} now"
    bad = [f"{j} {r['jobs'].get(j, 'missing')}" for j in EARLY_JOBS if r["jobs"].get(j) != "success"]
    if bad:
        return None, f"the newest early run {r['id']}: " + ", ".join(bad)
    return r["id"], f"run {r['id']} booted this commit on this main"


def early_problems(c, sha, facts, pr_paths):
    """[problems] of a check record on the early route. Every value is checked against what the gate read itself (3.6 D6),
    never against another field of the same record. facts: early_facts() for this commit, or None when they could not be
    read in time (then the route is refused). pr_paths: the PR's own file list, or None (refused)."""
    e = c.get("early")
    if not isinstance(e, dict) or any(k not in e for k in EARLY_FIELDS):
        return ["early route: the record lacks " + ", ".join(k for k in EARLY_FIELDS if not isinstance(e, dict) or k not in e)]
    out = []
    v = e["version"]
    if type(v) is not int or v != EARLY_ROUTE:
        out.append(f"early route: record version {v!r}, this gate reads version {EARLY_ROUTE}")
    if e["sha"] != sha:
        out.append("early route: the record is for another commit")
    if pr_paths is None:
        out.append("early route: the PR's file list could not be read")
    else:
        shut = sorted(x for x in pr_paths if x and x.startswith(EARLY_SHUT_PATHS))
        if shut:
            out.append("early route: the release changes " + ", ".join(shut[:3]) + " (never early: integ route)")
    if facts is None:
        return out + ["early route: main, its judge files, the early runs or the ticket could not be read here in time (refused)"]
    main = facts.get("main")
    if not main or e["main"] != main:
        out.append(f"early route: the record's main {str(e['main'])[:9]} is not main {str(main)[:9]} as the gate read it")
    if e["early_main"] != main:
        out.append(f"early route: the early run was judged on main {str(e['early_main'])[:9]}, not {str(main)[:9]}")
    picked, why = early_pick(facts.get("runs") or [], main or "")
    if picked is None or e["early_run"] != picked:
        out.append(f"early route: the record names early run {e['early_run']}, the gate's pick is {picked} ({why})")
    elif next((r.get("short") for r in facts.get("runs") or [] if r.get("id") == picked), None) is not True:
        out.append(f"early route: early run {picked} left no mark of main's short_release yes on this main")
    # 3.6 review (3): R holds main. The marks say which main the run saw, not that R descends from it.
    behind = facts.get("behind")
    if type(behind) is not int or behind != 0:
        out.append(f"early route: R is not built on main ({behind!r} commit(s) of main missing, by GitHub's compare)")
    out += ticket_problems(e["ticket"], sha, facts.get("ticket"), facts.get("max_age_h"), facts.get("now"))
    mine = e["judge_blobs"] if isinstance(e["judge_blobs"], dict) else {}
    theirs = facts.get("blobs")
    if not isinstance(theirs, dict) or set(theirs) != set(JUDGE_FILES) or "missing" in theirs.values():
        out.append("early route: main's judge files could not all be read (refused)")
    elif mine != theirs:
        bad = sorted(k for k in set(mine) | set(theirs) if mine.get(k) != theirs.get(k))
        out.append("early route: judged by another copy than main's: " + (", ".join(bad[:3]) or "no files"))
    return out


def ticket_problems(rec_ticket, sha, real, max_age_h, now):
    """The ticket: the record's copy must name this commit, and the REAL ticket file (the one the owner's full-run gate
    writes) must be for it, passed, integ_shape ok, and at most max_age_h old at [now] (B4: the record's own age_h is
    never read)."""
    out = []
    if not isinstance(rec_ticket, dict) or rec_ticket.get("sha") != sha:
        out.append("early route: the record's ticket is not for this commit")
    if not isinstance(real, dict):
        return out + ["early route: no ticket file for this commit"]
    if real.get("sha") != sha:  # 3.6 review: the file's name is not proof; its own sha must be this commit's
        out.append("early route: the ticket file names another commit")
    if real.get("ok") is not True:
        out.append("early route: the ticket for this commit did not pass")
    if real.get("integ_shape") != "ok":
        out.append(f"early route: the ticket's integ_shape is {real.get('integ_shape')!r}, not ok")
    at = real.get("at")
    import math
    if (type(max_age_h) not in (int, float) or type(now) not in (int, float) or type(at) not in (int, float)
            or not all(math.isfinite(x) for x in (max_age_h, now, at)) or max_age_h <= 0):
        out.append("early route: the ticket's age can't be told")  # a NaN or infinite one too (3.6 review)
    elif at > now + 60:
        out.append("early route: the ticket is from the future")
    elif now - at > max_age_h * 3600:
        out.append(f"early route: the ticket is older than {max_age_h} h")
    return out


def laptop_evidence_ok(path):
    """Evidence files live on the laptop (~/.claude/checks/evidence); anywhere else this fails closed."""
    return os.path.isfile(path) and os.path.getsize(path) > 0


def eval_head(rec, *, sha, pinned, pr_paths, pr_checks, evidence_ok, require, early=None):
    """rec: check record dict ({} if none). pr_paths: `gh pr diff --name-only` lines, or None if
    unreadable. pr_checks: [{"name", "state"}] from `gh pr checks --json name,state`, or None.
    require: merge-gate.json's list for the repo (no default: both callers pass it).
    early: early_facts() for a record on the early route (early_problems); None refuses that route. Any other route
    value (verify writes "normal", "docs", ...) is judged exactly as before the early route existed (install review B1)."""
    problems = []
    if not pinned or not sha.startswith(pinned.lower()) or len(pinned) < 7:
        problems.append(f'add --match-head-commit {sha} so only the checked commit can merge')
    if 'checks' in require:
        c = rec.get('checks')
        if not c:
            problems.append('no check run recorded for this commit')
        else:
            if pr_paths is None:
                problems.append('could not read the PR file list')
            elif sorted(x for x in pr_paths if x) != sorted(c.get('paths') or []):
                problems.append('recorded changed paths differ from the PR diff (re-run ci/verify.py on this commit, default base)')
            if c.get('route') == 'early':
                problems += early_problems(c, sha, early, pr_paths)
            touched = c.get('touched') or []
            res = {r['feature']: r for r in c.get('results', [])}
            if not touched:
                problems.append('check run lists no touched features')
            for f in touched:
                r = res.get(f)
                if not r:
                    problems.append(f'{f}: not run'); continue
                if r.get('status') != 'pass':
                    problems.append(f"{f}: {r.get('status')} ({r.get('detail', '')[:120]})"); continue
                if not [e for e in r.get('evidence', []) if evidence_ok(e)]:
                    problems.append(f'{f}: passed but no evidence file (did it run?)')
    if 'review' in require:
        rv = rec.get('review')
        if not rv:
            problems.append('no independent review recorded for this commit')
        elif rv.get('verdict') != 'SHIP':
            problems.append(f"review verdict is {rv.get('verdict')}, needs SHIP on this exact commit")
    if pr_checks is None:
        problems.append('could not read GitHub CI checks (none yet, or still running)')
    else:
        bad = [f"{x['name']}={x['state']}" for x in pr_checks if x['state'] not in ('SUCCESS', 'SKIPPED', 'NEUTRAL')]
        if bad:
            problems.append('GitHub CI not green: ' + ', '.join(bad))
    return {"ok": not problems, "problems": problems}


def step_reasons(step):
    """Why one range step fails ([] = it passes)."""
    reasons = []
    if not step.get("pr") or not step.get("head"):
        reasons.append("no PR maps to this commit")
    if not step.get("commit_tree") or not step.get("head_tree"):
        reasons.append("tree unknown for the commit or its PR head")
    elif step["commit_tree"] != step["head_tree"]:
        reasons.append("PR head tree differs from the merged tree (head was not up to date)")
    he = step.get("head_eval")
    if he is None:
        if step.get("head"):
            reasons.append("PR head not evaluated")
    elif not he.get("ok"):
        reasons += he.get("problems") or ["PR head failed the gate"]
    return reasons


def eval_range(live_head, steps):
    """steps: [{"commit", "commit_tree", "pr", "head", "head_tree", "head_eval"}], oldest first."""
    out, last_good, stop = [], live_head, None
    for s in steps:
        reasons = step_reasons(s)
        out.append(dict(s, ok=not reasons, reasons=reasons))
        if reasons and stop is None:
            stop = {"commit": s.get("commit"), "pr": s.get("pr"), "reasons": reasons}
        if stop is None:
            last_good = s["commit"]
    return {"ok": stop is None, "last_good": last_good, "stop": stop, "steps": out}


# ---- I/O adapter -------------------------------------------------------------------------------

def _run(args, cwd, timeout=60):
    try:
        r = subprocess.run(args, cwd=cwd, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout)
    except Exception:  # noqa: BLE001 - a hung or missing tool is no answer
        return None
    return r.stdout.strip() if r.returncode == 0 else None


# The files that decide the early route: tools/ci/judge_files.py's JUDGE_FILES (code + data), copied here because this file
# is installed alone (judge_files_test.py fails when the two lists differ).
JUDGE_FILES = (
    "tools/ci/affected_tests.py", "tools/ci/baseline_ratchet.py", "tools/ci/bundle_check.py", "tools/ci/daily.py",
    "tools/ci/early_boot.py", "tools/ci/file_trace.py", "tools/ci/full_count.py", "tools/ci/gh_logs.py", "tools/ci/integ_evidence.py", "tools/ci/judge_files.py",
    "tools/ci/list_keys.py", "tools/ci/op_new.py", "tools/ci/rail_rows.py", "tools/ci/release_evidence.py",
    "tools/ci/reuse_lines.py", "tools/ci/short_release.py", "tools/ci/stage_invisible.py", "tools/ci/ticket_checks.py",
    "tools/ci/tools_only.py", "tools/ci/uses.py", "tools/ci/verify.py", "tools/ci/verify_logic.py", "tools/ci/verify_modes.py",
    "tools/ci/boot_checks.txt", "tools/ci/climb_unpaired.tsv", "tools/ci/core_paths.tsv", "tools/ci/dod_done_baseline.txt",
    "tools/ci/dod_journal_baseline.txt", "tools/ci/features.toml", "tools/ci/must_pick.tsv",
    "tools/ci/notice_places_allow.tsv", "tools/ci/special_weapons.tsv",
    "tools/ci/standard_set.txt", "tools/ci/strict_gate_baseline.tsv", "tools/ci/sweeps.tsv", "tools/ci/test_times.tsv",
    "tools/ci/tools_only_paths.tsv",
    "tools/quest-check/npc_anim_skeletons_allow.tsv", "tools/quest-check/op_coverage_allow.tsv",
    "tools/quest-check/op_coverage_baseline.tsv", "tools/quest-check/qh_allow_grandfathered.tsv",
    "tools/quest-check/qh_semantic_allow.tsv", "tools/quest-check/qh_steps.tsv",
    "tools/quest-check/stage_invisible_baseline.tsv", "tools/quest-check/stage_invisible_skip_allow.tsv",
    "tools/quest-check/step_invisible_baseline.tsv",
)
# The whole early lookup must end well inside the merge hook's 90 s, beside v30's own calls (at most ~48 s): past this the
# route is refused, never left undecided (install review B3).
EARLY_BUDGET_S = 30
EARLY_CALL_S = 8
TICKETS = os.path.join(os.path.expanduser("~"), ".claude", "checks", "full-run-gate", "tickets")
# The owner's installed full-run gate (the merge hook and the deploy both run on the laptop, beside it).
FULL_RUN_GATE = os.path.join(os.path.expanduser("~"), ".claude", "hooks", "full_run_gate.py")


class Budget:
    """One deadline for every call of a lookup; each call gets at most EARLY_CALL_S of what is left."""
    def __init__(self, total=EARLY_BUDGET_S, clock=None):
        import time
        self.clock = clock or time.monotonic
        self.end = self.clock() + total

    def left(self):
        t = self.end - self.clock()
        if t <= 0:
            raise TimeoutError("the early lookup ran out of time")
        return min(EARLY_CALL_S, t)


def gh_api(path, budget, run=subprocess.run):
    """One bounded GitHub read (the owner's gh login, a fixed repo path: no git checkout, no origin, no ref written)."""
    r = run(["gh", "api", path], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=budget.left())
    if r.returncode:
        raise RuntimeError(f"gh api {path.split('?')[0]}: {r.stderr.strip()[:120]}")
    return json.loads(r.stdout)


def max_age_h(path=FULL_RUN_GATE):
    """MAX_AGE_H of the installed full-run gate, read with ast (one int assignment), never imported; None otherwise."""
    import ast
    try:
        with open(path, encoding="utf-8") as f:
            tree = ast.parse(f.read())
    except (OSError, SyntaxError, ValueError):
        return None
    # Pinned (3.6 review): exactly one top-level binding of the name in any form (plain, annotated, augmented, in a
    # tuple), and that one a plain `MAX_AGE_H = <positive int literal>`; anything else is unreadable (None).
    binds = []
    for n in tree.body:
        targets = n.targets if isinstance(n, ast.Assign) else [n.target] if isinstance(n, (ast.AnnAssign, ast.AugAssign)) else []
        if any(isinstance(x, ast.Name) and x.id == "MAX_AGE_H" for t in targets for x in ast.walk(t)):
            binds.append(n)
    if len(binds) != 1:
        return None
    n = binds[0]
    ok = (isinstance(n, ast.Assign) and len(n.targets) == 1 and isinstance(n.targets[0], ast.Name)
          and isinstance(n.value, ast.Constant) and type(n.value.value) is int and n.value.value > 0)
    return n.value.value if ok else None


def read_ticket(sha, folder=TICKETS):
    try:
        with open(os.path.join(folder, sha + ".json"), encoding="utf-8") as f:
            t = json.load(f)
    except (OSError, ValueError):
        return None
    return t if isinstance(t, dict) else None


def early_facts(repo, sha, *, main=None, now=None, api=gh_api, budget=None, ticket=read_ticket, age=max_age_h):
    """What the gate reads ITSELF for an early record (3.6 D6, D8): main's sha (GitHub's main now, or [main] given: at
    deploy the merge's first parent), the blob ids of main's judge files, R's early runs, the real ticket file and the full-run
    gate's MAX_AGE_H, with [now], and how many of main's commits R lacks (compare main...R). Every call is bounded by one
    budget. -> facts, or None on any error or timeout. The marks live 3 days (batch-boot.yml): a deploy later than that
    finds none and is refused, by design."""
    import time
    try:
        budget = budget or Budget()
        if main is None:
            main = api(f"repos/{repo}/branches/main", budget)["commit"]["sha"]
        blobs = dict.fromkeys(JUDGE_FILES, "missing")
        for d in sorted({os.path.dirname(p) for p in JUDGE_FILES}):
            for x in api(f"repos/{repo}/contents/{d}?ref={main}", budget):
                if x.get("type") == "file" and x.get("path") in blobs:
                    blobs[x["path"]] = x["sha"]
        behind = api(f"repos/{repo}/compare/{main}...{sha}", budget).get("behind_by")
        got = api(f"repos/{repo}/actions/workflows/batch-boot.yml/runs?head_sha={sha}&event=push&per_page=100", budget)
        mine = [w for w in got.get("workflow_runs", []) if w.get("head_sha") == sha
                and str(w.get("head_branch", "")).startswith("early/")]
        if got.get("total_count", 0) > len(got.get("workflow_runs", [])) or len(mine) > EARLY_MAX_RUNS:
            raise RuntimeError(f"too many runs of {sha[:9]} to read in time")
        runs = []
        for w in mine:
            arts = api(f"repos/{repo}/actions/runs/{w['id']}/artifacts?per_page=100", budget)
            js = api(f"repos/{repo}/actions/runs/{w['id']}/jobs?filter=latest&per_page=100", budget)
            for what, got_ in (("artifacts", arts), ("jobs", js)):  # a list cut short is not read (3.6 writer review (3))
                if got_.get("total_count", 0) > len(got_.get(what, [])):
                    raise RuntimeError(f"over {len(got_.get(what, []))} {what} of run {w['id']}")
            names = [a["name"] for a in arts.get("artifacts", [])]
            runs.append({"id": w["id"], "status": w["status"], "conclusion": w["conclusion"], "created_at": w["created_at"],
                         "main": early_mark(names, sha),
                         "short": short_mark(names, sha, main, rail_attempt(js.get("jobs", []))),
                         "jobs": {j["name"]: j["conclusion"] for j in js.get("jobs", [])}})
        return {"main": main, "blobs": blobs, "runs": runs, "behind": behind, "ticket": ticket(sha), "max_age_h": age(),
                "now": time.time() if now is None else now}
    except Exception:  # noqa: BLE001 - anything unread refuses the route (fail closed), never leaves it undecided
        return None


def ancestry_error(cwd, live_head, target):
    """None when target is live_head or descends from it; else why the range is refused (a diverged
    or rolled-back target is a failure, never an empty pass)."""
    try:
        r = subprocess.run(["git", "merge-base", "--is-ancestor", live_head, target], cwd=cwd, capture_output=True, timeout=60)
    except Exception:  # noqa: BLE001
        return f"git merge-base failed for {live_head[:9]}..{target[:9]}"
    if r.returncode == 0:
        return None
    if r.returncode == 1:
        return f"target {target[:9]} does not descend from live HEAD {live_head[:9]} (diverged or rolled back)"
    return f"git merge-base failed for {live_head[:9]}..{target[:9]}"


def _tree(cwd, rev):
    return _run(["git", "rev-parse", f"{rev}^{{tree}}"], cwd)


def collect(repo, live_head, target, cwd, *, require, load_record, evidence_ok=laptop_evidence_ok, facts=early_facts):
    """-> (steps, error). error set (and steps None) when the range itself is refused."""
    err = ancestry_error(cwd, live_head, target)
    if err:
        return None, err
    revs = _run(["git", "rev-list", "--first-parent", "--reverse", f"{live_head}..{target}"], cwd)
    if revs is None:
        return None, "git rev-list failed"
    steps = []
    for c in [x for x in revs.split("\n") if x]:
        step = {"commit": c, "commit_tree": _tree(cwd, c), "pr": None, "head": None, "head_tree": None, "head_eval": None}
        pulls = _run(["gh", "api", f"repos/{repo}/commits/{c}/pulls"], cwd)
        merged = [p for p in json.loads(pulls or "[]") if p.get("merge_commit_sha") == c and p.get("merged_at")]
        if len(merged) == 1:
            n, head = merged[0]["number"], merged[0]["head"]["sha"]
            step.update(pr=n, head=head)
            _run(["git", "fetch", "-q", "origin", f"pull/{n}/head"], cwd)  # deleted branches too
            step["head_tree"] = _tree(cwd, head)
            diff = _run(["gh", "pr", "diff", str(n), "-R", repo, "--name-only"], cwd)
            checks = _run(["gh", "pr", "checks", str(n), "-R", repo, "--json", "name,state"], cwd)
            rec = load_record(head) or {}
            early = None
            if (rec.get("checks") or {}).get("route") == "early":
                # 3.6 D8: at deploy, main is what it was at the merge: the merge commit's first parent, and the ticket's
                # age is told at the merge's time, not today's.
                first = _run(["git", "rev-parse", f"{c}^1"], cwd)
                when = _run(["git", "show", "-s", "--format=%ct", c], cwd)
                early = facts(repo, head, main=first, now=float(when)) if first and when and when.isdigit() else None
            step["head_eval"] = eval_head(
                rec, sha=head, pinned=head,
                pr_paths=None if diff is None else diff.split("\n"),
                pr_checks=None if checks is None else json.loads(checks or "[]"),
                evidence_ok=evidence_ok, require=require, early=early)
        steps.append(step)
    return steps, None
