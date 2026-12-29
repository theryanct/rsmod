#!/usr/bin/env python3
"""Every npc a script binds a click to must stand somewhere (a world/area spawn or a runtime spawn).

Ryan 2026-12-07: Lanthus (Castle Wars rewards, TeamRewardsScript's rewards.tsv) had a Trade shop
but no spawn, so nobody could reach it.

Bound: `onOpNpcN(Refs.x)`, `QuestTalk` `default/register(npcTypes, Refs.x, ...)`, and the npc column
of team-rewards' rewards.tsv. Refs are resolved through `NpcReferences` objects (`val x = find("y")`).
Standing: any `npc = '...'` in a content resources .toml, an npc listed in
tools/wiki-spawns/runtime_spawned_npcs.txt, or a Refs.x that code spawns (`Npc(npcTypes[Refs.x]`,
`spawns.spawn(..., Refs.x, ...)`, `.spawn(Refs.x`), and a multinpc child forwarded from a standing base (`forwardBase`).

Exit 1 on a bound npc with neither that is not in the baseline
(tools/quest-check/bound_npc_spawns_baseline.txt: the misses when this check landed, to work down).
`--write-baseline` rewrites it.
"""
import glob
import re
import sys

KT = "content/**/src/main/kotlin/**/*.kt"
TOMLS = "content/**/src/main/resources/**/*.toml"
REWARDS = "content/minigames/team-rewards/src/main/resources/org/rsmod/content/minigames/teamrewards/rewards.tsv"
RUNTIME_LIST = "tools/wiki-spawns/runtime_spawned_npcs.txt"
BASELINE = "tools/quest-check/bound_npc_spawns_baseline.txt"
FAMILIES = "tools/quest-check/npc_multinpc_families.tsv"

REF_OBJ = re.compile(r"object\s+(\w+)\s*:\s*NpcReferences\(\)\s*\{(.*?)^\}", re.S | re.M)
REF_VAL = re.compile(r"val\s+(\w+)\s*=\s*find\(\"([^\"]+)\"")
BIND = [
    re.compile(r"onOpNpc\d\(\s*(\w+)\.(\w+)"),
    re.compile(r"\b(?:default|register)\(\s*npcTypes,\s*(\w+)\.(\w+)"),
]
FORWARD = re.compile(r"forwardBase\(\s*npcTypes,\s*(\w+)\.(\w+),\s*(\w+)\.(\w+)")
SPAWN = [
    re.compile(r"Npc\(\s*npcTypes\[\s*(\w+)\.(\w+)"),
    re.compile(r"\.spawn\([^)]*?\b(\w+)\.(\w+)\s*,"),
]


def main() -> int:
    sources = {f.replace("\\", "/"): open(f, encoding="utf-8").read() for f in glob.glob(KT, recursive=True)}
    refs = {}
    for text in sources.values():
        for obj, body in REF_OBJ.findall(text):
            for prop, name in REF_VAL.findall(body):
                refs[(obj, prop)] = name

    bound = {}
    for path, text in sources.items():
        for pat in BIND:
            for obj, prop in pat.findall(text):
                name = refs.get((obj, prop))
                if name:
                    bound.setdefault(name, path)
    for line in open(REWARDS, encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) > 2 and p[0] == "shop":
            bound.setdefault(p[2], REWARDS)

    standing = set()
    for f in glob.glob(TOMLS, recursive=True):
        standing.update(re.findall(r"^npc\s*=\s*'([^']+)'", open(f, encoding="utf-8").read(), re.M))
    for line in open(RUNTIME_LIST, encoding="utf-8"):
        line = line.split("#", 1)[0].strip()
        if line:
            standing.add(line)
    for text in sources.values():
        for pat in SPAWN:
            for obj, prop in pat.findall(text):
                if (obj, prop) in refs:
                    standing.add(refs[(obj, prop)])

    # A multinpc child stands wherever its base does (npc_multinpc_families.tsv "multi" rows).
    for line in open(FAMILIES, encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) > 2 and p[0] == "multi" and p[1] in standing:
            standing.update(p[2].split(","))
    # QuestTalk.forwardBase(npcTypes, Refs.base, Refs.shown): the shown multinpc child stands
    # wherever its spawned base does.
    for text in sources.values():
        for bo, bp, co, cp in FORWARD.findall(text):
            base, child = refs.get((bo, bp)), refs.get((co, cp))
            if base in standing and child:
                standing.add(child)

    missing = sorted(n for n in bound if n not in standing)
    if "--write-baseline" in sys.argv:
        with open(BASELINE, "w", encoding="utf-8", newline="\n") as out:
            out.write("# Bound npcs with no spawn when bound_npc_spawns.py landed (2026-12-07): work these down.\n")
            for n in missing:
                out.write(f"{n}\t{bound[n]}\n")
        print(f"bound_npc_spawns: baseline written, {len(missing)} entries")
        return 0
    try:
        base = {l.split("\t")[0] for l in open(BASELINE, encoding="utf-8") if l.strip() and not l.startswith("#")}
    except FileNotFoundError:
        base = set()
    new = [n for n in missing if n not in base]
    fixed = sorted(base - set(missing))
    print(f"bound_npc_spawns: {len(bound)} bound npcs, {len(missing)} without a spawn ({len(base)} baselined)")
    if fixed:  # fails (#1098): a listed row the scan no longer finds would hide that npc losing its spawn again
        print("  now spawned (drop from the baseline): " + ", ".join(fixed))
    for n in new:
        print(f"  NO SPAWN: {n} (bound in {bound[n]})")
    return 1 if new or fixed else 0


if __name__ == "__main__":
    sys.exit(main())
