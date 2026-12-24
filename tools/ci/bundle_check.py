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
      written by tools/ci/record_ship.py: verdict SHIP, the SHIP file's text and its sha256, which
      must match the text. The text starts with a fixed header (ship_header): `Verdict SHIP`,
      `sha: <the constituent's full sha>`, `scope: full` or `scope: delta <full base sha>`; a delta
      counts only when its base is a strict ancestor and carries a counting review itself
      (recursively) or is already in main. Nothing below the header is read for scope;
  (ii) the constituent's ratchet-guard, ci-rail and diff-requires rows, decided on what its merge
      added to the bundle line, first parent..merge, against that SHIP text (pure git:
      `rail(item, text, first parent, merge)`). Not merge-base(origin/main, item)..item: an item
      branched off the batch line would carry every earlier constituent's rows;
  (iii) its scenario-test classes each ran (>= 1 testcase, none red) in the bundle run's JUnit XML;
  (iv) the bundle head has a finished push Batch boot run from an integ/** branch that concluded
      success, with every `integ / *` job (shards + report), boot (with its C1 op_coverage line)
      and rail-gate green; when boot says `mode=affected`, base with its picked in-game tests
      stands in for the `integ / *` jobs, and none of those may have run; when it says `mode=short`
      (a release whose short runs passed, Ryan 2026-12-20), base's static checks and unit tests are
      green, its in-game part is skipped, and no `integ / *` job ran;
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


HEADER_SHA_RX = re.compile(r"^sha: ([0-9a-f]{40})$")
HEADER_SCOPE_RX = re.compile(r"^scope: (?:(full)|delta ([0-9a-f]{40}))$")
HEADER_FORM = "`Verdict SHIP` / `sha: <full sha>` / `scope: full` or `scope: delta <full base sha>`"


def ship_header(text):
    """The SHIP file's fixed 3-line header -> ({"sha", "scope", "base"}, None) or (None, problem).
    Line 1 `Verdict SHIP`, line 2 `sha: <40 lowercase hex>`, line 3 `scope: full` or
    `scope: delta <40 lowercase hex>` (trailing whitespace ignored). Nothing below the header is
    parsed for scope: the review declares it, prose cannot change it."""
    lines = [l.rstrip() for l in (text or "").splitlines()[:3]]
    lines += [""] * (3 - len(lines))
    if lines[0] != "Verdict SHIP":
        return None, f"SHIP header line 1 is not `Verdict SHIP` (got {lines[0][:40]!r}); header: {HEADER_FORM}"
    m = HEADER_SHA_RX.match(lines[1])
    if not m:
        return None, f"SHIP header line 2 is not `sha: <full sha>` (got {lines[1][:60]!r})"
    s = HEADER_SCOPE_RX.match(lines[2])
    if not s:
        return None, f"SHIP header line 3 is not `scope: full` / `scope: delta <full sha>` (got {lines[2][:60]!r})"
    return {"sha": m.group(1), "scope": "full" if s.group(1) else "delta", "base": s.group(2)}, None


def review_problems(rec, sha, is_ancestor, load=None, depth=0):
    """Why a review record does not count for `sha` under (i) (empty list = it does).
    is_ancestor(a, b) -> bool: a is an ancestor of b; is_ancestor(a, None): a is already in main.
    load(sha) -> record, for a delta's base: the base must itself carry a counting review
    (recursively), unless it is already in main."""
    rev = rec.get("review") or {}
    verdict = rev.get("verdict")
    if verdict != "SHIP":
        return [f"review verdict {verdict or 'missing'} (needs SHIP)"]
    text, digest = rev.get("ship_text"), rev.get("ship_sha256")
    if not isinstance(text, str) or not digest:
        return ["review has no SHIP file text + sha256 (record it with tools/ci/record_ship.py)"]
    if hashlib.sha256(text.encode("utf-8")).hexdigest() != digest:
        return ["review ship_sha256 does not match its SHIP text"]
    head, why = ship_header(text)
    if why:
        return [why]
    if head["sha"] != sha:
        return [f"SHIP header names sha {head['sha'][:12]}, not {sha[:9]}"]
    if head["scope"] == "full":
        return []
    base = head["base"]
    if base == sha:
        return ["delta base is the sha itself (a review of nothing)"]
    if not is_ancestor(base, sha):
        return [f"delta base {base[:9]} is not an ancestor of {sha[:9]}"]
    if is_ancestor(base, None):
        return []
    if load is None or depth > 50:
        return [f"delta base {base[:9]} review not checked"]
    why = review_problems(load(base) or {}, base, is_ancestor, load, depth + 1)
    return [f"delta base {base[:9]} not reviewed: {'; '.join(why)}"] if why else []


def run_problems(info, jobs, boot_lines, early=False):
    """(iv): info = the head's chosen push run {databaseId, status, conclusion, event, headBranch} or
    None; jobs = [(name, conclusion)]; boot_lines = the boot job's log lines. early (F4 V5, 12-24): the head's run is
    its early run (early/**, mode=early), judged as a short release: static checks and unit tests, no in-game tests."""
    if not info:
        return ["no Batch boot push run on the bundle head"]
    out = []
    if info.get("event") != "push":
        out.append(f"run {info.get('databaseId')} event={info.get('event')} (needs push)")
    want = "early/" if early else "integ/"
    if not (info.get("headBranch") or "").startswith(want):
        out.append(f"run {info.get('databaseId')} branch={info.get('headBranch')} (needs {want}**)")
    if early:
        last = ([t for t in boot_lines if t.startswith("mode=")] or [""])[-1]
        if not last.startswith("mode=early"):
            out.append(f"early route, but the run's boot says {last[:40] or 'no mode= line'} (needs mode=early)")
        boot_lines = [t for t in boot_lines if not t.startswith("mode=")] + ["mode=short (early run)"]
    if info.get("status") != "completed":
        out.append(f"run {info.get('databaseId')} still {info.get('status')}")
    elif info.get("conclusion") != "success":
        out.append(f"run {info.get('databaseId')} {info.get('conclusion')}")
    import verify_logic as vl  # noqa: PLC0415 (one rule for the called suite's own skipped base)
    integ = vl.suite_jobs(jobs, INTEG_JOB)
    mode = ([t for t in boot_lines if t.startswith("mode=")] or [""])[-1]
    if mode.startswith("mode=affected "):
        if not vl.base_ran(jobs, ("success",)):
            out.append("mode=affected, but base with its picked in-game tests is not green")
        if integ:
            out.append(f"mode=affected, but {len(integ)} `{INTEG_JOB}*` job(s) ran")
    elif mode.startswith("mode=short "):  # no in-game tests (Ryan 2026-12-20): static checks and unit tests green
        if not vl.base_ran(jobs, ("skipped",)):
            out.append("mode=short, but base (static checks and unit tests, no in-game tests) is not green")
        ran = [n for n, c in integ if c != "skipped"]
        if ran:
            out.append(f"mode=short, but {len(ran)} `{INTEG_JOB}*` job(s) ran")
    else:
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


def check(repo, sha, load, main_ref="origin/main", run=None, rail=None, counts=None, early=False):
    """-> (ok, evidence lines, detail).
    load(sha) -> record dict. run = (info, jobs, boot_lines) for (iv). rail(item_sha, ship_text, base,
    head) -> (problems, {module: [scenario classes]}) for (ii), where base..head is what the item's
    merge added to the bundle line: base = the merge's first parent (the line just before it), head =
    the merge. Diffing against main instead would charge an item branched off the batch line with
    every earlier constituent's rows. counts = {qualified class: (tests, red)} from
    the bundle run's JUnit XML, or None when it did not download, for (iii)."""
    import rail_rows as rr  # noqa: PLC0415 (only scenario_junit, kept next to its rule)

    def is_ancestor(a, b):  # b None: a is already in main
        return git(repo, "merge-base", "--is-ancestor", a, b or main_ref, check=False).returncode == 0

    base = git(repo, "merge-base", main_ref, sha).stdout.strip()
    commits = git(repo, "log", "--first-parent", "--format=%H %T %P", f"{base}..{sha}").stdout.split("\n")
    lines, problems, constituents = [f"base {base} ({main_ref} merge-base)", f"head {sha}"], [], 0
    rp = run_problems(*(run or (None, [], [])), early=early)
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
            why = review_problems(load(c) or {}, c, is_ancestor, load)
            lines.append(f"{'FAIL' if why else 'ok  '} merge {c[:9]} not clean (conflict or edit): "
                         f"needs its own SHIP" + (f" -- {'; '.join(why)}" if why else " (recorded)"))
            if why:
                problems.append(f"merge {c[:9]} not clean: {'; '.join(why)}")
        if is_ancestor(second, main_ref):
            lines.append(f"skip {c[:9]} merges {second[:9]} (already in {main_ref}): {subject[:60]}")
            continue
        constituents += 1
        rec = load(second) or {}
        why = review_problems(rec, second, is_ancestor, load)
        classes = {}
        if not why:
            if rail is None:
                why.append("rail rows not computed (no rail callable)")
            else:
                rail_why, classes = rail(second, rec["review"]["ship_text"], first, c)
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
