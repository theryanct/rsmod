"""Weapon poison table from the cache -> content/generic/generic-poison weapon_poison.tsv.

Usage: python -I tools/skills/weapon_poison_to_tsv.py <dump.obj> [obj.sym] [out.tsv]
  dump.obj  rev-243 config dump (osrs-dumps), for each item's `stackable`
  obj.sym   .data/symbols/obj.sym (default)

Every item X whose poisoned forms X_p, X_p+ and X_p++ all exist (OSRS Wiki "Weapon poison": it "can
be applied to all metal" daggers, spears, darts, arrows, bolts, knives, javelins ...) becomes one row:
  <base> <p> <p+> <p++> <kind>
kind is `ammo` for a stackable base (5 per vial, Wiki) and `melee` otherwise (one per vial).
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
dump = sys.argv[1]
sym_path = sys.argv[2] if len(sys.argv) > 2 else os.path.join(ROOT, ".data", "symbols", "obj.sym")
out = sys.argv[3] if len(sys.argv) > 3 else os.path.join(
    ROOT, "content", "generic", "generic-poison", "src", "main", "resources", "org", "rsmod", "content",
    "generic", "poison", "weapon_poison.tsv")

names = set()
for line in open(sym_path, encoding="utf-8"):
    parts = line.rstrip("\n").split("\t")
    if len(parts) == 2:
        names.add(parts[1])

stackable = set()
current = None
for line in open(dump, encoding="utf-8", errors="replace"):
    m = re.match(r"^\[(.+)\]$", line.strip())
    if m:
        current = m.group(1)
        continue
    if current and line.strip() == "stackable=yes":
        stackable.add(current)

rows = []
for base in sorted(names):
    if base.startswith(("cert_", "placeholder_")) or base.endswith(("_p", "_p+", "_p++")):
        continue
    p, pp, ppp = base + "_p", base + "_p+", base + "_p++"
    if p in names and pp in names and ppp in names:
        rows.append((base, p, pp, ppp, "ammo" if base in stackable else "melee"))

with open(out, "w", encoding="utf-8", newline="\n") as f:
    f.write("# Generated from the rev-243 cache by tools/skills/weapon_poison_to_tsv.py - do not edit.\n")
    f.write("# base\tp\tp+\tp++\tkind (ammo: 5 per vial, melee: 1 per vial; Wiki \"Weapon poison\")\n")
    for row in rows:
        f.write("\t".join(row) + "\n")
print("weapon_poison.tsv: %d rows (%d ammo)" % (len(rows), sum(1 for r in rows if r[4] == "ammo")))
