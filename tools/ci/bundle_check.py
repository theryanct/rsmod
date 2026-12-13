#!/usr/bin/env python3
"""Bundle record check (R1 bundle part, v8 §4; option B, manager's final spec 2026-12-13).

For an integ/** head, every constituent merged into the bundle must carry its own reviewed SHIP, its
rail rows are recomputed here from git, and the bundle head itself must have a green push run.
Walks `git log --first-parent base..sha` with base = merge-base(origin/main, sha):
  (a) a first-parent commit that is not a two-parent merge fails: a non-merge (a squashed or
      cherry-picked constituent, or a direct fixup on the bundle) would otherwise be invisible, and
      an octopus merge would hide every parent after the second;
  (b) a merge whose second parent is already in origin/main is skipped (merging main in is not a
      constituent);
  (i) every other merge's second parent (a constituent) needs a review record on that exact sha
      written by tools/ci/record_ship.py: verdict SHIP, the SHIP file's text, and its sha256, which
      must match the text. A delta review (a `delta: <base sha>` line) counts only if it also names
      `sha: <the constituent's full sha>` and its base is a full sha that is an ancestor of it;
  (ii) the constituent's ratchet-guard, ci-rail and diff-requires rows, decided on
      merge-base(origin/main, item)..item against that SHIP text (pure git: `rail(item, text)`);
  (iii) its scenario-test classes each ran (>= 1 testcase, none red) in the bundle run's JUnit XML;
  (iv) the bundle head has a finished push Batch boot run from an integ/** branch that concluded
      success, with every `integ / *` job (shards + report), boot (with its C1 op_coverage line)
      and rail-gate green;
  (v) every merge on the line is clean: `git merge-tree --write-tree` of its two parents gives the
      merge commit's own tree. A merge that differs (a resolved conflict, or anything added in the
      merge) needs a SHIP record on the merge commit itself, as (i);
  (vi) only records keyed by these shas and the run of this head sha are read: a rebuilt bundle
      (a new head) needs its own run.
Pure apart from git (run in `repo`) and the callables verify.py passes in, so
tools/ci/bundle_check_test.py can drive it with a scratch repo and fakes.
"""
import hashlib
import re
import subprocess

SHA_RX = re.compile(r"^[0-9a-f]{40}$")
INTEG_JOB = "integ / "
C1_LINE = "op_coverage: "


