"""Motherlode Mine map scan -> content/skills/mining motherlode.tsv.

Args: cache_dir xteas.json loc.sym out.tsv

The map only places depleted ore veins (the server makes them minable), the struts and the water
wheels; this lists their tiles so the script can set them up without hand-typed coordinates.

Levels are the in-game ones: as in the client (and GameMapDecoder), a loc whose LEVEL-1 tile has
the LINK_BELOW ("bridge") flag sits one level lower. The mine's struts and upper veins are stored
on plane 1 over bridged tiles, so they are on level 0 in game.

Output (tab separated):
  vein   <depleted loc> <x> <z> <level> <upper: 1 = the upper level (stored on plane 1), else 0>
  strut  <loc> <x> <z> <level>
  wheel  <loc> <x> <z> <level>
"""
import os, sys

here = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(here, "..", "agility"))
sys.path.insert(0, os.path.join(here, "..", "npc-anims"))
from maplocs import locs_in_square, load_keys
from jagcache import Cache

cache_dir, keys_path, loc_sym, out_path = sys.argv[1:5]
cache = Cache(cache_dir)
keys = load_keys(keys_path)
names = {int(l.split("\t")[0]): l.strip().split("\t")[1] for l in open(loc_sym, encoding="utf-8") if "\t" in l}

LINK_BELOW = 2


def terrain_flags(mx, mz):
    """Per-tile simple flags ((level << 12) | (x << 6) | z), as MapTileDecoder: 2 = link below."""
    entry = keys.get(f"m{mx}_{mz}")
    raw = cache.raw(5, entry[0]) if entry else None
    flags = bytearray(4 * 64 * 64)
    if raw is None:
        return flags
    b = Cache.decompress(raw)
    p, n = 0, len(b)
    for lv in range(4):
        for x in range(64):
            for z in range(64):
                f = 0
                while p < n:
                    op = (b[p] << 8) | b[p + 1]
                    p += 2
                    if op == 0:
                        break
                    if op == 1:
                        p += 1
                        break
                    if op <= 49:
                        p += 2
                    elif op <= 81:
                        f |= (op - 49) & 7
                flags[(lv << 12) | (x << 6) | z] = f
    return flags


rows = []
for mx in range(57, 60):
    for mz in range(87, 90):
        tiles = terrain_flags(mx, mz)
        for lid, x, z, plane, shape, rot in locs_in_square(cache, keys, mx, mz):
            stored = plane
            if tiles[(1 << 12) | ((x & 63) << 6) | (z & 63)] & LINK_BELOW:
                plane -= 1
            n = names.get(lid, "")
            if n.startswith("motherlode_depleted_"):
                rows.append(("vein", n, x, z, plane, 1 if stored == 1 else 0))
            elif n.startswith("motherlode_wheel_strut_"):
                rows.append(("strut", n, x, z, plane))
            elif n.startswith("motherlode_wheel_") :
                rows.append(("wheel", n, x, z, plane))

rows.sort()
with open(out_path, "w", encoding="utf-8", newline="\n") as w:
    w.write("# Generated from the cache map by tools/mining/motherlode_scan.py - do not edit.\n")
    for r in rows:
        w.write("\t".join(map(str, r)) + "\n")
print({k: sum(r[0] == k for r in rows) for k in ("vein", "strut", "wheel")})
