#!/usr/bin/env python3
"""Bundle record check (R1 bundle part, v8 §4; rules from the manager's reviewed answer, 2026-12-12).

For an integ/** head, every constituent branch merged into the bundle must itself have passed the
gate. Walks `git log --first-parent base..sha` with base = merge-base(origin/main, sha):
  (a) a first-parent commit that is not a two-parent merge fails: a non-merge (a squashed or
      cherry-picked constituent, or a direct fixup on the bundle) would otherwise be invisible, and
      an octopus merge would hide every parent after the second from (c);
  (b) a merge whose second parent is already in origin/main is skipped (merging main in is not a
      constituent);
  (c) every other merge's second parent needs a check record on that exact sha: all checks rows
      passing, a non-null Batch boot run id, and review verdict SHIP.
Pure apart from git (run in `repo`) and `load(sha) -> record dict`, so tools/ci/bundle_check_test.py
can drive it with a scratch repo and fake records. verify.py calls it with check_record.load.
"""
import subprocess


def git(repo, *args, check=True):
    r = subprocess.run(["git", "-C", repo, *args], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode != 0:
        raise RuntimeError(f"git {' '.join(args[:3])}: {r.stderr.strip()[:200]}")
    return r


def record_problems(rec):
    """Why a constituent's record does not count as gated (empty list = it does)."""
    out = []
    checks = rec.get("checks") or {}
    results = checks.get("results") or []
    if not checks or not results:
        out.append("no checks record")
    else:
        bad = [r.get("feature") for r in results if r.get("status") != "pass"]
        if bad:
            out.append(f"checks not passing: {bad}")
        if not checks.get("run"):
            out.append("checks record has no Batch boot run id")
    verdict = (rec.get("review") or {}).get("verdict")
    if verdict != "SHIP":
        out.append(f"review verdict {verdict or 'missing'} (needs SHIP)")
    return out


def check(repo, sha, load, main_ref="origin/main"):
    """-> (ok, evidence lines, detail)."""
    base = git(repo, "merge-base", main_ref, sha).stdout.strip()
    commits = git(repo, "log", "--first-parent", "--format=%H %P", f"{base}..{sha}").stdout.split("\n")
    lines, problems, constituents = [f"base {base} ({main_ref} merge-base)"], [], 0
    for row in filter(None, commits):
        c, *parents = row.split()
        subject = git(repo, "log", "-1", "--format=%s", c).stdout.strip()
        if len(parents) != 2:
            kind = "not a merge" if len(parents) < 2 else f"octopus merge ({len(parents)} parents)"
            problems.append(f"{kind} {c[:9]} on the bundle line")
            lines.append(f"FAIL {c[:9]} {kind}: {subject[:80]}")
            continue
        second = parents[1]
        if git(repo, "merge-base", "--is-ancestor", second, main_ref, check=False).returncode == 0:
            lines.append(f"skip {c[:9]} merges {second[:9]} (already in {main_ref}): {subject[:60]}")
            continue
        constituents += 1
        rec = load(second) or {}
        checks = rec.get("checks") or {}
        why = record_problems(rec)
        lines.append(f"{'FAIL' if why else 'ok  '} branch={checks.get('branch') or '?'} sha={second} "
                     f"run={checks.get('run')} review={(rec.get('review') or {}).get('verdict')}"
                     + (f" -- {'; '.join(why)}" if why else ""))
        if why:
            problems.append(f"{second[:9]}: {'; '.join(why)}")
    if not constituents and not problems:
        problems.append("no constituent merges in the bundle")
    detail = f"{constituents} constituent(s)" + (f"; {'; '.join(problems)}" if problems else ", all gated")
    return (not problems), lines, detail
