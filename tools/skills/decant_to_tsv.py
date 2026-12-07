"""Cache potion dose families -> content/skills/herblore decant.tsv (Bob Barter / Zahur decanting).

Args: dump.obj out.tsv

Wiki "Bob Barter (herbs)" (Decanting service): he combines any potions into 1-4 dose vials, and
also decants Guthix rests, barbarian potions (mixes), olive oil, sacred oil and the moth mixes.

A family is every tradeable (stockmarket) obj named "<Name>(n)" with n in 1..4 in the cache's potion
category (category_69, inventory op "Drink"), plus the Wiki's extras by name. Guthix rest is held
in a cup, everything else in a vial.

Output (tab separated): family <name> <container> <dose1|-> <dose2|-> <dose3|-> <dose4|->
"""
import re
import sys

POTION_CATEGORY = "category_69"
EXTRAS = {"Guthix rest", "Olive oil", "Sacred oil"}
CUPS = {"Guthix rest"}

blocks, cur = [], None
for line in open(sys.argv[1], encoding="utf-8"):
    line = line.rstrip("\n")
    if line.startswith("["):
        cur = {"id": line[1:-1]}
        blocks.append(cur)
    elif cur is not None and "=" in line:
        k, v = line.split("=", 1)
        if k != "param":
            cur.setdefault(k, v)

families = {}
for b in blocks:
    m = re.match(r"^(.*)\(([1-4])\)$", b.get("name", ""))
    if not m or "certtemplate" in b or "placeholdertemplate" in b:
        continue
    name = m.group(1).strip()
    potion = b.get("category") == POTION_CATEGORY and b.get("iop1") == "Drink" and b.get("stockmarket") == "yes"
    if not potion and name not in EXTRAS:
        continue
    families.setdefault(name, {})[int(m.group(2))] = b["id"]

with open(sys.argv[2], "w", encoding="utf-8", newline="\n") as w:
    w.write("# Generated from the cache obj dump by tools/skills/decant_to_tsv.py - do not edit.\n")
    w.write("# family <name> <container> <dose1> <dose2> <dose3> <dose4> (- = no such dose)\n")
    for name in sorted(families):
        doses = families[name]
        if len(doses) < 2 or 1 not in doses:
            continue
        container = "cup_empty" if name in CUPS else "vial_empty"
        cols = [doses.get(n, "-") for n in range(1, 5)]
        w.write("\t".join(["family", name, container] + cols) + "\n")
print(len(families), "families")
