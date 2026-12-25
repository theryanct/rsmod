#!/usr/bin/env python3
"""Which copy judged a release (release 3, F4 addition 1, 12-23).

verify.py writes an early-route record from whatever checkout it runs in, normally the release commit's own. An R that edits
verify.py to say yes would vouch for itself. So the record carries `judge_blobs`: the git blob id of every file that decides
the early route (the code and the data it reads), in the commit verify ran from. The owner's gate_eval compares them with
main's, read from GitHub at merge time, and refuses any difference. This file only says which files and how they are named;
it decides nothing.

Blob ids, never working-tree bytes (3.6 D7): git's autocrlf rewrites the bytes of a checkout on this laptop, and a blob id is
what GitHub reports for main's copy, so both sides name the same thing. `same` also needs the judge files clean in the
working tree: the code that runs is the checkout, and only a clean one is the commit's.

  judge_files.py blobs [root [ref]]    print {path: blob id} as JSON (root default ., ref default HEAD)
  judge_files.py same <root> <ref>     exit 0 when HEAD's blob ids in root equal ref's and the judge files are clean there
"""
import json
import os
import subprocess
import sys

# The judges (ENTRY) and every tools/ci module they import, at any depth: judge_files_test.py derives this closure from
# the imports again and is red when a module is added or left out, so an edit to a helper can't judge unseen.
ENTRY = ("verify", "early_boot", "short_release", "bundle_check", "rail_rows", "judge_files")
JUDGE_CODE = (
    "tools/ci/affected_tests.py", "tools/ci/baseline_ratchet.py", "tools/ci/bundle_check.py", "tools/ci/daily.py",
    "tools/ci/early_boot.py", "tools/ci/file_trace.py", "tools/ci/full_count.py", "tools/ci/gh_logs.py", "tools/ci/integ_evidence.py", "tools/ci/judge_files.py",
    "tools/ci/list_keys.py", "tools/ci/op_new.py", "tools/ci/rail_rows.py", "tools/ci/release_evidence.py",
    "tools/ci/reuse_lines.py", "tools/ci/short_release.py", "tools/ci/stage_invisible.py", "tools/ci/ticket_checks.py",
    "tools/ci/tools_only.py", "tools/ci/uses.py", "tools/ci/verify.py", "tools/ci/verify_logic.py", "tools/ci/verify_modes.py",
)
# 12-24 (the eight release-3 tips merged): A1's release_evidence.py imports ticket_checks, which imports op_new and
# file_trace; so they judge too (judge_files_test's closure case went red on the merged tree, as it should).
# 12-25 (#414): short_release imports daily, which imports full_count; so they judge too.
# 3.6 D5: the data those modules read that decides (signal strings, sweeps, picks, baselines, allow lists). judge_files_test.py
# finds every tools/ci or tools/quest-check .tsv/.toml/.txt a JUDGE_CODE module names and is red when one is left out.
JUDGE_DATA = (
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
JUDGE_FILES = JUDGE_CODE + JUDGE_DATA
GIT_TIMEOUT = 30


def closure(ci_dir, entry=ENTRY):
    """Sorted tools/ci paths of [entry] and every module of [ci_dir] they import (import x / from x import, any depth)."""
    import ast
    seen, todo = set(), list(entry)
    while todo:
        m = todo.pop()
        p = os.path.join(ci_dir, m + ".py")
        if m in seen or not os.path.isfile(p):
            continue
        seen.add(m)
        with open(p, encoding="utf-8") as f:
            tree = ast.parse(f.read())
        for n in ast.walk(tree):
            if isinstance(n, ast.Import):
                todo += [a.name.split(".")[0] for a in n.names]
            elif isinstance(n, ast.ImportFrom) and n.module and not n.level:
                todo.append(n.module.split(".")[0])
    return tuple(sorted(f"tools/ci/{m}.py" for m in seen))


MISSING = "missing"


def _git(root, args, run):
    try:
        r = run(["git", "-C", root] + args, capture_output=True, text=True, encoding="utf-8", errors="replace",
                timeout=GIT_TIMEOUT)
    except Exception as e:  # noqa: BLE001 - a hung or missing git is no answer
        raise RuntimeError(f"git {' '.join(args[:2])}: {e}") from e
    if r.returncode:
        raise RuntimeError(f"git {' '.join(args[:2])}: {r.stderr.strip()[:200]}")
    return r.stdout


def parse_ls_tree(text):
    """{path: blob id} of `git ls-tree <ref> -- <paths>` output; every judge file it does not list is "missing"."""
    out = dict.fromkeys(JUDGE_FILES, MISSING)
    for line in text.splitlines():
        meta, _, path = line.partition("\t")
        parts = meta.split()
        if len(parts) == 3 and parts[1] == "blob" and path in out:
            out[path] = parts[2]
    return out


def blobs_at(root, ref="HEAD", run=subprocess.run):
    """{path: git blob id at [ref], or "missing"} for every judge file. RuntimeError when git can't answer."""
    _git(root, ["rev-parse", "--verify", "--quiet", f"{ref}^{{commit}}"], run)
    return parse_ls_tree(_git(root, ["ls-tree", ref, "--"] + list(JUDGE_FILES), run))


def blobs(root, ref="HEAD", run=subprocess.run):
    return blobs_at(root, ref, run)


def dirty(root, run=subprocess.run):
    """[judge files] whose working-tree copy is not HEAD's (edited, staged, deleted or untracked)."""
    out = _git(root, ["status", "--porcelain", "--untracked-files=all", "--"] + list(JUDGE_FILES), run)
    return sorted({x[3:].strip() for x in out.splitlines() if x.strip()})


def differ(got, want):
    """[paths] where two blob maps disagree; a map that names other files than JUDGE_FILES differs everywhere."""
    if set(got) != set(JUDGE_FILES) or set(want) != set(JUDGE_FILES):
        return sorted(set(got) | set(want) | set(JUDGE_FILES))
    return [p for p in JUDGE_FILES if got[p] != want[p] or got[p] == MISSING]


def main(argv, out=sys.stdout):
    if argv[:1] == ["blobs"] and len(argv) <= 3:
        json.dump(blobs(argv[1] if len(argv) >= 2 else ".", argv[2] if len(argv) == 3 else "HEAD"), out, sort_keys=True)
        out.write("\n")
        return 0
    if argv[:1] == ["same"] and len(argv) == 3:
        try:
            unclean = dirty(argv[1])
            if unclean:
                print("JUDGE-FILES not clean in the working tree: " + ", ".join(unclean), file=out)
                return 1
            bad = differ(blobs_at(argv[1], "HEAD"), blobs_at(argv[1], argv[2]))
        except RuntimeError as e:
            print(f"JUDGE-FILES unreadable: {e}", file=out)
            return 1
        print("JUDGE-FILES " + (f"differ from {argv[2]}: " + ", ".join(bad) if bad else f"same as {argv[2]}"), file=out)
        return 1 if bad else 0
    print(__doc__, file=out)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
