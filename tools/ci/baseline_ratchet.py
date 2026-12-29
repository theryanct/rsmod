#!/usr/bin/env python3
"""Baseline ratchet (trust pyramid #3, 2026-12-10): exception lists only shrink.

A baseline / allowlist / suppress file is a list of known violations a gate tolerates. If a branch
can append a row, the gate goes green while the thing is broken. This check compares every such
file against the merge base with origin/main and fails on any ADDED data row (or a raised number in
a *_max.txt), unless a commit in the range carries a trailer naming that file and why:

    Baseline-Grow: tools/quest-check/oplabel_allow.tsv: <why this new exception is correct>

The trailer is the reviewable record (the checker / merge review reads it). Removing rows is always
allowed. Comment (#) and blank lines are ignored. A newly created list is a new gate's starting
point (the gate itself is new strictness), so it is reported, not failed.

Exempt: lists where growth is the GOOD direction (dod_done_baseline: quests that must stay done).

Re-stamps (stage_invisible_baseline.tsv only): `stage_invisible.py --stamp <quest>` rewrites a note's
trailing `files=<12 hex>` after re-adjudication. A row that differs from a removed row ONLY in that stamp
(paired one-to-one; key, nearest= and note body byte-identical) is a re-stamp, not growth. It still
needs, per quest, a commit trailer recording the re-adjudication:

    Note-Restamp: <quest>: <why the note still holds>

and `tools/ci/stage_invisible.py --notes-only` must pass at HEAD. No Baseline-Grow trailer excuses a
missing Note-Restamp or a failing --notes-only.

Usage: baseline_ratchet.py [base-ref]   (default origin/main)
Prints BASELINE-RATCHET files=N added=M excused=K restamped=R; exit 1 on any unexcused growth.
"""
import collections
import fnmatch
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from stage_invisible import STAMP  # noqa: E402  (the stamp's own definition, never a copy)

PATTERNS = (
    "tools/ci/*baseline*", "tools/ci/*_allow*.tsv",
    "tools/quest-check/*baseline*", "tools/quest-check/*_allow*.tsv",
    "tools/quest-check/*allowlist*.tsv", "tools/quest-check/*suppress*.tsv",
    "tools/quest-check/qh_allow_grandfathered.tsv", "tools/quest-check/*_max.txt",
)
# Growth is progress for these (they record what must stay passing).
# Generated truth files (trust pyramid, 2026-12-10): a gate checks content AGAINST them, so a REMOVED
# row (or the file) silences the gate. Removals need the same trailer (a cache-update regen says so).
TRUTH = {"tools/ci/special_weapons.tsv", "tools/ci/climb_unpaired.tsv", "tools/quest-check/qh_steps.tsv"}
EXEMPT = {"tools/ci/dod_done_baseline.txt", "tools/ci/dod_journal_baseline.txt"}
# Lists whose direction is not "rows only shrink" check themselves; this script runs their checker
# and fails with it (same Baseline-Grow trailer). strict_gate_baseline.tsv is a per-quest progress
# floor: a risen floor rewrites its line, which the row rule here would read as growth.
DELEGATE = {"tools/ci/strict_gate_baseline.tsv": "tools/ci/strict_gate.py"}
# [ \t], not \s (#310): the path and its reason must be on the trailer's own line, as Note-Restamp's are.
TRAILER = re.compile(r"^Baseline-Grow:[ \t]*(\S+?):[ \t]*(.{10,})$", re.M)
RESTAMP_FILE = "tools/quest-check/stage_invisible_baseline.tsv"
RESTAMP_TRAILER = re.compile(r"^Note-Restamp:[ \t]*([^\t\n]+?):[ \t]+(\S.{9,})$", re.M)


def restamp_key(row: str):
    """(every column but the note, the note without its stamp) for a row whose LAST column is a stamped
    note (not nearest=, never empty without the stamp); None otherwise. The stamp is stripped from the
    note column only, so no other column, and no tab, can change unseen."""
    cols = row.split("\t")
    if len(cols) < 4:
        return None
    note = cols[-1]
    if note.startswith("nearest=") or not STAMP.search(note):
        return None
    body = STAMP.sub("", note)
    return (tuple(cols[:-1]), body) if body.strip() else None


def split_restamps(old_rows: list[str], now_rows: list[str], added: list[str]) -> tuple[list[str], list[str]]:
    """-> (re-stamped rows, still-added rows). An added row is a re-stamp when its restamp_key equals that
    of an old row which HEAD no longer has (multiset: each removed row pairs once)."""
    gone = collections.Counter(old_rows) - collections.Counter(now_rows)
    removed = collections.Counter()
    for r, n in gone.items():
        k = restamp_key(r)
        if k is not None:
            removed[k] += n
    restamped, rest = [], []
    for r in added:
        k = restamp_key(r)
        if k is not None and removed[k] > 0:
            removed[k] -= 1
            restamped.append(r)
        else:
            rest.append(r)
    return restamped, rest


