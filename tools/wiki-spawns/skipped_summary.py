"""Summarise the importer's skipped logs by reason (and the instance mapIDs, the biggest group).

Usage: python tools/wiki-spawns/skipped_summary.py [skipped.tsv ...]
Defaults to the two npc_spawns_*skipped.tsv beside this script. Read-only.
"""
import sys
from collections import Counter, defaultdict
from pathlib import Path

here = Path(__file__).parent
files = [Path(a) for a in sys.argv[1:]] or [here / "npc_spawns_skipped.tsv", here / "npc_spawns_members_skipped.tsv"]
by_reason = Counter()
pages = defaultdict(set)
map_ids = Counter()
for f in files:
    for line in f.read_text(encoding="utf-8").splitlines()[1:]:
        p = line.split("\t")
        if len(p) < 3 or not p[0]:
            continue
        by_reason[p[2]] += 1
        pages[p[2]].add(p[0])
        if p[2] == "instance mapID" and len(p) > 3:
            map_ids[p[3]] += 1
print("reason\trows\tpages")
for r, n in by_reason.most_common():
    print(f"{r}\t{n}\t{len(pages[r])}")
print("\ninstance mapID\trows")
for m, n in map_ids.most_common(15):
    print(f"{m}\t{n}")
