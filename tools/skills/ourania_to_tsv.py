"""Ourania Altar rune table from the OSRS Wiki -> content/skills/runecraft ourania.tsv.

Usage: python -I tools/skills/ourania_to_tsv.py <Module_Ourania_Altar_Table.wiki> [out.tsv]

Reads the Wiki's "Module:Ourania Altar Table": `rune_exp` (base xp per rune) and `thresholds` (per
Runecraft level band, the cumulative roll out of 10000 below which each rune is given, rarest
first: the Wiki's "for a player with level 20, values 0-7 would give a soul rune, 8-22 a blood
rune ..."). One row per band and rune:
  <band_min> <band_max> <rune> <threshold> <base_xp>
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
src = open(sys.argv[1], encoding="utf-8").read()
out = sys.argv[2] if len(sys.argv) > 2 else os.path.join(
    ROOT, "content", "skills", "runecraft", "src", "main", "resources", "org", "rsmod", "content",
    "skills", "runecraft", "ourania.tsv")


def block(name):
    m = re.search(r"local " + name + r"\s*=\s*\{", src)
    assert m, name
    depth, i = 1, m.end()
    while depth:
        depth += {"{": 1, "}": -1}.get(src[i], 0)
        i += 1
    return src[m.end():i - 1]


xp = {k: float(v) for k, v in re.findall(r"(\w+)\s*=\s*([0-9.]+)", block("rune_exp"))}
rows = []
for band, body in re.findall(r'\["([0-9+-]+)"\]\s*=\s*\{([^}]*)\}', block("thresholds")):
    if band.endswith("+"):  # "99+"
        lo = hi = band[:-1]
    else:
        lo, _, hi = band.partition("-")
    pairs = re.findall(r"(\w+)\s*=\s*([0-9]+)", body)
    assert pairs and int(pairs[-1][1]) == 10000, band
    for rune, threshold in pairs:
        rows.append((int(lo), int(hi), rune.lower(), int(threshold), xp[rune]))
rows.sort(key=lambda r: (r[0], r[3]))
bands = sorted({(r[0], r[1]) for r in rows})
assert bands[0][0] == 1 and bands[-1][1] == 99, bands

with open(out, "w", encoding="utf-8", newline="\n") as f:
    f.write("# Generated from the OSRS Wiki's Module:Ourania Altar Table by tools/skills/ourania_to_tsv.py - do not edit.\n")
    f.write("# band_min\tband_max\trune\tthreshold (roll 0-9999 below it)\tbase_xp\n")
    for r in rows:
        f.write("%d\t%d\t%s\t%d\t%s\n" % (r[0], r[1], r[2], r[3], ("%g" % r[4])))
print("ourania.tsv: %d rows, %d bands" % (len(rows), len(bands)))
