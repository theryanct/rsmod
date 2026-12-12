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


def laptop_evidence_ok(path):
    """Evidence files live on the laptop (~/.claude/checks/evidence); anywhere else this fails closed."""
    return os.path.isfile(path) and os.path.getsize(path) > 0


def eval_head(rec, *, sha, pinned, pr_paths, pr_checks, evidence_ok, require):
    """rec: check record dict ({} if none). pr_paths: `gh pr diff --name-only` lines, or None if
    unreadable. pr_checks: [{"name", "state"}] from `gh pr checks --json name,state`, or None.
    require: merge-gate.json's list for the repo (no default: both callers pass it)."""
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

def _run(args, cwd):
    r = subprocess.run(args, cwd=cwd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    return r.stdout.strip() if r.returncode == 0 else None


def ancestry_error(cwd, live_head, target):
    """None when target is live_head or descends from it; else why the range is refused (a diverged
    or rolled-back target is a failure, never an empty pass)."""
    r = subprocess.run(["git", "merge-base", "--is-ancestor", live_head, target], cwd=cwd, capture_output=True)
    if r.returncode == 0:
        return None
    if r.returncode == 1:
        return f"target {target[:9]} does not descend from live HEAD {live_head[:9]} (diverged or rolled back)"
    return f"git merge-base failed for {live_head[:9]}..{target[:9]}"


def _tree(cwd, rev):
    return _run(["git", "rev-parse", f"{rev}^{{tree}}"], cwd)


def collect(repo, live_head, target, cwd, *, require, load_record, evidence_ok=laptop_evidence_ok):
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
            step["head_eval"] = eval_head(
                load_record(head) or {}, sha=head, pinned=head,
                pr_paths=None if diff is None else diff.split("\n"),
                pr_checks=None if checks is None else json.loads(checks or "[]"),
                evidence_ok=evidence_ok, require=require)
        steps.append(step)
    return steps, None
