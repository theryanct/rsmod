#!/usr/bin/env python3
"""quest_spec_golden.py: regenerate the checker golden set (shipped, known-good quests) and run
devops' checkers over it. Any error is a checker bug or a generator bug, never a quest bug.

  python -I quest_spec_golden.py [--repo DIR] [--no-check] [quest ...]

Writes ~/code/quest-spec-work/golden/<key>/ (quest_spec_gen.py --golden), then
<key>.speclint.json / <key>.grade.json beside it, and prints one line per quest + each error rule.
"""
import argparse
import json
import os
import shutil
import subprocess
import sys

HOME = os.path.expanduser("~")
HERE = os.path.dirname(os.path.abspath(__file__))
# NOT the gating golden set: that is checker's (~/code/quest-audit/golden/, its README is the source of
# truth; manager 12-08). This is skilling's generator regression only, in its own dir.
GOLDEN = os.path.join(HOME, "code", "quest-spec-work", "golden-skilling-old")
QUESTS = ["Imp Catcher", "Cook's Assistant", "The Dig Site", "The Giant Dwarf", "Legends' Quest", "Grim Tales",
          "Romeo & Juliet", "The Restless Ghost", "Doric's Quest", "Sheep Shearer"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("quests", nargs="*")
    ap.add_argument("--repo", default=os.path.join(HOME, "code", "rsmod-skilling-specgen"))
    ap.add_argument("--no-check", action="store_true")
    ap.add_argument("--out", help="output dir (default golden-skilling-old; never checker's quest-audit/golden)")
    a = ap.parse_args()
    sys.path.insert(0, HERE)
    from quest_spec_gen import snake
    global GOLDEN
    if a.out:
        GOLDEN = a.out
    os.makedirs(GOLDEN, exist_ok=True)
    bad = 0
    for q in a.quests or QUESTS:
        key = snake(q)
        out = os.path.join(GOLDEN, key)
        if os.path.isdir(out) and os.path.basename(out) == key and key:
            shutil.rmtree(out)
        p = subprocess.run([sys.executable, "-I", os.path.join(HERE, "quest_spec_gen.py"), q, "--golden", "--fetch-missing",
                            "--repo", a.repo, "--out", out], capture_output=True, text=True)
        if p.returncode != 0:
            print(f"{key}: GENERATOR FAILED\n{p.stderr[-800:]}")
            bad += 1
            continue
        if a.no_check:
            continue
        # The checkers read the repo's journal: stage the generator's pinned one (uncommitted, worktree).
        jdir = os.path.join(a.repo, "content", "quests", "src", "main", "resources", "org", "rsmod", "content", "quests",
                            "framework", "journals")
        for fn in os.listdir(out):
            if fn.endswith(".journal") and os.path.exists(os.path.join(jdir, fn)):
                shutil.copyfile(os.path.join(out, fn), os.path.join(jdir, fn))
        for tool in ("speclint", "grade"):
            spec = os.path.join(out, key + ".toml")
            r = subprocess.run([sys.executable, "-I", os.path.join(HERE, f"quest_{tool}.py"), spec, "--repo", a.repo],
                               capture_output=True, text=True)
            with open(os.path.join(GOLDEN, f"{key}.{tool}.json"), "w", encoding="utf-8") as f:
                f.write(r.stdout)
            try:
                res = json.loads(r.stdout.strip().splitlines()[-1])
            except (json.JSONDecodeError, IndexError):
                print(f"{key} {tool}: no JSON ({r.stderr[-200:]})")
                bad += 1
                continue
            errs = [x for x in res["findings"] if x["severity"] == "error"]
            bad += bool(errs)
            rules = sorted({x["rule"] for x in errs})
            print(f"{key} {tool}: pass={res['pass']} score={res.get('score')} errors={len(errs)} {rules}")
    print(f"golden: {len(a.quests or QUESTS)} quests, {bad} with errors")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
