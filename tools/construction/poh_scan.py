"""Scan the POH room template zones -> poh_template_scan.json (poh_data.py's input).

Args: cache_dir loc.sym rooms.json out.json
  rooms.json  {scan key: [zone x, zone z]}: each room's Rimmington-style (basic wood) template zone
              (poh_room source_offset / 8 from the template block's south-west zone).

Output: {scan key: [[loc name, local x, local z, shape, rotation], ...]} for the basic wood zones
(plane 0), plus "styles": {door name: {scan key: [...]}} for every other house style the estate
agent offers (PohHouse.STYLES: the cache's per-style template copies, [dx] zones east on [plane]).

The rev 243 cache's map loc files here are unencrypted (as poh_template_check.py reads them).
"""
import json
import os
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "tools", "npc-anims"))
from jagcache import Cache  # noqa: E402

MAPS = 5

# PohHouse.STYLES (content/skills/construction PohEstateAgent.kt): door name -> (dx zones, plane).
# The event / blueprint styles (deathly .. deadman) are unlocked by default, Ryan 12-13; their
# (dx, plane) are where the cache places each one's chapel window and door hotspots.
STYLES = {
    "rimmington": (0, 0),
    "lumbridge": (0, 1),
    "pollnivneach": (0, 2),
    "rellekka": (0, 3),
    "brimhaven": (8, 0),
    "yanille": (8, 1),
    "deathly": (8, 2),
    "twisted": (8, 3),
    "hosidius": (16, 0),
    "xmas2020": (16, 1),
    "civitas": (16, 2),
    "canifis": (16, 3),
    "deadman": (24, 0),
}


def loc_spawns(b):
    """(loc id, x, z, level, shape, rotation) of every spawn in a map square's loc file."""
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
            attrs = b[p]
            p += 1
            out.append((lid, (pos >> 6) & 63, pos & 63, pos >> 12, attrs >> 2, attrs & 3))
    return out


def main():
    cache_dir, sym_path, rooms_path, out_path = sys.argv[1:5]
    cache = Cache(cache_dir)
    table = cache.table(MAPS)
    names = {int(l.split("\t")[0]): l.rstrip("\n").split("\t")[1] for l in open(sym_path, encoding="utf-8") if "\t" in l}
    rooms = json.load(open(rooms_path, encoding="utf-8"))
    squares = {}

    def zone_locs(zx, zz, plane):
        key = ((zx // 8) << 8) | (zz // 8)
        if key not in squares:
            ids = table.get(key)
            squares[key] = loc_spawns(cache.group_files(MAPS, key)[1]) if ids and 1 in ids else []
        return sorted((names.get(lid, str(lid)), x % 8, z % 8, shape, rot) for lid, x, z, lv, shape, rot in squares[key]
                      if lv == plane and x // 8 == zx % 8 and z // 8 == zz % 8)

    out = {room: zone_locs(zx, zz, 0) for room, (zx, zz) in rooms.items()}
    # Basic wood (rimmington) is the plane-0 scan above.
    out["styles"] = {door: {room: zone_locs(zx + dx, zz, plane) for room, (zx, zz) in rooms.items()}
                     for door, (dx, plane) in STYLES.items() if (dx, plane) != (0, 0)}
    json.dump(out, open(out_path, "w", encoding="utf-8"), indent=0)


if __name__ == "__main__":
    main()
