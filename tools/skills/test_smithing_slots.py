"""Regression check: every anvil slot the client's smithing_setup shows has a server product.

Ryan, 2026-11-28: steel "Chain" (smithing:other_5) did nothing; keel parts (other_4) were unbound.
Compares the rev 243 clientscript [proc,smithing_setup] (osrs-dumps) with the Metal tables in
Smithing.kt, per bar, by component name -> obj name. Lovakite (Shayzien armour) is not built yet
and is reported as a skip.

Run: python tools/skills/test_smithing_slots.py [path to [proc,smithing_setup].cs2]
(default ~/code/wiki-cache/osrs-dumps/[proc,smithing_setup].cs2).
"""
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
CS2 = sys.argv[1] if len(sys.argv) > 1 else os.path.expanduser("~/code/wiki-cache/osrs-dumps/[proc,smithing_setup].cs2")
SK = os.path.join(ROOT, "content", "skills", "smithing", "src", "main", "kotlin", "org", "rsmod", "content", "skills", "smithing")
if not os.path.exists(CS2):
    print(f"smithing slots: SKIP (no {CS2})")
    sys.exit(0)

client = {}  # bar -> {component: obj}
bar = None
for line in open(CS2, encoding="utf-8"):
    m = re.match(r"\s*case (\w+)_bar\s*:", line)
    if m:
        bar = m.group(1)
        continue
    m = re.search(r"~smithing_item\(smithing:(\w+), \"[^\"]*\", (\w+),", line)
    if m and bar and m.group(2) != "null":
        client.setdefault(bar, {})[m.group(1)] = m.group(2)

refs = open(os.path.join(SK, "configs", "AnvilProducts.kt"), encoding="utf-8").read()
slot_name = dict(re.findall(r'val (\w+) = find\("smithing:(\w+)"\)', refs))
obj_name = dict(re.findall(r'val (\w+) = find\("(\w+)"\)', refs))
script = open(os.path.join(SK, "scripts", "Smithing.kt"), encoding="utf-8").read()
server = {}
for block in re.split(r"\n\s{8}[A-Z][a-z]+\(\n", script)[1:]:
    m = re.match(r'\s*"(\w+)"', block)
    if not m:
        continue
    pairs = re.findall(r"AnvilSlots\.(\w+) to AnvilObjs\.(\w+)", block.split("),\n")[0] + block)
    server[m.group(1)] = {slot_name[s]: obj_name[o] for s, o in pairs}

alias = {"adamantite": "adamant", "runite": "rune"}
failed = 0
for cbar, slots in client.items():
    sbar = alias.get(cbar, cbar)
    if sbar == "lovakite":
        print("SKIP lovakite (Shayzien armour not built)")
        continue
    have = server.get(sbar, {})
    for comp, obj in slots.items():
        if have.get(comp) != obj:
            failed += 1
            print(f"FAIL {cbar} smithing:{comp} shows {obj}, server has {have.get(comp)}")
print(f"smithing slots: {'ok' if not failed else str(failed) + ' missing'}")
sys.exit(1 if failed else 0)
