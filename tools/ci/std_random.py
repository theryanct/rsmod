#!/usr/bin/env python3
"""Fails on randomness or wall-clock reads in main Kotlin sources that bypass GameRandom.

Tests seed GameRandom (step, ticker and ambient streams). A roll from the stdlib's generators, or an
outcome read from the wall clock, differs run to run, so the same sha gives different strict rows
(12-12: an unseeded impling spawn beside Surok changed What Lies Below's fight).

Scans tracked `*.kt` files under a `src/main/` directory. A flagged line passes only with a row in
tools/ci/std_random_allow.tsv: path<TAB>the line's text (stripped)<TAB>reason (>= 10 chars). A row
whose path has no flagged line with that text is stale and fails too, so the list only holds live
exceptions. The allowlist is a ratchet list (baseline_ratchet.py: growth needs Baseline-Grow).

Prints STD-RANDOM files= flagged= allowed= allow_rows= bad= stale=; exit 1 when bad or stale is non-zero.
Usage: std_random.py [--root DIR]
"""
import argparse
import os
import re
import subprocess
import sys

ALLOW = "tools/ci/std_random_allow.tsv"
MIN_REASON = 10

# (rule, pattern). A no-arg shuffle or pick uses the stdlib's default generator.
RULES = (
    ("stdlib-import", re.compile(
        r"^\s*import\s+(kotlin\.random\.|java\.util\.Random\b|java\.util\.concurrent\.ThreadLocalRandom\b|java\.security\.SecureRandom\b)")),
    ("stdlib-random", re.compile(r"\bkotlin\.random\.Random\b|\bjava\.util\.Random\b")),
    ("random-default", re.compile(r"(?<![\w.])Random\.(Default|next\w*)\b")),
    ("random-object-arg", re.compile(r"\.(random|randomOrNull|shuffled|shuffle)\(\s*Random\s*\)")),
    ("thread-local", re.compile(r"\bThreadLocalRandom\b")),
    ("secure-random", re.compile(r"\bSecureRandom\b")),
    ("math-random", re.compile(r"\bMath\.random\s*\(")),
    ("collections-shuffle", re.compile(r"\bCollections\.shuffle\s*\(")),
    ("random-uuid", re.compile(r"\bUUID\.randomUUID\s*\(")),
    ("splittable-random", re.compile(r"\bSplittableRandom\b")),
    ("date-now", re.compile(r"(?<![\w.])(java\.util\.)?Date\(\s*\)")),
    ("wildcard-import", re.compile(r"^\s*import\s+(java\.util|java\.security|java\.util\.concurrent)\.\*")),
    ("noarg-shuffle", re.compile(r"\.shuffled?\(\s*\)")),
    ("noarg-pick", re.compile(r"\.(random|randomOrNull)\(\s*\)")),
    ("clock", re.compile(
        r"\bSystem\.(currentTimeMillis|nanoTime)\s*\(|\b(Instant|LocalDate|LocalDateTime|LocalTime|ZonedDateTime|OffsetDateTime)\.now\s*\(|\bClock\.system")),
)
COMMENT = re.compile(r"^\s*(//|\*|/\*)")


def scan_text(text):
    """[(line number, stripped text, [rules])] for flagged code lines (comment lines skipped)."""
    out = []
    for n, line in enumerate(text.splitlines(), 1):
        if COMMENT.match(line):
            continue
        code = line.split("//", 1)[0] if "//" in line and '"' not in line else line
        hits = [rule for rule, rx in RULES if rx.search(code)]
        if hits:
            out.append((n, line.strip(), hits))
    return out


def load_allow(text):
    """{(path, line text): reason}, [problems]."""
    rows, problems = {}, []
    for k, raw in enumerate(text.splitlines(), 1):
        if not raw.strip() or raw.startswith("#"):
            continue
        f = raw.split("\t")
        if len(f) != 3:
            problems.append(f"{ALLOW}:{k}: want path<TAB>line<TAB>reason, got {len(f)} column(s)")
            continue
        path, code, reason = f[0].strip(), f[1].strip(), f[2].strip()
        if len(reason) < MIN_REASON:
            problems.append(f"{ALLOW}:{k}: reason under {MIN_REASON} chars: {path}: {code}")
            continue
        if (path, code) in rows:
            problems.append(f"{ALLOW}:{k}: duplicate row: {path}: {code}")
            continue
        rows[(path, code)] = reason
    return rows, problems


def is_main_kt(path):
    return path.endswith(".kt") and "/src/main/" in "/" + path


def tracked(root):
    out = subprocess.run(["git", "-C", root, "ls-files", "-z", "--", "*.kt"], capture_output=True, check=True).stdout
    return sorted(p for p in out.decode("utf-8").split("\0") if p and is_main_kt(p))


def check(files, allow_text):
    """files: {path: text}. -> (summary dict, [bad lines], [stale rows], [allow problems])."""
    allow, problems = load_allow(allow_text)
    used, bad, flagged, allowed = set(), [], 0, 0
    for path in sorted(files):
        for n, code, rules in scan_text(files[path]):
            flagged += 1
            if (path, code) in allow:
                used.add((path, code))
                allowed += 1
            else:
                bad.append(f"{path}:{n}: [{','.join(rules)}] {code}")
    stale = [f"{p}: {c}" for (p, c) in sorted(allow) if (p, c) not in used]
    summary = dict(files=len(files), flagged=flagged, allowed=allowed, allow_rows=len(allow), bad=len(bad) + len(problems), stale=len(stale))
    return summary, bad, stale, problems


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=".")
    a = ap.parse_args(argv)
    root = subprocess.run(["git", "-C", a.root, "rev-parse", "--show-toplevel"], capture_output=True, text=True,
                          check=True).stdout.strip()
    files = {p: open(os.path.join(root, p), encoding="utf-8", errors="replace").read() for p in tracked(root)}
    allow_path = os.path.join(root, ALLOW)
    allow_text = open(allow_path, encoding="utf-8").read() if os.path.exists(allow_path) else ""
    summary, bad, stale, problems = check(files, allow_text)
    for line in problems:
        print(f"ALLOW-PROBLEM {line}")
    for line in bad:
        print(f"UNSEEDED {line}")
    for line in stale:
        print(f"STALE-ALLOW {line} (no such flagged line: drop the row)")
    print("STD-RANDOM " + " ".join(f"{k}={v}" for k, v in summary.items()))
    return 1 if summary["bad"] or summary["stale"] else 0


if __name__ == "__main__":
    sys.exit(main())
