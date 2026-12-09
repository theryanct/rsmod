#!/usr/bin/env python3
"""Golden-set gate for the quest spec checkers (stream C; local: needs wiki-cache + the golden dir).

    python quest_golden_gate.py [--golden DIR] [--repo DIR] [--update]

The golden set (checker's ~/code/quest-audit/golden/<key>/<key>.toml, shipped quests Ryan really
completed) is a regression fixture for quest_speclint.py + quest_grade.py: a checker change may not
change any golden verdict unless expected.tsv is updated with it. expected.tsv (beside the set):

    key <TAB> lint_pass <TAB> lint_errors <TAB> grade_pass <TAB> grade_min <TAB> grade_errors <TAB> note

lint_errors / grade_errors: sorted, comma-joined error RULES (not messages, not paths: portable).
grade_min: the score may not drop below it. Exit 0 = every quest matches; prints one JSON object
per quest and a summary. --update rewrites expected.tsv from the current run (after triage).
"""
import argparse
import json
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
GOLDEN = os.path.expanduser("~/code/quest-audit/golden")
COLS = ["key", "lint_pass", "lint_errors", "grade_pass", "grade_min", "grade_errors", "note"]


def run(tool, spec, repo):
    out = subprocess.run([sys.executable, "-I", os.path.join(HERE, tool), spec, "--repo", repo]
                         + (["--no-metrics"] if tool == "quest_grade.py" else []),
                         capture_output=True, text=True, encoding="utf-8", errors="replace").stdout
    try:
        return json.loads(out.strip().splitlines()[-1])
    except (ValueError, IndexError):
        return {"pass": False, "score": 0, "findings": [{"severity": "error", "rule": "crash", "msg": out[-300:]}]}


def errs(r):
    return ",".join(sorted({f["rule"] for f in r["findings"] if f["severity"] == "error"}))


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--golden", default=GOLDEN)
    ap.add_argument("--repo", default=os.path.dirname(os.path.dirname(HERE)))
    ap.add_argument("--update", action="store_true")
    a = ap.parse_args()
    exp_path = os.path.join(a.golden, "expected.tsv")
    expected = {}
    if os.path.isfile(exp_path):
        for line in open(exp_path, encoding="utf-8"):
            if line.startswith("#") or not line.strip():
                continue
            row = dict(zip(COLS, line.rstrip("\n").split("\t")))
            expected[row["key"]] = row
    rows, ok = [], True
    for key in sorted(os.listdir(a.golden)):
        spec = os.path.join(a.golden, key, key + ".toml")
        if not os.path.isfile(spec):
            continue
        lint, grade = run("quest_speclint.py", spec, a.repo), run("quest_grade.py", spec, a.repo)
        got = {"key": key, "lint_pass": str(lint["pass"]).lower(), "lint_errors": errs(lint),
               "grade_pass": str(grade["pass"]).lower(), "grade_min": str(grade.get("score") or 0),
               "grade_errors": errs(grade), "note": expected.get(key, {}).get("note", "")}
        e = expected.get(key)
        diffs = []
        if e:
            for c in ("lint_pass", "lint_errors", "grade_pass", "grade_errors"):
                if e.get(c, "") != got[c]:
                    diffs.append(f"{c}: expected {e.get(c, '')!r}, got {got[c]!r}")
            if int(got["grade_min"]) < int(e.get("grade_min") or 0):
                diffs.append(f"grade dropped below {e['grade_min']}: {got['grade_min']}")
        else:
            diffs.append("not in expected.tsv")
        ok &= not diffs
        rows.append(got)
        print(json.dumps({"tool": "golden", "quest": key, "pass": not diffs, "score": grade.get("score"),
                          "findings": [{"severity": "error", "rule": "golden_diff", "where": key, "msg": d} for d in diffs]}))
    if a.update:
        with open(exp_path, "w", encoding="utf-8", newline="\n") as fh:
            fh.write("# " + "\t".join(COLS) + "\n")
            for r in rows:
                fh.write("\t".join(r[c] for c in COLS) + "\n")
    print(json.dumps({"tool": "golden", "quest": "*", "pass": ok or a.update, "score": None, "findings": [],
                      "quests": len(rows)}))
    sys.exit(0 if ok or a.update else 1)


if __name__ == "__main__":
    main()
