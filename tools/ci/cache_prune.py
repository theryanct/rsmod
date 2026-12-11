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
  other gradle-*  delete when not used for STALE_DAYS days (content-hash keys: no "newest")

Dry run by default; --apply deletes. Prints a CACHE-PRUNE summary line (counts, not exit 0).
"""
import json
import os
import subprocess
import sys
from datetime import datetime, timedelta, timezone

KEEP_PACKED = 2
STALE_DAYS = 2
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
        e(8, "gradle-dependencies-v1-old", "2026-11-30T00:00:00Z", "2026-12-08T00:00:00Z"),
        e(9, "gradle-dependencies-v1-live", "2026-11-30T00:00:00Z", "2026-12-11T17:00:00Z"),
        e(11, "gradle-home-v1|Linux-X64|dist[a8]-aaa", "2026-12-09T00:00:00Z"),
        e(12, "gradle-home-v1|Linux-X64|dist[a8]-bbb", "2026-12-11T00:00:00Z"),
        e(10, "gradle-home-v1|Linux-X64|build[b8]-ccc", "2026-12-01T00:00:00Z", ref="refs/heads/fix/x"),
    ]
    delete, keep = plan(entries, now)
    got = sorted(x["id"] for x in delete)
    assert got == [1, 5, 8, 11], got
    assert len(keep) == 8
    print("cache_prune self-test OK")


def main():
    if "--self-test" in sys.argv:
        return self_test()
    # Not `gh repo view`: in a fork checkout it can resolve to the upstream repo.
    repo = os.environ.get("GITHUB_REPOSITORY") or "theryanct/rsmod"
    out = subprocess.check_output(
        ["gh", "api", "--paginate", f"repos/{repo}/actions/caches?per_page=100",
         "--jq", ".actions_caches[]"], text=True)
    entries = [json.loads(line) for line in out.splitlines() if line.strip()]
    delete, keep = plan(entries, datetime.now(timezone.utc))
    apply, failed = "--apply" in sys.argv, 0
    for e in delete:
        print(f"{'delete' if apply else 'would delete'} {e['size_in_bytes'] // 1_000_000:>5} MB  {e['key'][:90]}")
        if apply and subprocess.run(
                ["gh", "api", "-X", "DELETE", f"repos/{repo}/actions/caches/{e['id']}"],
                stdout=subprocess.DEVNULL).returncode != 0:
            failed += 1
    mb = lambda xs: sum(x["size_in_bytes"] for x in xs) // 1_000_000
    print(f"CACHE-PRUNE entries={len(entries)} delete={len(delete)} delete_mb={mb(delete)} "
          f"keep={len(keep)} keep_mb={mb(keep)} applied={int(apply)} failed={failed}")
    if not entries:
        sys.exit("CACHE-PRUNE: the cache list came back empty (token or API problem)")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
