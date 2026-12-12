#!/usr/bin/env python3
"""batch-verify.py [--main <batch base, default origin/main>] <tip>[:<phantom-base>] ...  (run in the integ worktree, on the batch HEAD)

Post-merge guard: a stacked merge can silently revert an earlier one. For every
queued tip, each line the BRANCH added (git diff <base> <tip>, base = phantom or merge-base with
origin/main) must still exist in the same file at HEAD. Lines a later branch in the same batch
legitimately changed again show up too, so every hit is printed for a human look; exit 1 if any.

Shrink-only baselines/allowlists (resolved by intersection/union rules) are reported, not failed.
"""
import subprocess
import sys

SOFT = ("_baseline.tsv", "_baseline.txt", "-baseline.txt", "_allow.tsv", "dod_done_baseline.txt")


def git(*a):
    return subprocess.run(("git",) + a, capture_output=True, text=True, encoding="utf-8", errors="replace").stdout


def added_lines(base, tip):
    out, cur = {}, None
    for line in git("diff", "-U0", "--no-color", "--no-renames", base, tip).splitlines():
        if line.startswith("+++ "):
            cur = None if line[4:] == "/dev/null" else line[6:]
            if cur:
                out.setdefault(cur, [])
        elif cur and line.startswith("+") and not line.startswith("+++"):
            t = line[1:].strip()
            if len(t) > 3:
                out[cur].append(t)
    return out


def main(specs):
    main_ref = "origin/main"
    if specs[:1] == ["--main"]:
        main_ref, specs = specs[1], specs[2:]
    hard = soft = 0
    for spec in specs:
        tip, _, phantom = spec.partition(":")
        base = phantom or git("merge-base", main_ref, tip).strip()
        lost = {}
        for path, lines in added_lines(base, tip).items():
            head = git("show", f"HEAD:{path}")
            have = {l.strip() for l in head.splitlines()}
            miss = [l for l in lines if l not in have]
            if miss:
                lost[path] = miss
        name = git("name-rev", "--name-only", "--refs=refs/remotes/origin/*", tip).strip() or tip[:9]
        if not lost:
            print(f"OK   {tip[:9]} {name}")
            continue
        for path, miss in lost.items():
            kind = "soft" if path.endswith(SOFT) else "LOST"
            if kind == "soft":
                soft += 1
            else:
                hard += 1
            print(f"{kind} {tip[:9]} {name}: {path}: {len(miss)} added line(s) not in HEAD, e.g. {miss[0][:100]!r}")
    print(f"batch-verify: {len(specs)} tips, {hard} file(s) with lost lines, {soft} soft (baselines)")
    return 1 if hard else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
