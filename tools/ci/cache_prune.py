#!/usr/bin/env python3
"""Prune superseded GitHub Actions cache entries (Ryan 2026-12-11).

Every main push saves a new ~2.2 GB gradle home and, when cache inputs change, a new 640 MB packed
game cache. Nothing removed the old ones, so the repo sat over the 10 GB limit and GitHub evicted
by least-recent use, which can drop the current packed cache as easily as an old gradle home.

Rules (entries on refs/heads/main only; anything else is left alone):
  gradle-home-*   keep the newest entry per job key (the text before the trailing -<sha>)
  rsmod-packed-*  keep the KEEP_PACKED (2) most recently USED: the key is a content hash, so a
                  revert re-uses an old entry without re-saving it (created_at would delete it)
  rsmod-vanilla-* never deleted
  other gradle-*  delete when not used for STALE_DAYS (14) days (content-hash keys: no "newest"). A kept gradle home
                  names the dependency entry it was built with, and a run on an unchanged sha restores the home
                  without touching that entry. At 2 days the prune deleted an entry the newest strict homes still
                  named, and every shard went back to Maven and got 429s (rsmod-backlog#1239). The LIMIT_GB check
                  below still bounds what is kept.

Dry run by default; --apply deletes. Prints a CACHE-PRUNE summary line (counts, not exit 0).
Exit 1 when a delete failed, or when the repo would hold more than LIMIT_GB (8) after the prune:
kept entries on every ref plus failed deletes (v8 M1, "Actions cache GB").
--self-test runs the fixtures (CACHE-PRUNE-FIXTURES cases=N ok=M; Batch boot and cache-prune.yml).
"""
import json
import os
import subprocess
import sys
from datetime import datetime, timedelta, timezone

LIMIT_GB = 8  # v8 M1: GitHub evicts at 10 GB; above 8 after a prune the run is red (no flag lowers this)
KEEP_PACKED = 2
STALE_DAYS = 14  # was 2 until rsmod-backlog#1239 (12-29): see the docstring's "other gradle-*"
MAIN = "refs/heads/main"


def plan(entries, now):
    """Returns (delete, keep) lists of entries. Pure: unit-tested by --self-test."""
    delete, groups = [], {}
    for e in entries:
        key = e["key"]
        if e.get("ref") != MAIN or key.startswith("rsmod-vanilla-"):
            continue
        if key.startswith("gradle-home-"):
            groups.setdefault(("home", key.rsplit("-", 1)[0]), []).append(e)
        elif key.startswith("rsmod-packed-"):
            groups.setdefault(("packed", ""), []).append(e)
        elif key.startswith("gradle-"):
            used = datetime.fromisoformat(e["last_accessed_at"].replace("Z", "+00:00"))
            if now - used > timedelta(days=STALE_DAYS):
                delete.append(e)
    for (kind, _), group in groups.items():
        packed = kind == "packed"
        group.sort(key=lambda e: e["last_accessed_at" if packed else "created_at"], reverse=True)
        delete.extend(group[KEEP_PACKED if packed else 1:])
    gone = {e["id"] for e in delete}
    return delete, [e for e in entries if e["id"] not in gone]


def size_after(keep, failed):
    """(GB, over) for what the repo holds once this run is done: every kept entry (all refs, the
    limit is repo-wide) plus every delete that failed. Over LIMIT_GB is a red run (v8 M1)."""
    total = sum(e["size_in_bytes"] for e in keep) + sum(e["size_in_bytes"] for e in failed)
    gb = total / 1_000_000_000
    return gb, gb > LIMIT_GB


def delete_all(delete, run, repo, apply, out=print):
    """Delete each planned entry. run(args) -> (returncode, stderr text). -> (failed, gone).
    12-25: GitHub evicts and expires entries on its own; one gone between the list and the DELETE answers
    404 Not Found. That entry is gone (said, not failed): it neither turns the run red nor counts toward the limit."""
    failed, gone = [], []
    for e in delete:
        out(f"{'delete' if apply else 'would delete'} {e['size_in_bytes'] // 1_000_000:>5} MB  {e['key'][:90]}")
        if not apply:
            continue
        rc, err = run(["gh", "api", "-X", "DELETE", f"repos/{repo}/actions/caches/{e['id']}"])
        if rc == 0:
            continue
        if "HTTP 404" in (err or ""):
            out(f"gone (404: evicted or expired since the list) {e['key'][:90]}")
            gone.append(e)
        else:
            failed.append(e)
    return failed, gone