def git(repo, *args, check=True):
    r = subprocess.run(["git", "-C", repo, *args], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode != 0:
        raise RuntimeError(f"git {' '.join(args[:3])}: {r.stderr.strip()[:200]}")
    return r


def ship_lines(text):
    """{key: value} for `sha:` and `delta:` lines (first of each)."""
    out = {}
    for line in (text or "").splitlines():
        k, sep, v = line.strip().partition(":")
        if sep and k.strip() in ("sha", "delta") and v.strip():
            out.setdefault(k.strip(), v.strip().split()[0])
    return out


def review_problems(rec, sha, is_ancestor):
    """Why a review record does not count for `sha` under (i) (empty list = it does).
    is_ancestor(a, b) -> bool: a is an ancestor of b."""
    rev = rec.get("review") or {}
    verdict = rev.get("verdict")
    if verdict != "SHIP":
        return [f"review verdict {verdict or 'missing'} (needs SHIP)"]
    text, digest = rev.get("ship_text"), rev.get("ship_sha256")
    if not isinstance(text, str) or not digest:
        return ["review has no SHIP file text + sha256 (record it with tools/ci/record_ship.py)"]
    if hashlib.sha256(text.encode("utf-8")).hexdigest() != digest:
        return ["review ship_sha256 does not match its SHIP text"]
    named = ship_lines(text)
    out = []
    if "sha" in named and named["sha"] != sha:
        out.append(f"SHIP file names sha {named['sha'][:12]}, not {sha[:9]}")
    if "delta" in named:
        if named.get("sha") != sha:
            out.append("delta review does not name `sha: <this full sha>`")
        base = named["delta"]
        if not SHA_RX.match(base):
            out.append(f"delta base {base[:12]!r} is not a full sha")
        elif not is_ancestor(base, sha):
            out.append(f"delta base {base[:9]} is not an ancestor of {sha[:9]}")
    return out


def run_problems(info, jobs, boot_lines):
    """(iv): info = the head's chosen push run {databaseId, status, conclusion, event, headBranch} or
    None; jobs = [(name, conclusion)]; boot_lines = the boot job's log lines."""
    if not info:
        return ["no Batch boot push run on the bundle head"]
    out = []
    if info.get("event") != "push":
        out.append(f"run {info.get('databaseId')} event={info.get('event')} (needs push)")
    if not (info.get("headBranch") or "").startswith("integ/"):
        out.append(f"run {info.get('databaseId')} branch={info.get('headBranch')} (needs integ/**)")
    if info.get("status") != "completed":
        out.append(f"run {info.get('databaseId')} still {info.get('status')}")
    elif info.get("conclusion") != "success":
        out.append(f"run {info.get('databaseId')} {info.get('conclusion')}")
    integ = [(n, c) for n, c in jobs if n.startswith(INTEG_JOB)]
    if not any(n == INTEG_JOB + "report" for n, _ in integ) or len(integ) < 2:
        out.append(f"no `{INTEG_JOB}*` shards + report jobs ({len(integ)} found)")
    out += [f"{n}={c}" for n, c in integ if c != "success"]
    named = dict(jobs)
    for j in ("boot", "rail-gate"):
        if named.get(j) != "success":
            out.append(f"{j}={named.get(j) or 'missing'}")
    c1 = [t for t in boot_lines if t.startswith(C1_LINE)]
    if not c1:
        out.append("no C1 `op_coverage:` line in boot")
    elif any("FAIL" in t for t in c1):
        out.append(f"C1 failed: {c1[-1][:80]}")
    return out


def check(repo, sha, load, main_ref="origin/main", run=None, rail=None, counts=None):
    """-> (ok, evidence lines, detail).
    load(sha) -> record dict. run = (info, jobs, boot_lines) for (iv). rail(item_sha, ship_text) ->
    (problems, {module: [scenario classes]}) for (ii). counts = {qualified class: (tests, red)} from
    the bundle run's JUnit XML, or None when it did not download, for (iii)."""
    import rail_rows as rr  # noqa: PLC0415 (only scenario_junit, kept next to its rule)

    def is_ancestor(a, b):
        return git(repo, "merge-base", "--is-ancestor", a, b, check=False).returncode == 0

    base = git(repo, "merge-base", main_ref, sha).stdout.strip()
    commits = git(repo, "log", "--first-parent", "--format=%H %T %P", f"{base}..{sha}").stdout.split("\n")
    lines, problems, constituents = [f"base {base} ({main_ref} merge-base)", f"head {sha}"], [], 0
    rp = run_problems(*(run or (None, [], [])))
    info = (run or (None,))[0] or {}
    lines.append(f"run {info.get('databaseId')} {info.get('event')} {info.get('headBranch')} "
                 f"{info.get('conclusion')}" + (f" -- {'; '.join(rp)}" if rp else " green"))
    problems += [f"bundle run: {p}" for p in rp]
    for row in filter(None, commits):
        c, tree, *parents = row.split()
        subject = git(repo, "log", "-1", "--format=%s", c).stdout.strip()
        if len(parents) != 2:
            kind = "not a merge" if len(parents) < 2 else f"octopus merge ({len(parents)} parents)"
            problems.append(f"{kind} {c[:9]} on the bundle line")
            lines.append(f"FAIL {c[:9]} {kind}: {subject[:80]}")
            continue
        first, second = parents
        mt = git(repo, "merge-tree", "--write-tree", first, second, check=False)
        clean = mt.returncode == 0 and mt.stdout.split("\n")[0].strip() == tree
        if not clean:
            why = review_problems(load(c) or {}, c, is_ancestor)
            lines.append(f"{'FAIL' if why else 'ok  '} merge {c[:9]} not clean (conflict or edit): "
                         f"needs its own SHIP" + (f" -- {'; '.join(why)}" if why else " (recorded)"))
            if why:
                problems.append(f"merge {c[:9]} not clean: {'; '.join(why)}")
        if is_ancestor(second, main_ref):
            lines.append(f"skip {c[:9]} merges {second[:9]} (already in {main_ref}): {subject[:60]}")
            continue
        constituents += 1
        rec = load(second) or {}
        why = review_problems(rec, second, is_ancestor)
        classes = {}
        if not why:
            if rail is None:
                why.append("rail rows not computed (no rail callable)")
            else:
                rail_why, classes = rail(second, rec["review"]["ship_text"])
                why += rail_why
        if not why and classes:
            if counts is None:
                why.append("no JUnit XML from the bundle run for its scenario classes")
            else:
                ok, jl, d = rr.scenario_junit(classes, counts)
                lines += [f"     {x}" for x in jl]
                if not ok:
                    why.append(f"scenario-test: {d}")
        lines.append(f"{'FAIL' if why else 'ok  '} constituent {second} (merge {c[:9]}: {subject[:50]})"
                     + (f" -- {'; '.join(why)}" if why else ""))
        if why:
            problems.append(f"{second[:9]}: {'; '.join(why)}")
    if not constituents and not [p for p in problems if not p.startswith("bundle run:")]:
        problems.append("no constituent merges in the bundle")
    detail = f"{constituents} constituent(s)" + (f"; {'; '.join(problems)}" if problems else ", all gated")
    return (not problems), lines, detail
