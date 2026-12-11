#!/usr/bin/env python3
"""Stage-visibility gate (trust pyramid #1, 2026-12-10). PlaythroughRunner.stageVisibility logs
`STAGE-INVISIBLE <quest> <value> <x,z,level> <QH text>` when the quest reaches a value whose Quest
Helper NpcStep has no npc a client shows (resolved form, models + an op) near its point. This collects
from the merged JUnit XML and fails on any (quest, value, tile) not in
tools/quest-check/stage_invisible_baseline.tsv. Baseline rows that no longer occur are listed (not a
failure: a test that did not run would otherwise fail the gate; integ_evidence covers that).
Usage: python3 -I tools/ci/stage_invisible.py [results root, default .]
"""
import html
import os
import re
import sys

BASELINE = os.path.join("tools", "quest-check", "stage_invisible_baseline.tsv")
RX = re.compile(r"STAGE-INVISIBLE\t([^\t\n<]*)\t([^\t\n<]*)\t([^\t\n<]*)")


def main(argv):
    root = argv[0] if argv else "."
    seen, judged, spawned = set(), {}, 0
    for dp, dns, fns in os.walk(root):
        dns[:] = [d for d in dns if d not in (".git", ".gradle")]
        for fn in fns:
            if fn.startswith("TEST-") and fn.endswith(".xml"):
                text = html.unescape(open(os.path.join(dp, fn), encoding="utf-8", errors="replace").read())
                seen.update(RX.findall(text))
                spawned += text.count("STAGE-SPAWN\t")
                for q, n in re.findall(r"STAGE-JUDGED\t([^\t\n<]*)\t(\d+)", text):
                    judged[q] = max(judged.get(q, 0), int(n))
    base = set()
    if os.path.exists(BASELINE):
        for line in open(BASELINE, encoding="utf-8"):
            p = line.rstrip("\n").split("\t")
            if len(p) >= 3 and not line.startswith("#"):
                base.add(tuple(p[:3]))
    new = sorted(seen - base)
    gone = sorted(base - seen)
    print(f"STAGE-INVISIBLE seen={len(seen)} baseline={len(base)} new={len(new)} not_seen={len(gone)} "
          f"via_world_spawn={spawned} quests_with_qh={len(judged)} quests_judged={sum(1 for n in judged.values() if n)} points_judged={sum(judged.values())}")
    for q, n, o in new:
        print(f"::error::STAGE-INVISIBLE new: {q} at value {n}: nothing a player can see or click near {o} (Quest Helper's npc step)")
    for q, n, o in gone:
        print(f"  baseline row not seen (fixed? remove it): {q}\t{n}\t{o}")
    return 1 if new else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
