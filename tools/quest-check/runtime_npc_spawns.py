#!/usr/bin/env python3
"""Runtime-only quest npcs must not also stand in the world from the start.

Ryan 2026-11-30: Merlin's Crystal's beggar and Morgan Le Faye were world spawns (wiki infobox
import), so they stood there before the quest summoned them; the beggar's door then misfired.

Rules (exit 1 on any hit):
  1. An npc listed in tools/wiki-spawns/runtime_spawned_npcs.txt has no world spawn.
  2. An npc that quest code spawns at runtime (`Npc(npcTypes[Refs.x], ...)`) has no world spawn.
ALLOW holds npcs that are genuinely both (a permanent copy elsewhere), each with its reason.
"""
import glob
import re
import sys

WORLD_SPAWNS = "content/areas/misc/world-spawns/src/main/resources/**/*.toml"
RUNTIME_LIST = "tools/wiki-spawns/runtime_spawned_npcs.txt"
QUEST_SRC = "content/quests/src/main/kotlin/**/*.kt"

ALLOW = {
    "ghast_vis": "Mort Myre ghasts are hidden world multinpcs; the list entry is for their reveal",
    "falador_gardener": "Falador park's gardener is permanent; Pirate's Treasure adds an angry copy at the dig",
    "pilot_digsite": "Captain Errdo's Digsite glider post is permanent; The Grand Tree adds a crash-site copy",
    "garden_trolley": "KNOWN BUG, rsmod-backlog #1266: the world spawn must go; remove this line with it",
}


def world_spawned():
    out = {}
    for f in glob.glob(WORLD_SPAWNS, recursive=True):
        text = open(f, encoding="utf-8").read()
        for name in re.findall(r"^npc = '([^']+)'", text, re.M):
            out.setdefault(name, f.replace("\\", "/"))
    return out


def runtime_listed():
    names = []
    for line in open(RUNTIME_LIST, encoding="utf-8"):
        line = line.split("#", 1)[0].strip()
        if line:
            names.append(line)
    return names


def refs_by_object():
    """{(object, field): {sym}} and {field: {sym}} from `object Refs { val x = find("sym") }`. Keyed by the object:
    four quests have a `queen`, and by field alone the file the disk listed last won (2026-12-18, red at random)."""
    exact, loose = {}, {}
    for f in sorted(glob.glob(QUEST_SRC, recursive=True)):
        obj = None
        for m in re.finditer(r"\bobject (\w+)|val (\w+)\s*=\s*find\(\"([a-z0-9_]+)\"\)", open(f, encoding="utf-8").read()):
            if m.group(1):
                obj = m.group(1)
            else:
                exact.setdefault((obj, m.group(2)), set()).add(m.group(3))
                loose.setdefault(m.group(2), set()).add(m.group(3))
    return exact, loose


def quest_runtime_spawns():
    """{(object, field): files}"""
    out = {}
    for f in glob.glob(QUEST_SRC, recursive=True):
        text = open(f, encoding="utf-8").read()
        for m in re.finditer(r"Npc\(\s*npcTypes\[\s*(\w+)\.(\w+)\s*\]", text):
            out.setdefault(m.groups(), set()).add(f.replace("\\", "/"))
    return out


def main():
    ws = world_spawned()
    exact, loose = refs_by_object()
    errors = []
    for name in runtime_listed():
        if name in ws and name not in ALLOW:
            errors.append(f"{name}: in {RUNTIME_LIST} but world-spawned in {ws[name]}")
    for (obj, field), files in sorted(quest_runtime_spawns().items()):
        # An object this reader cannot place: any npc of that field name counts, the same way on every run.
        for sym in sorted(exact.get((obj, field)) or loose.get(field, ())):
            if sym in ws and sym not in ALLOW:
                errors.append(
                    f"{sym}: spawned at runtime by {sorted(files)[0]} ({obj}.{field}) but also world-spawned in {ws[sym]}"
                    f" (drop the world spawn + list it in {RUNTIME_LIST}, or ALLOW it with a reason)"
                )
    for e in errors:
        print("ERROR runtime_npc_spawns:", e)
    print(f"runtime_npc_spawns: {len(errors)} error(s)")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