def git(*args: str) -> str:
    return subprocess.run(("git",) + args, capture_output=True, text=True, check=True).stdout


def rows(text: str) -> list[str]:
    return [l.rstrip() for l in text.splitlines() if l.strip() and not l.lstrip().startswith("#")]


def show(ref: str, path: str) -> str | None:
    r = subprocess.run(("git", "show", f"{ref}:{path}"), capture_output=True, text=True)
    return r.stdout if r.returncode == 0 else None


def main() -> int:
    base_ref = sys.argv[1] if len(sys.argv) > 1 else "origin/main"
    base = git("merge-base", base_ref, "HEAD").strip()
    delegated_bad: list[str] = []
    changed = git("diff", "--name-only", base, "HEAD").split()
    for f in sorted(DELEGATE.keys() & set(changed)):
        r = subprocess.run((sys.executable, "-I", DELEGATE[f], "--check-diff", base), capture_output=True, text=True)
        print(r.stdout.rstrip())
        if r.returncode != 0:
            delegated_bad.append(f"{f}: {DELEGATE[f]} --check-diff failed (exit {r.returncode}) {r.stderr.strip()[-300:]}")
    files = [f for f in changed if f not in EXEMPT and f not in DELEGATE and f.endswith((".tsv", ".txt"))
             and any(fnmatch.fnmatch(f, p) for p in PATTERNS)]
    log = git("log", "--format=%B", f"{base}..HEAD")
    excused = {m.group(1): m.group(2) for m in TRAILER.finditer(log)}
    restamp_ok = {m.group(1).strip() for m in RESTAMP_TRAILER.finditer(log)}
    added_total, restamped_total, bad = 0, 0, list(delegated_bad)
    for f in sorted(TRUTH & set(changed)):
        old, now = show(base, f), show("HEAD", f)
        if old is None:
            continue
        gone = set(rows(old)) - set(rows(now or ""))
        if gone and f not in excused:
            bad.append(f"{f}: truth file lost {len(gone)} row(s) (its gate stops checking them), e.g. {sorted(gone)[0][:120]}")
    for f in files:
        now = show("HEAD", f)
        if now is None:
            continue  # a deleted baseline only removes exceptions
        old = show(base, f)
        if old is None:
            print(f"  NEW {f} ({len(rows(now))} rows): a new gate's starting list, not growth")
            continue
        if f.endswith("_max.txt"):
            try:
                o, n = int(rows(old)[0]) if rows(old) else 0, int(rows(now)[0])
            except (ValueError, IndexError):
                bad.append(f"{f}: not a single number"); continue
            if n > o:
                added_total += 1
                if f not in excused:
                    bad.append(f"{f}: raised {o} -> {n}")
            continue
        # A multiset (#310): a byte-identical copy of a row already there ([A] -> [A, A]) is growth too.
        left = collections.Counter(rows(old))
        added = []
        for r in rows(now):
            if left[r] > 0:
                left[r] -= 1
            else:
                added.append(r)
        if f == RESTAMP_FILE and added:
            restamped, added = split_restamps(rows(old), rows(now), added)
            restamped_total += len(restamped)
            for q in sorted({r.split("\t", 1)[0] for r in restamped} - restamp_ok):
                bad.append(f"{f}: re-stamped note(s) of {q!r} with no `Note-Restamp: {q}: <why>` trailer "
                           "(a re-stamp must record its re-adjudication)")
            if restamped:
                top = git("rev-parse", "--show-toplevel").strip()
                r = subprocess.run((sys.executable, "-I", "tools/ci/stage_invisible.py", "--notes-only"),
                                   capture_output=True, text=True, cwd=top)
                if r.returncode != 0:
                    bad.append(f"{f}: re-stamp fails stage_invisible.py --notes-only (exit {r.returncode}): "
                               f"{(r.stdout + r.stderr).strip()[-300:]}")
        added_total += len(added)
        if added and f not in excused:
            bad.append(f"{f}: +{len(added)} row(s), e.g. {added[0][:120]}")
    print(f"BASELINE-RATCHET files={len(files)} added={added_total} excused={len(excused)} restamped={restamped_total} base={base[:9]}")
    for b in bad:
        print(f"  GREW {b}")
    if bad:
        print("Exception lists only shrink. Fix the finding, or add a commit trailer\n"
              "  Baseline-Grow: <path>: <why this exception is correct>\nso the review can judge it.")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
