"""CI guard: every POH room template zone (poh_rooms.tsv) and the void zone point at map data that
exists in the cache, with the room's expected locs.

The house is built by copying these template zones; a zone in a map square the cache lacks gives
the client nothing to draw (Ryan's black house, 2026-12-06: the rev 243 map moved the template
block 168 zones north). A cache bump that moves it again fails here instead of in game.

Checks, per room row: the map square exists (terrain + locs), and at least MIN_MATCH of the room's
level-0 locs from tools/construction/poh_template_scan.json (name, local x, local z) are in that
zone. The void zone (PohTemplates.void) only needs its map square.

Usage: python3 -I tools/construction/poh_template_check.py [cache_dir]
"""
import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "tools", "npc-anims"))
from jagcache import Cache  # noqa: E402
import json  # noqa: E402

CONSTRUCTION = os.path.join(ROOT, "content", "skills", "construction", "src", "main")
ROOMS = os.path.join(CONSTRUCTION, "resources", "org", "rsmod", "content", "skills", "construction", "poh_rooms.tsv")
CONFIGS = os.path.join(CONSTRUCTION, "kotlin", "org", "rsmod", "content", "skills", "construction", "ConstructionConfigs.kt")
SCAN = os.path.join(ROOT, "tools", "construction", "poh_template_scan.json")
LOC_SYM = os.path.join(ROOT, ".data", "symbols", "loc.sym")
MAPS = 5
MIN_MATCH = 0.9


def loc_spawns(b):
    """(local x, local z, level, loc id) of every spawn in a map square's loc file."""
    p, n, out, lid = 0, len(b), [], -1

    def smart():
        nonlocal p
        if b[p] < 128:
            p += 1
            return b[p - 1]
        p += 2
        return ((b[p - 2] << 8) | b[p - 1]) - 32768

    while p < n:
        off, v = 0, smart()
        while v == 32767:
            off += 32767
            v = smart()
        off += v
        if off == 0:
            break
        lid += off
        pos = 0
        while True:
            po = smart()
            if po == 0:
                break
            pos += po - 1
            p += 1  # shape/angle
            out.append(((pos >> 6) & 63, pos & 63, pos >> 12, lid))
    return out


def main():
    cache_dir = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, ".data", "cache", "vanilla")
    cache = Cache(cache_dir)
    table = cache.table(MAPS)
    names = {int(l.split("\t")[0]): l.rstrip("\n").split("\t")[1] for l in open(LOC_SYM, encoding="utf-8") if "\t" in l}
    scan = json.load(open(SCAN, encoding="utf-8"))
    rooms = [l.rstrip("\n").split("\t") for l in open(ROOMS, encoding="utf-8") if l.startswith("room\t")]
    void = re.search(r"val void = ZoneKey\((\d+), (\d+), 0\)", open(CONFIGS, encoding="utf-8").read())
    squares = {}

    def square(zx, zz):
        key = ((zx // 8) << 8) | (zz // 8)
        if key not in squares:
            ids = table.get(key)
            if ids is None or 0 not in ids or 1 not in ids:
                squares[key] = None
            else:
                squares[key] = loc_spawns(cache.group_files(MAPS, key)[1])
        return squares[key]

    errors = []
    if void is None:
        errors.append("PohTemplates.void not found in ConstructionConfigs.kt")
    elif square(int(void.group(1)), int(void.group(2))) is None:
        errors.append(f"void zone {void.group(1)},{void.group(2)}: its map square is not in the cache")
    for row in rooms:
        key, zx, zz = row[1], int(row[5]), int(row[6])
        spawns = square(zx, zz)
        if spawns is None:
            errors.append(f"{key} {zx},{zz}: map square {zx // 8},{zz // 8} is not in the cache (black house)")
            continue
        want = {(n, x, z) for n, x, z, _, _ in scan.get(key, [])}
        if not want:
            continue
        have = {(names.get(lid, str(lid)), x % 8, z % 8) for x, z, lv, lid in spawns
                if lv == 0 and (zx // 8) * 8 + x // 8 == zx and (zz // 8) * 8 + z // 8 == zz}
        found = len(want & have)
        if found < MIN_MATCH * len(want):
            errors.append(f"{key} {zx},{zz}: {found}/{len(want)} template locs (template block moved?)")
    print(f"poh template check: {len(rooms)} rooms + void, {len(errors)} error(s)")
    for e in errors:
        print("  " + e)
    sys.exit(1 if errors else 0)


if __name__ == "__main__":
    main()
