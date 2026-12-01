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


def quest_runtime_spawns():
    out = {}
    for f in glob.glob(QUEST_SRC, recursive=True):
        text = open(f, encoding="utf-8").read()
        for m in re.finditer(r"Npc\(\s*npcTypes\[\s*\w+\.(\w+)\s*\]", text):
            out.setdefault(m.group(1), set()).add(f.replace("\\", "/"))
    return out


def main():
    ws = world_spawned()
    # Resolve Refs.x -> sym across all quest sources (refs objects live in other files).
    refs = {}
    for f in glob.glob(QUEST_SRC, recursive=True):
        refs.update(re.findall(r"val (\w+)\s*=\s*find\(\"([a-z0-9_]+)\"\)", open(f, encoding="utf-8").read()))
    errors = []
    for name in runtime_listed():
        if name in ws and name not in ALLOW:
            errors.append(f"{name}: in {RUNTIME_LIST} but world-spawned in {ws[name]}")
    for field, files in quest_runtime_spawns().items():
        sym = refs.get(field)
        if sym and sym in ws and sym not in ALLOW:
            errors.append(
                f"{sym}: spawned at runtime by {sorted(files)[0]} but also world-spawned in {ws[sym]}"
                f" (drop the world spawn + list it in {RUNTIME_LIST}, or ALLOW it with a reason)"
            )
    for e in errors:
        print("ERROR runtime_npc_spawns:", e)
    print(f"runtime_npc_spawns: {len(errors)} error(s)")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
