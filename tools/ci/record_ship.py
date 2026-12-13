#!/usr/bin/env python3
"""Record a SHIP review on one commit, with the SHIP file itself (bundle_check (i), 2026-12-13).

Item owners: after the fresh review says SHIP, write it to a file and record it on the item's sha:

    python -I tools/ci/record_ship.py <sha> <SHIP file>      (from any rsmod checkout with the sha)

The SHIP file: first line exactly `Verdict SHIP`, then the review, then the rail keys the item needs
(`ratchet-guard: <why>`, `ci-rail: <why>`, `no-test: <why>`, `no-scenario: <why>`). Optional
`sha: <full sha>` names the commit reviewed; it must be the one given here.
Delta review (a review of only the fix on top of an earlier reviewed sha): add the lines
`delta: <full sha of the earlier reviewed commit>` and `sha: <full sha of this commit>`. A bundle
counts it only with both lines, when the delta base is a strict ancestor of the sha, and when the
base carries a counting SHIP itself (or is already in main). Write these lines exactly as
`sha: <40 hex>` / `delta: <40 hex>` (markdown bullets/bold allowed); any other line labelled sha or
delta (`Delta base: ...`, `1. delta:`, `| delta | ... |`, a short sha) is refused. Prose that only
mentions a sha mid-sentence is fine. A conflicted manager merge needs a full SHIP on the
merge sha: a delta onto its first parent never counts (that parent has no record of its own).

Writes the `review` section of ~/.claude/checks/theryanct_rsmod/<full sha>.json (the section the
merge gate reads: verdict + summary) plus the file's full text, its sha256 and its path. An integ/**
bundle counts a constituent only through this record: bundle_check re-hashes ship_text, and reads
the rail keys (ratchet-guard, ci-rail, no-test, no-scenario) and any delta lines from it.

Refuses unless the file's first line is `Verdict SHIP`, <sha> is a commit in this checkout, any
`sha:` line names that same full sha, and a `delta:` line comes with a `sha:` line.
"""
import hashlib
import os
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bundle_check  # noqa: E402

REPO = "theryanct/rsmod"


def refusal(sha, text):
    """Why this SHIP text may not be recorded on `sha` (None = it may). Pinned by bundle_check_test."""
    first = text.splitlines()[0].strip() if text.strip() else ""
    if first != "Verdict SHIP":
        return f"first line must be `Verdict SHIP` (got {first[:40]!r})"
    named, problems = bundle_check.ship_lines(text)
    if problems:
        return "; ".join(problems)
    if "sha" in named and named["sha"] != sha:
        return f"the SHIP file names sha {named['sha']}, not {sha}"
    if "delta" in named and "sha" not in named:
        return "a delta review needs a `sha: <full sha>` line too"
    if named.get("delta") == sha:
        return "a delta review's base cannot be the sha itself"
    return None


def main(argv):
    if len(argv) != 2:
        print("usage: record_ship.py <sha> <SHIP file>")
        return 2
    rev, path = argv
    r = subprocess.run(["git", "rev-parse", "--verify", "--quiet", f"{rev}^{{commit}}"],
                       capture_output=True, text=True)
    sha = r.stdout.strip()
    if r.returncode != 0 or len(sha) != 40:
        print(f"record_ship: {rev} is not a commit here (fetch it first)")
        return 2
    text = open(path, "rb").read().decode("utf-8-sig", errors="replace")
    why = refusal(sha, text)
    if why:
        print(f"record_ship: {why}")
        return 2
    sys.path.insert(0, os.path.join(os.path.expanduser("~"), ".claude", "hooks"))
    import check_record  # noqa: PLC0415 (outside the repo: the merge gate's record store)

    out = check_record.write_section(REPO, sha, "review", {
        "verdict": "SHIP", "summary": text.strip()[:4000], "ship_text": text,
        "ship_sha256": hashlib.sha256(text.encode("utf-8")).hexdigest(), "ship_file": os.path.abspath(path)})
    print(out)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
