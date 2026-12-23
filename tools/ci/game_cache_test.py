#!/usr/bin/env python3
"""Must-fail and must-pass cases for tools/ci/game_cache.py and the game-cache.yml wiring (run in Batch boot)."""
import datetime
import glob
import io
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import game_cache as gc  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(HERE))
NOW = datetime.datetime(2026, 12, 23, 18, 0, tzinfo=datetime.timezone.utc)
SHA = "a" * 40


def read(p):
    return open(os.path.join(ROOT, p), encoding="utf-8").read()


def caches(keys_by_try, fail=()):
    """A made-up cache list: keys_by_try[i] = the keys on main after i waits (the last one repeats)."""
    state = {"waits": 0}

    def api(path):
        if any(f in path for f in fail):
            raise RuntimeError("GitHub said: " + path)
        there = keys_by_try[min(state["waits"], len(keys_by_try) - 1)]
        key = path.split("key=")[1].split("&")[0]
        return {"actions_caches": [{"key": k, "ref": "refs/heads/main"} for k in there if k.startswith(key)]
                + [{"key": key, "ref": "refs/heads/integ/x"}]}
    api.state = state
    return api


def saved(api):
    out, slept = io.StringIO(), []

    def sleep(s):
        slept.append(s)
        api.state["waits"] += 1
    rc = gc.main(["saved", "v1", "p1"], api, out, NOW, sleep)
    return rc, out.getvalue(), slept


def status(runs):
    out = io.StringIO()
    gc.main(["status", SHA], lambda p: {"workflow_runs": runs}, out, NOW)
    return out.getvalue()


def cases():
    rc, out, slept = saved(caches([{"v1", "p1"}]))
    yield "both keys on main at once: green, no wait", rc == 0 and "GAME-CACHE saved vanilla=v1 packed=p1" in out and slept == []
    rc, out, slept = saved(caches([{"v1"}, {"v1"}, {"v1", "p1"}]))
    yield "the list lags: the packed key shows on the third try, green after two waits", rc == 0 and len(slept) == 2
    rc, out, slept = saved(caches([{"v1"}]))
    yield ("packed key never shows (must-fail): red after a minute of tries, names it and only it",
           rc == 1 and "GAME-CACHE missing p1" in out and "missing v1" not in out and len(slept) == gc.TRIES - 1)
    rc, out, _ = saved(caches([{"v1-old", "p1x"}]))
    yield "a key that only starts the same, or saved on another branch, is no save (must-fail)", rc == 1 and out.count("missing") == 2
    rc, out, _ = saved(caches([{"v1", "p1"}], fail=("caches?",)))
    yield "the API failing every time is absent, never present (must-fail)", rc == 1
    yield ("status: no run on main's sha says never ran", "never ran on main aaaaaaaaa" in status([]))
    yield ("status: a run still packing says still running, retry in N min",
           "still running (run 5): retry in 4 min" in status([{"id": 5, "status": "in_progress", "created_at": "2026-12-23T17:57:00Z",
                                                             "run_started_at": "2026-12-23T17:57:00Z"}]))
    yield ("status: the newest finished red says finished failure, not running",
           "finished failure (run 6)" in status([{"id": 5, "status": "in_progress", "created_at": "2026-12-23T17:50:00Z"},
                                                {"id": 6, "status": "completed", "conclusion": "failure",
                                                 "created_at": "2026-12-23T17:55:00Z"}]))
    yield "usage", gc.main(["saved", "v1"], None, io.StringIO()) == 2

    wf, keys = read(".github/workflows/game-cache.yml"), read(".github/actions/game-cache-keys/action.yml")
    install, tc = read(".github/actions/rsmod-install/action.yml"), read(".github/workflows/ticket-checks.yml")
    yield ("wiring: main pushes only, contents read + actions read, a timeout, a queue that never cancels a save",
           "on:\n  push:\n    branches:\n      - main\n\n" in wf and "pull_request" not in wf and "workflow_run" not in wf
           and "    permissions:\n      contents: read\n      actions: read" in wf and "timeout-minutes: 30" in wf
           and "concurrency:\n  group: game-cache\n  cancel-in-progress: false" in wf)
    yield ("wiring: no ${{ }} expression inside any run: block (values come in through env)",
           not any("${{" in block.split("\n      - ")[0] for block in wf.split("run: ")[1:]))
    # One source for the keys: the keys action is the only file under .github/ that spells a key; rsmod-install,
    # game-cache.yml and ticket-checks.yml (on main's copy, keyed on main's checkout) all use it.
    spelled = [p for p in glob.glob(os.path.join(ROOT, ".github", "**", "*.yml"), recursive=True)
               if "rsmod-packed-v1-" in open(p, encoding="utf-8").read() or "rsmod-vanilla-v1-" in open(p, encoding="utf-8").read()]
    yield ("keys (must-fail if they ever differ): one action computes them, everybody uses it",
           [os.path.relpath(p, ROOT).replace(os.sep, "/") for p in spelled] == [".github/actions/game-cache-keys/action.yml"]
           and "uses: ./.github/actions/game-cache-keys" in install and "uses: ./.github/actions/game-cache-keys" in wf
           and "cp .main-checkout/.github/actions/game-cache-keys/action.yml" in tc
           and "uses: ./.github/actions/main-game-cache-keys\n        with:\n          root: .main-checkout/" in tc
           and "format('{0}api/core/src/main/kotlin/org/rsmod/api/core/Build.kt', inputs.root)" in keys)
    pack = wf.split("- name: Pack and save the game cache", 1)[1].split("\n\n", 1)[0]
    # The must-fail case of the review (12-23): main reused a release run (nothing booted) and a key is missing. The
    # pack looks only at the two lookups, at no run or reuse, so it still packs and saves.
    yield ("reuse found + key missing: it still packs (the pack step's condition is the two lookups and nothing else)",
           "if: steps.vanilla.outputs.cache-hit != 'true' || steps.packed.outputs.cache-hit != 'true'" in pack
           and "reuse" not in wf.split("jobs:", 1)[1].lower() and "needs:" not in wf
           and "RSMOD_GAME_CACHE_SAVE: '1'" in wf and "uses: ./.github/actions/rsmod-install" in pack)
    yield ("wiring: both lookups, then the pack, then the read back on main through game_cache.py",
           wf.count("lookup-only: true") == 2 and wf.index("Pack and save") < wf.index('game_cache.py saved "$VKEY" "$PKEY"'))
    yield ("ticket-checks: a miss stays red (fail-on-cache-miss) and says why from main's game_cache.py, never waits",
           tc.count("fail-on-cache-miss: true") == 2 and "if: failure() && (steps.vanilla.outcome == 'failure' || "
           "steps.packed.outcome == 'failure')" in tc and 'python3 -I "$script" status "$MAIN_SHA"' in tc
           and "sleep" not in tc)


def main():
    got = list(cases())
    bad = [n for n, ok in got if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"GAME-CACHE-FIXTURES cases={len(got)} ok={len(got) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
