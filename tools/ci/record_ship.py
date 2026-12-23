#!/usr/bin/env python3
"""Record a SHIP review on one commit, with the SHIP file itself (bundle_check (i), 2026-12-13).

Item owners: after the fresh review says SHIP, write it to a file and record it on the item's sha:

    python -I tools/ci/record_ship.py <sha> <SHIP file>      (from any rsmod checkout with the sha)

The SHIP file starts with this fixed 3-line header (exact, lowercase hex, full 40-char shas):

    Verdict SHIP
    sha: <full sha of the commit reviewed: the one given here>
    scope: full                                  (the review covered merge-base(main)..sha)
    scope: delta <full sha of the earlier reviewed commit>   (it covered only base..sha)

then the review text, then any rail keys the item needs (`ratchet-guard: <why>`, `ci-rail: <why>`,
`no-test: <why>`, `no-scenario: <why>`). Scope is read from the header only, never from the prose.
A delta's base must be a strict ancestor of the sha and carry a counting SHIP itself (recorded with
this tool) or already be in origin/main. A conflicted manager merge needs its own SHIP on the
merge sha: normally `scope: full`. A delta onto its first parent counts only when that parent has
its own counting SHIP or is in main (a merge on the bundle line usually has neither).

Writes the `review` section of ~/.claude/checks/theryanct_rsmod/<full sha>.json (the section the
merge gate reads: verdict + summary) plus the file's full text, its sha256 and its path. An integ/**
bundle counts a constituent only through this record: bundle_check re-hashes ship_text and re-checks
the header.

Then posts the record as the commit status ship/independent (tools/ci/ship_status.py write, read back): exit 1 when
that fails, with the record kept.

Refuses a missing or malformed header, a header sha that is not the given commit, and a delta base
that is not a reviewed ancestor (the same review_problems bundle_check runs).
"""
import hashlib
import os
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bundle_check  # noqa: E402

REPO = "theryanct/rsmod"


def refusal(sha, text, is_ancestor, load):
    """Why this SHIP text may not be recorded on `sha` (None = it may): bundle_check's own
    review_problems on the record it would write. Pinned by bundle_check_test."""
    rec = {"review": {"verdict": "SHIP", "ship_text": text,
                      "ship_sha256": hashlib.sha256(text.encode("utf-8")).hexdigest()}}
    why = bundle_check.review_problems(rec, sha, is_ancestor, load)
    return "; ".join(why) if why else None


def git_is_ancestor(a, b):  # b None: a is already in origin/main
    return subprocess.run(["git", "merge-base", "--is-ancestor", a, b or "origin/main"],
                          capture_output=True).returncode == 0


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
    sys.path.insert(0, os.path.join(os.path.expanduser("~"), ".claude", "hooks"))
    import check_record  # noqa: PLC0415 (outside the repo: the merge gate's record store)

    why = refusal(sha, text, git_is_ancestor, lambda s: check_record.load(REPO, s))
    if why:
        print(f"record_ship: {why}")
        return 2

    out = check_record.write_section(REPO, sha, "review", {
        "verdict": "SHIP", "summary": text.strip()[:4000], "ship_text": text,
        "ship_sha256": hashlib.sha256(text.encode("utf-8")).hexdigest(), "ship_file": os.path.abspath(path)})
    print(out)
    # The SHIP as the commit status ship/independent (release-events item 2), read back before it counts. The record
    # above stays even when the post fails: run `ship_status.py write <sha>` again then.
    import ship_status  # noqa: PLC0415
    return ship_status.write(sha, ship_status.Gh(), ship_status.load_record(sha))


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