def _gh(args):
    r = subprocess.run(args, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, text=True)
    return r.returncode, r.stderr


def self_test():
    now = datetime(2026, 12, 11, 18, 0, tzinfo=timezone.utc)

    def e(i, key, created, used=None, ref=MAIN):
        return {"id": i, "key": key, "ref": ref, "size_in_bytes": 1,
                "created_at": created, "last_accessed_at": used or created}

    entries = [
        e(1, "gradle-home-v1|Linux-X64|build[b8]-aaa", "2026-12-09T00:00:00Z"),
        e(2, "gradle-home-v1|Linux-X64|build[b8]-bbb", "2026-12-11T00:00:00Z"),
        e(3, "gradle-home-v1|Linux-X64|strict[c1]-aaa", "2026-12-09T00:00:00Z"),
        # Reverted-to inputs: the oldest packed entry is the one main uses now, so it stays.
        e(4, "rsmod-packed-v1-1", "2026-12-08T00:00:00Z", "2026-12-11T17:00:00Z"),
        e(5, "rsmod-packed-v1-2", "2026-12-09T00:00:00Z"),
        e(6, "rsmod-packed-v1-3", "2026-12-10T00:00:00Z"),
        e(7, "rsmod-vanilla-v1-x", "2026-11-01T00:00:00Z"),
        e(8, "gradle-dependencies-v1-old", "2026-11-10T00:00:00Z", "2026-11-26T00:00:00Z"),
        e(9, "gradle-dependencies-v1-live", "2026-11-30T00:00:00Z", "2026-12-11T17:00:00Z"),
        e(11, "gradle-home-v1|Linux-X64|dist[a8]-aaa", "2026-12-09T00:00:00Z"),
        e(12, "gradle-home-v1|Linux-X64|dist[a8]-bbb", "2026-12-11T00:00:00Z"),
        e(10, "gradle-home-v1|Linux-X64|build[b8]-ccc", "2026-12-01T00:00:00Z", ref="refs/heads/fix/x"),
    ]
    cases, ok = 0, 0

    def check(name, cond):
        nonlocal cases, ok
        cases += 1
        ok += bool(cond)
        print(f"{'ok  ' if cond else 'FAIL'} {name}")

    delete, keep = plan(entries, now)
    got = sorted(x["id"] for x in delete)
    check("plan: superseded homes, an old packed entry and a stale gradle-* go", got == [1, 5, 8, 11])
    check("plan: the rest is kept", len(keep) == 8)

    # rsmod-backlog#1239, 12-15: strict homes saved 21:19 name gradle-dependencies 00095e81, last restored 12-13 15:30;
    # their own save of it was refused (it existed), so the save didn't count as a use. The 21:23 prune must keep it.
    bug_now = datetime(2026, 12, 15, 21, 23, tzinfo=timezone.utc)
    bug = [e(21, "gradle-home-v1|Linux-X64|strict[s0]-cc85217b9", "2026-12-15T21:19:00Z"),
           e(22, "gradle-dependencies-v1-00095e81", "2026-12-06T00:00:00Z", "2026-12-13T15:30:00Z"),
           e(23, "gradle-dependencies-v1-gone", "2026-11-20T00:00:00Z", "2026-11-30T21:00:00Z")]
    bug_delete, _ = plan(bug, bug_now)
    check("#1239: a dependency entry unused for 2 days, beside a new home that names it, is kept",
          22 not in [x["id"] for x in bug_delete])
    check("#1239 must fail: one unused for more than 14 days still goes", [x["id"] for x in bug_delete] == [23])

    GB = 1_000_000_000
    sized = lambda i, n: {"id": i, "size_in_bytes": int(n * GB)}
    check("pass: 7.9 GB kept", size_after([sized(1, 7.9)], []) == (7.9, False))
    gb, over = size_after([sized(1, 4.0), sized(2, 4.1)], [])
    check("fail: 8.1 GB kept (summed over entries)", over and abs(gb - 8.1) < 1e-6)
    check("pass: exactly 8 GB", size_after([sized(1, 8.0)], [])[1] is False)
    check("fail: 7 GB kept + 1.5 GB whose delete failed", size_after([sized(1, 7.0)], [sized(2, 1.5)])[1])
    # A prune from 9 GB to 7 GB: the deleted entries no longer count.
    big = [sized(1, 7.0), sized(2, 2.0)]
    check("pass: a prune that brings 9 GB down to 7 GB",
          size_after([big[0]], [])[1] is False and size_after(big, [])[1])
    # 12-25: an entry gone between the list and the DELETE (404) is gone, not failed; any other error still fails.
    ents = [sized(1, 3.0) | {"key": "gradle-home-a"}, sized(2, 2.0) | {"key": "gradle-home-b"},
            sized(3, 1.0) | {"key": "gradle-home-c"}]
    answers = {1: (0, ""), 2: (1, "gh: Not Found (HTTP 404)"), 3: (1, "gh: Server Error (HTTP 500)")}
    sent, said = [], []
    failed, gone = delete_all(ents, lambda a: sent.append(a) or answers[int(a[-1].rsplit("/", 1)[1])], "o/r", True,
                              said.append)
    check("404 on delete: gone, said, not failed", [x["id"] for x in gone] == [2]
          and any(s.startswith("gone (404") for s in said))
    check("must fail: a 500 on delete is still failed (the run is red)", [x["id"] for x in failed] == [3])
    check("a gone entry does not count toward the limit", size_after([], failed)[0] == 1.0)
    check("must fail: a non-404 error naming 404 elsewhere is not gone",
          delete_all(ents[:1], lambda a: (1, "gh: HTTP 403: rate limit (404 retries)"), "o/r", True, said.append)[0] == ents[:1])
    sent.clear()
    check("dry run: deletes nothing", delete_all(ents, lambda a: sent.append(a) or (0, ""), "o/r", False, said.append)
          == ([], []) and sent == [])
    print(f"CACHE-PRUNE-FIXTURES cases={cases} ok={ok}")
    return 0 if ok == cases else 1


