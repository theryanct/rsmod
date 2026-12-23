#!/usr/bin/env python3
"""The game cache on main (game-cache.yml, 12-23).

    game_cache.py saved <vanilla key> <packed key>   both keys saved on refs/heads/main? Retries for a minute (the cache
                                                     list can lag); exit 1 naming each key still absent.
    game_cache.py status <main sha>                  why main's keys may be missing, for ticket-checks.yml: game-cache.yml
                                                     on that sha still running (retry in N min), finished red, or never
                                                     ran. Always exit 0: it explains a miss, it judges nothing.

Fixture: game_cache_test.py.
"""
import datetime
import json
import subprocess
import sys
import time
import urllib.parse

REPO = "theryanct/rsmod"
WORKFLOW = "game-cache.yml"
TRIES, WAIT = 7, 10  # a minute
PACK_MINUTES = 7  # the pack takes 5-7 min


def gh(path, run=subprocess.run):
    r = run(["gh", "api", path], capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError(f"GitHub said: {path}: {r.stderr.strip()[:200]}")
    return json.loads(r.stdout)


def on_main(key, api):
    """Is exactly this key saved on refs/heads/main? (The API's key filter is a prefix.)"""
    got = api(f"repos/{REPO}/actions/caches?key={urllib.parse.quote(key)}&ref=refs/heads/main&per_page=100")
    return any(c.get("key") == key and c.get("ref") == "refs/heads/main" for c in got.get("actions_caches", []))


def saved(keys, api, sleep=time.sleep, tries=TRIES):
    """-> the keys still absent after the last try ([] = all saved). A failing API call counts as absent."""
    missing = list(keys)
    for i in range(tries):
        still = []
        for k in missing:
            try:
                there = on_main(k, api)
            except RuntimeError:
                there = False
            if not there:
                still.append(k)
        missing = still
        if not missing or i == tries - 1:
            return missing
        sleep(WAIT)
    return missing


def status(sha, api, now):
    """One line: what game-cache.yml did on main's [sha]."""
    runs = api(f"repos/{REPO}/actions/workflows/{WORKFLOW}/runs?head_sha={sha}&per_page=20").get("workflow_runs", [])
    if not runs:
        return f"GAME-CACHE never ran on main {sha[:9]}: nothing will save its keys; a push to main (or a real boot) must"
    r = max(runs, key=lambda w: (w.get("created_at") or "", w["id"]))
    if r.get("status") != "completed":
        started = datetime.datetime.fromisoformat(str(r.get("run_started_at") or r["created_at"]).replace("Z", "+00:00"))
        left = max(1, PACK_MINUTES - int((now - started).total_seconds() // 60))
        return f"GAME-CACHE {WORKFLOW} on main {sha[:9]} still running (run {r['id']}): retry in {left} min"
    return f"GAME-CACHE {WORKFLOW} on main {sha[:9]} finished {r.get('conclusion')} (run {r['id']}): it will not save; look at it"


def main(argv, api=gh, out=sys.stdout, now=None, sleep=time.sleep):
    if len(argv) == 3 and argv[0] == "saved":
        missing = saved(argv[1:], api, sleep)
        for k in missing:
            print(f"::error::GAME-CACHE missing {k}: the save did not land on main; the next ticket-checks run will miss it",
                  file=out)
        if not missing:
            print(f"GAME-CACHE saved vanilla={argv[1]} packed={argv[2]}", file=out)
        return 1 if missing else 0
    if len(argv) == 2 and argv[0] == "status":
        try:
            line = status(argv[1], api, now or datetime.datetime.now(datetime.timezone.utc))
        except (RuntimeError, ValueError, KeyError) as e:
            line = f"GAME-CACHE status unknown: {e}"
        print(line, file=out)
        return 0
    print("usage: game_cache.py saved <vanilla key> <packed key> | status <main sha>", file=out)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
