#!/usr/bin/env python3
"""SpecPlayer play-all report (REPORT-ONLY, manager 2026-12-09). SpecPlayAllTest prints SPECPLAYER-ALL
lines (one SPECPLAYER summary per spec'd quest, GAP rows, HINT rows, FLOOR OK / FLOOR REGRESSION).
This reads them from the shards' JUnit XML and writes .data/integ/specplayer.tsv (quest, edges,
walked, reached, verdict, gaps by kind), a markdown table to $GITHUB_STEP_SUMMARY, and prints
SPECPLAYER-REPORT quests=<n> full=<n> walked=<sum>/<sum> floor=OK|REGRESSION. Always exits 0: not part
of FINAL or the ship gate until Ryan decides.
Usage: python3 -I tools/ci/specplayer_report.py [results root, default .]
"""
import html
import os
import re
import sys
from collections import Counter, OrderedDict

LINE_RX = re.compile(r"SPECPLAYER-ALL ([^\n<]*)")
SUM_RX = re.compile(r"^SPECPLAYER (\S+) .*?edges=(\d+) walked=(\d+) reached=(\S+) .*?verdict=(\S+)")


def collect(root):
    lines = []
    for dp, dns, fns in os.walk(root):
        dns[:] = [d for d in dns if d not in (".git", ".gradle")]
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml") and "SpecPlayAllTest" in fn:
                # Match on the raw XML ('<' only starts a tag there), then unescape each line.
                text = open(os.path.join(dp, fn), encoding="utf-8", errors="replace").read()
                lines += [html.unescape(m.group(1)).rstrip() for m in LINE_RX.finditer(text)]
    return list(OrderedDict.fromkeys(lines))


def parse(lines):
    quests, gaps, hints, floor = OrderedDict(), {}, [], []
    for ln in lines:
        m = SUM_RX.match(ln)
        if m:
            k, edges, walked, reached, verdict = m.groups()
            quests[k] = {"edges": int(edges), "walked": int(walked), "reached": reached, "verdict": verdict}
        elif ln.startswith("GAP\t"):
            parts = ln.split("\t")
            if len(parts) >= 3:
                gaps.setdefault(parts[1], Counter())[parts[2]] += 1
        elif ln.startswith("HINT\t"):
            hints.append(ln[5:])
        elif ln.startswith("FLOOR\t"):
            floor.append(ln[6:])
    return quests, gaps, hints, floor


def main(argv):
    root = argv[0] if argv else "."
    quests, gaps, hints, floor = parse(collect(root))
    rows = [("quest", "edges", "walked", "reached", "verdict", "gaps")]
    for k, q in quests.items():
        g = ", ".join(f"{kind} {n}" for kind, n in sorted(gaps.get(k, {}).items())) or "-"
        rows.append((k, str(q["edges"]), str(q["walked"]), q["reached"], q["verdict"], g))
    out = os.path.join(".data", "integ", "specplayer.tsv")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w", encoding="utf-8", newline="\n") as fh:
        fh.write("\n".join("\t".join(r) for r in rows) + "\n")
    state = "REGRESSION" if any(f.startswith("REGRESSION") for f in floor) else ("OK" if floor else "MISSING")
    full = sum(1 for q in quests.values() if q["verdict"] == "FULL")
    walked = sum(q["walked"] for q in quests.values())
    edges = sum(q["edges"] for q in quests.values())
    print(f"SPECPLAYER-REPORT quests={len(quests)} full={full} walked={walked}/{edges} floor={state}")
    for f in floor:
        if f.startswith("REGRESSION"):
            print("SPECPLAYER-REPORT " + f)
    step = os.environ.get("GITHUB_STEP_SUMMARY")
    if step:
        with open(step, "a", encoding="utf-8") as fh:
            fh.write(f"\n### SpecPlayer play-all (report-only)\nquests {len(quests)}, FULL {full}, edges walked {walked}/{edges}, floor {state}\n\n")
            fh.write("| " + " | ".join(rows[0]) + " |\n|" + "---|" * len(rows[0]) + "\n")
            for r in rows[1:]:
                fh.write("| " + " | ".join(r) + " |\n")
            for h in hints:
                fh.write(f"- hint: {h}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