def main():
    if "--self-test" in sys.argv:
        sys.exit(self_test())
    # Not `gh repo view`: in a fork checkout it can resolve to the upstream repo.
    repo = os.environ.get("GITHUB_REPOSITORY") or "theryanct/rsmod"
    out = subprocess.check_output(
        ["gh", "api", "--paginate", f"repos/{repo}/actions/caches?per_page=100",
         "--jq", ".actions_caches[]"], text=True)
    entries = [json.loads(line) for line in out.splitlines() if line.strip()]
    delete, keep = plan(entries, datetime.now(timezone.utc))
    apply = "--apply" in sys.argv
    failed, gone = delete_all(delete, _gh, repo, apply)
    mb = lambda xs: sum(x["size_in_bytes"] for x in xs) // 1_000_000
    # Dry run: the size the repo WOULD hold after an apply (the deletes are planned, not failed).
    gb, over = size_after(keep, failed)
    print(f"CACHE-PRUNE entries={len(entries)} delete={len(delete)} delete_mb={mb(delete)} "
          f"keep={len(keep)} keep_mb={mb(keep)} applied={int(apply)} failed={len(failed)} gone={len(gone)} "
          f"kept_gb={gb:.2f} limit_gb={LIMIT_GB}")
    if not entries:
        sys.exit("CACHE-PRUNE: the cache list came back empty (token or API problem)")
    if over:
        print(f"CACHE-PRUNE FAIL {gb:.2f} GB after the prune is over the {LIMIT_GB} GB limit: "
              "find what grew (gh api repos/<repo>/actions/caches) before GitHub evicts at 10 GB")
    sys.exit(1 if failed or over else 0)


if __name__ == "__main__":
    main()
