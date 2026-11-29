"""Regression check: tanners' Trade opens tanning (Ryan, 2026-11-28: Ellis op3 did nothing).

Every npc whose cache op3 is Trade/Tan-hides and whose name is a tanner must be in TanningNpcs,
and all 8 interface slots must be bound. Run: python tools/skills/test_tanners.py (repo root).
"""
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
src = open(os.path.join(ROOT, "content", "skills", "crafting", "src", "main", "kotlin", "org", "rsmod",
                        "content", "skills", "crafting", "Tanning.kt"), encoding="utf-8").read()
want = {"ellis_tanner", "tanner", "werewolftanner", "hosdun_eodan", "auburn_tanner"}
have = set(re.findall(r'find\("([a-z_]+)"\)', src.split("object TanningNpcs")[1].split("object ")[0]))
slots = len(re.findall(r"Slot\(o\.", src))
missing = want - have
ok = not missing and slots == 8 and "('a'..'h')" in src
print(f"tanners: {'ok' if ok else 'FAIL missing=' + str(sorted(missing)) + ' slots=' + str(slots)}")
sys.exit(0 if ok else 1)
