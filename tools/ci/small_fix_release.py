#!/usr/bin/env python3
"""May this release's one full run start beside its round? (Ryan 2026-12-28, through the manager: "for small-fix content
releases, the full run may start at the same time as the focused and ticket-checks runs", exactly that and no more.)

Only the ORDER changes: the merge still waits for every run on the release commit to be green (verify.py's ticket row
needs a passed ticket, and a ticket needs green focused and strict runs), and nothing is dropped. This file only says
whether a release is a small-fix content release; the laptop's full-run gate asks it before an early integ/ push.

A release is one only when every one of these holds; otherwise it keeps today's order (round, ticket, then integ/):
  1. its SHIP (the review file recorded for exactly this commit) has a reviewed line `small-fix-content: <why>`, at least
     20 characters: the reviewer, not a path rule, says it is a set of small fixes;
  2. the commit is built on origin/main (main is an ancestor) and changes at least one file;
  3. every changed file (origin/main...commit, renames as two paths) is under content/, or is an exception or baseline
     list of tools/quest-check/ (a name ending _allow, _baseline or allowlist, .tsv or .txt). Tools, CI, the harness,
     api/, engine/, server/, the build and anything else: no (a tools or shared-code release keeps its order);
  4. no changed file is boss work: content/bosses/, a boss baseline (content/**/boss-baseline/) or a *FightTest.kt
     (a boss release keeps its order);
  5. no changed file is on tools/ci/core_paths.tsv (today none of that list is under content/: this guards a later row).
A release can't widen these rules for itself: rule 3 refuses any change under tools/ci/.
Anything that can't be read means "no", never the earlier start.

Usage: python3 -I tools/ci/small_fix_release.py <rev> <ship file> [base, default origin/main]   exit 0 yes, 1 no
First line: `SMALL-FIX yes` or `SMALL-FIX no: <reason>`.
"""
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
CORE = os.path.join(HERE, "core_paths.tsv")
LINE = re.compile(r"^small-fix-content: (\S.{19,})$", re.M)
LISTS = re.compile(r"^tools/quest-check/[^/]+([_-](allow|baseline)|allowlist)\.(tsv|txt)$")
BOSS = (re.compile(r"^content/bosses/"), re.compile(r"^content/(.+/)?boss-baseline/"), re.compile(r"FightTest\.kt$"),
        re.compile(r"^content/.*/[^/]*Boss[^/]*\.kt$"))  # boss helpers too (PersonalBossFight, QuestBossField, BossReach...)
# Shared code under content/ (beside-route review 2, 12-28): every template quest, the test harness, shared world code,
# the build. A journal under framework/journals/ is one quest's text and stays allowed.
SHARED = (re.compile(r"^content/quests/src/main/kotlin/org/rsmod/content/quests/framework/"),
          re.compile(r"^content/quests/src/main/resources/org/rsmod/content/quests/framework/(?!journals/[^/]+\.journal$)"),
          re.compile(r"^content/generic/"),
          re.compile(r"(^|/)build\.gradle\.kts$"),
          re.compile(r"^content/.*/src/integration/(?!.*Test\.kt$)"),  # a non-test file there: a runner, a helper, spec/
          re.compile(r"^content/.*/src/integration/.*/(spec|framework)/"))
MAX_FILES = 100  # a set of small fixes; more is a release of its own (r37: 24 files of one quest passed on paths alone)


def core_paths(text):
    """The path column of core_paths.tsv (comments and =limit rows left out)."""
    return [p for p in (l.split("\t", 1)[0].strip() for l in text.splitlines() if not l.startswith(("#", "="))) if p]


def on_core(path, core):
    return any(path == c or (c.endswith("/") and path.startswith(c)) for c in core)


def verdict(paths, ship_text, built_on_main, core):
    """-> (True, why) or (False, reason). Pure: the caller reads git and the files."""
    m = LINE.search(ship_text or "")
    if not m:
        return False, "the SHIP has no reviewed 'small-fix-content: <why>' line (20 characters at least)"
    if not built_on_main:
        return False, "the commit is not built on origin/main"
    if not paths:
        return False, "the commit changes no file"
    if len(paths) > MAX_FILES:
        return False, f"{len(paths)} files: more than {MAX_FILES} is no set of small fixes"
    for p in paths:
        if not (p.startswith("content/") or LISTS.match(p)):
            return False, f"{p} is not under content/ and not a tools/quest-check exception or baseline list"
        if any(b.search(p) for b in BOSS):
            return False, f"{p} is boss work"
        if any(s.search(p) for s in SHARED):
            return False, f"{p} is shared code (framework, harness, generic world code or the build)"
        if on_core(p, core):
            return False, f"{p} is on core_paths.tsv"
    return True, f"{len(paths)} files, all small-fix content: {m.group(1)[:150]}"


def main(argv):
    if len(argv) not in (3, 4):
        print("SMALL-FIX no: usage: small_fix_release.py <rev> <ship file> [base]")
        return 1
    rev, ship, base = argv[1], argv[2], argv[3] if len(argv) == 4 else "origin/main"
    try:
        with open(ship, encoding="utf-8") as f:
            text = f.read()
        with open(CORE, encoding="utf-8") as f:
            core = core_paths(f.read())
        on_main = subprocess.run(["git", "merge-base", "--is-ancestor", base, rev], capture_output=True).returncode == 0
        paths = subprocess.run(["git", "diff", "--name-only", "--no-renames", f"{base}...{rev}"],
                               capture_output=True, text=True, check=True).stdout.split()
    except (OSError, subprocess.CalledProcessError) as e:
        print(f"SMALL-FIX no: could not read: {str(e)[:200]}")
        return 1
    ok, why = verdict(paths, text, on_main, core)
    print("SMALL-FIX yes\n  " + why if ok else "SMALL-FIX no: " + why)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
