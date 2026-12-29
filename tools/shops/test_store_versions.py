"""Regression check: a store takes only the owner versions that name it (rsmod-backlog#1641).

The Wiki "Baker" page owns two stores: shop1/shop2 = Ardougne Baker's Stall. (ids 8725, 8724),
shop3 = Kourend Castle Baker's Stall. (id 3208, map 1640,3684). wiki_shops_to_tsv.py used every
id of the page for each store, so the Ardougne store took the spawned Kourend baker (3208).

The generator runs on import, so this pulls its helper functions out with ast and runs them on the
Baker page's real fields. Run: python tools/shops/test_store_versions.py (repo root).
"""
import ast
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
GEN = os.path.join(ROOT, "tools", "shops", "wiki_shops_to_tsv.py")
WANT = ("norm", "owner_ids", "store_versions", "store_owner_ids", "owner_coords")

BAKER = """{{Infobox NPC
|version1 = Ardougne Market (east)
|version2 = Ardougne Market (west)
|version3 = Kourend
|shop1 = [[Ardougne Baker's Stall.]]
|shop2 = [[Ardougne Baker's Stall.]]
|shop3 = [[Kourend Castle Baker's Stall.]]
|map1 = {{Map|name=Baker|x=2669|y=3310|plane=0|r=3|mtype=square|group=1}}
|map2 = {{Map|name=Baker|x=2654|y=3311|plane=0|r=3|mtype=square|group=2}}
|map3 = {{Map|name=Baker|x=1640|y=3684|plane=0|r=3|mtype=square|group=3}}
|id1 = 8725
|id2 = 8724
|id3 = 3208
}}"""
PLAIN = """{{Infobox NPC
|shop = [[Some Store.]]
|map = {{Map|x=3200|y=3200|plane=0}}
|id = 100, 101
}}"""

tree = ast.parse(open(GEN, encoding="utf-8").read())
funcs = [n for n in tree.body if isinstance(n, ast.FunctionDef) and n.name in WANT]
scope = {"re": re, "owner_pages": {"Baker": BAKER, "Plain": PLAIN}, "npc_page_ids": {}}
exec(compile(ast.Module(body=funcs, type_ignores=[]), GEN, "exec"), scope)

problems = []
missing = set(WANT) - {f.name for f in funcs}
if missing:
    problems.append(f"missing functions {sorted(missing)}")
else:
    def check(label, got, want):
        if got != want:
            problems.append(f"{label}: got {got!r}, want {want!r}")

    ids, coords = scope["store_owner_ids"], scope["owner_coords"]
    check("Kourend ids", ids("Baker", "Kourend Castle Baker's Stall."), [3208])
    check("Ardougne ids", ids("Baker", "Ardougne Baker's Stall."), [8725, 8724])
    check("unnamed store: every id", ids("Baker", "Other Store."), [8725, 8724, 3208])
    check("page without shopN: every id", ids("Plain", "Some Store."), [100, 101])
    x, z = 1640, 3684
    check("Kourend coords", coords("Baker", "Kourend Castle Baker's Stall."),
          f"0_{x >> 6}_{z >> 6}_{x & 63}_{z & 63}")
    x, z = 2669, 3310
    check("Ardougne coords (first version)", coords("Baker", "Ardougne Baker's Stall."),
          f"0_{x >> 6}_{z >> 6}_{x & 63}_{z & 63}")
    check("no title: first map", coords("Baker"), f"0_{x >> 6}_{z >> 6}_{x & 63}_{z & 63}")

# The store loop must use them (review of 77bcf8fac: undoing the call kept the helper test green).
calls = [n for n in ast.walk(tree) if isinstance(n, ast.Call) and isinstance(n.func, ast.Name)]
loop_calls = {(c.func.id, tuple(a.id for a in c.args if isinstance(a, ast.Name))) for c in calls}
if ("store_owner_ids", ("page", "title")) not in loop_calls:
    problems.append("the store loop doesn't call store_owner_ids(page, title)")
if ("owner_coords", ("page", "title")) not in loop_calls:
    problems.append("the store loop doesn't call owner_coords(page, title)")

print(f"store versions: {'ok' if not problems else 'FAIL'}")
for p in problems:
    print("  " + p)
sys.exit(0 if not problems else 1)
