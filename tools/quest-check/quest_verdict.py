#!/usr/bin/env python3
"""Per-quest verdict row (SpecPlayer M5 item 1, REPORT-ONLY, manager 2026-12-09). Joins, for every
spec'd quest, the three independent checks into one row:
  speclint  (loader rules: pass, errors)        quest_speclint.py --all --repo
  grade     (Wiki rubric: score, pass)          quest_grade.py <spec> --repo --no-metrics (local: needs wiki-cache)
  play-all  (SpecPlayer: walked/edges, reached, gaps by kind) from .data/integ/specplayer.tsv
            (tools/ci/specplayer_report.py output; nightly uploads it in integ-report-<sha>-<run id>)
and a combined verdict: PLAYS (speclint pass + grade pass + play-all FULL), GRADED (lint + grade
pass, play-all not FULL), or OPEN. Informational: it changes no gate and no FINAL definition.

    python quest_verdict.py [--repo .] [--specplayer .data/integ/specplayer.tsv] [--out FILE]

Prints QUEST-VERDICT <key> lint=.. grade=.. play=W/E verdict=.. per quest (TSV to --out).
"""
import argparse
import json
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))


def last_json(cmd):
    out = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    for line in reversed((out.stdout or "").splitlines()):
        line = line.strip()
        if line.startswith("{"):
            try:
                return json.loads(line)
            except json.JSONDecodeError:
                continue
    return None


def speclint_all(repo):
    """quest key -> (pass, errors) from one speclint --all run (one JSON object per spec, plus a total)."""
    out = subprocess.run([sys.executable, "-I", os.path.join(HERE, "quest_speclint.py"), "--all", "--repo", repo],
                         capture_output=True, text=True, encoding="utf-8", errors="replace").stdout or ""
    res = {}
    for line in out.splitlines():
        line = line.strip()
        if not line.startswith("{"):
            continue
        try:
            j = json.loads(line)
        except json.JSONDecodeError:
            continue
        for spec in j.get("specs", []) if isinstance(j.get("specs"), list) else []:
            res[spec.get("quest")] = (spec.get("pass"), sum(1 for f in spec.get("findings", []) if f.get("severity") == "error"))
        if j.get("quest") not in (None, "*"):
            res[j["quest"]] = (j.get("pass"), sum(1 for f in j.get("findings", []) if f.get("severity") == "error"))
    return res


def specplayer_rows(path):
    rows = {}
    if path and os.path.isfile(path):
        lines = open(path, encoding="utf-8").read().splitlines()
        head = lines[0].split("\t") if lines else []
        for ln in lines[1:]:
            r = dict(zip(head, ln.split("\t")))
            if r.get("quest"):
                rows[r["quest"]] = r
    return rows


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--repo", default=".")
    ap.add_argument("--specplayer", default=".data/integ/specplayer.tsv")
    ap.add_argument("--out")
    ap.add_argument("--no-grade", action="store_true", help="skip the Wiki grade (no wiki-cache)")
    a = ap.parse_args()
    specs_dir = os.path.join(a.repo, "content", "quests", "specs")
    keys = sorted(f[:-5] for f in os.listdir(specs_dir) if f.endswith(".toml"))
    lint = speclint_all(a.repo)
    play = specplayer_rows(os.path.join(a.repo, a.specplayer) if not os.path.isabs(a.specplayer) else a.specplayer)
    rows = [("quest", "lint", "grade", "play", "reached", "gaps", "verdict")]
    for k in keys:
        lp = lint.get(k)
        lint_s = "-" if lp is None else ("pass" if lp[0] else f"fail({lp[1]})")
        g = None if a.no_grade else last_json([sys.executable, "-I", os.path.join(HERE, "quest_grade.py"),
                                                os.path.join(specs_dir, k + ".toml"), "--repo", a.repo, "--no-metrics"])
        grade_s = "-" if not g else f"{g.get('score')}{'' if g.get('pass') else '!'}"
        p = play.get(k)
        play_s = "-" if not p else f"{p.get('walked')}/{p.get('edges')}"
        full = bool(p) and p.get("verdict") == "FULL"
        lint_ok = bool(lp and lp[0])
        grade_ok = bool(g and g.get("pass"))
        verdict = "PLAYS" if lint_ok and grade_ok and full else ("GRADED" if lint_ok and grade_ok else "OPEN")
        rows.append((k, lint_s, grade_s, play_s, (p or {}).get("reached", "-"), (p or {}).get("gaps", "-"), verdict))
        print(f"QUEST-VERDICT {k} lint={lint_s} grade={grade_s} play={play_s} verdict={verdict}")
    if a.out:
        with open(a.out, "w", encoding="utf-8", newline="\n") as fh:
            fh.write("\n".join("\t".join(map(str, r)) for r in rows) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
