#!/usr/bin/env python3
"""Real water tiles around every fishing spot spawn, from the game cache's map overlays.

Collision can't tell water from a blocked river bank (both are floor-blocked), and water under a
pier or reeds carries a loc flag, so FishingSpotRelocation / ShoreWater use this table instead:
a tile is water when its overlay is a full (shape 0) tile with a water texture (WATER_TEXTURES: the textures found
under the cache-placed spots). Ryan: Barbarian Village spots moved onto the blocked bank.

Output (content/skills/fishing/.../spot_water.tsv): one line per spawn origin,
`x<TAB>z<TAB>level<TAB>hexmask`, bit (dx+R)*(2R+1)+(dz+R) set when origin+(dx,dz) is water,
R = RADIUS. Origins whose map square has no overlay data (caves) are left out; the runtime falls
back to collision there.

Usage: python tools/fishing/spot_water.py [cache_dir]   (default ~/code/rsmod/.data/cache/vanilla)
Reads the cache read-only; npc names from ~/code/wiki-cache/osrs-dumps/rev243/dump.npc.
"""
import glob
import io
import os
import struct
import sys

RADIUS = 6
WATER_TEXTURES = {1, 25, 31, 130, 131, 140, 141, 155, 160, 170, 175, 185}
SPOT_NAMES = {"fishing spot", "rod fishing spot"}
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "content/skills/fishing/src/main/resources/org/rsmod/content/skills/fishing/spot_water.tsv")
CACHE = sys.argv[1] if len(sys.argv) > 1 else os.path.expanduser("~/code/rsmod/.data/cache/vanilla")
NPC_DUMP = os.path.expanduser("~/code/wiki-cache/osrs-dumps/rev243/dump.npc")

dat = open(os.path.join(CACHE, "main_file_cache.dat2"), "rb")


def read(idx, gid):
    with open(os.path.join(CACHE, "main_file_cache.idx%d" % idx), "rb") as f:
        f.seek(gid * 6)
        e = f.read(6)
    if len(e) < 6:
        return None
    size = int.from_bytes(e[0:3], "big")
    sector = int.from_bytes(e[3:6], "big")
    if size == 0:
        return None
    out = bytearray()
    big = gid > 0xFFFF
    while len(out) < size:
        dat.seek(sector * 520)
        h = 10 if big else 8
        hdr = dat.read(h)
        nxt = int.from_bytes(hdr[h - 4 : h - 1], "big")
        out += dat.read(min(520 - h, size - len(out)))
        sector = nxt
    return bytes(out)


def unpack(b):
    import bz2
    import gzip

    comp = b[0]
    ln = struct.unpack(">I", b[1:5])[0]
    if comp == 0:
        return b[5 : 5 + ln]
    data = b[9 : 9 + ln]
    if comp == 1:
        return bz2.decompress(b"BZh1" + data)
    if comp == 2:
        return gzip.decompress(data)
    raise ValueError("compression %d" % comp)


def ref(idx):
    b = io.BytesIO(unpack(read(255, idx)))
    p = b.read(1)[0]
    if p >= 6:
        b.read(4)
    flags = b.read(1)[0]

    def cnt():
        if p >= 7:
            x = b.read(1)[0]
            b.seek(-1, 1)
            if x >= 128:
                return struct.unpack(">I", b.read(4))[0] & 0x7FFFFFFF
        return struct.unpack(">H", b.read(2))[0]

    n = cnt()
    ids = []
    a = 0
    for _ in range(n):
        a += cnt()
        ids.append(a)
    if flags & 1:
        b.read(4 * n)
    b.read(4 * n)
    if flags & 8:
        b.read(4 * n)
    if flags & 2:
        b.read(64 * n)
    if flags & 4:
        b.read(8 * n)
    b.read(4 * n)
    counts = [cnt() for _ in range(n)]
    files = {}
    for g, c in zip(ids, counts):
        a = 0
        fl = []
        for _ in range(c):
            a += cnt()
            fl.append(a)
        files[g] = fl
    return files


def group_files(idx, gid, files):
    fl = files[gid]
    data = unpack(read(idx, gid))
    if len(fl) == 1:
        return {fl[0]: data}
    chunks = data[-1]
    n = len(fl)
    pos = len(data) - 1 - chunks * n * 4
    tab = []
    for _ in range(chunks):
        s = 0
        row = []
        for _ in range(n):
            s += struct.unpack(">i", data[pos : pos + 4])[0]
            pos += 4
            row.append(s)
        tab.append(row)
    out = [bytearray() for _ in range(n)]
    off = 0
    for c in range(chunks):
        for i in range(n):
            out[i] += data[off : off + tab[c][i]]
            off += tab[c][i]
    return {fl[i]: bytes(out[i]) for i in range(n)}


def overlay_textures():
    res = {}
    for oid, raw in group_files(2, 4, ref(2)).items():
        b = io.BytesIO(raw)
        while True:
            op = b.read(1)
            if not op or op[0] == 0:
                break
            op = op[0]
            if op in (1, 7, 13):
                b.read(3)
            elif op == 2:
                res[oid] = b.read(1)[0]
            elif op == 9:
                b.read(2)
            elif op in (11, 14, 16):
                b.read(1)
            elif op in (5, 8, 10, 12):
                pass
            else:
                break
    return res


MAPS = ref(5)
TERRAIN = {}


def terrain(mx, mz):
    key = (mx, mz)
    if key in TERRAIN:
        return TERRAIN[key]
    ov = {}
    gid = (mx << 8) | mz
    if gid in MAPS and 0 in MAPS[gid]:
        t = io.BytesIO(group_files(5, gid, MAPS)[0])
        for lv in range(4):
            for x in range(64):
                for z in range(64):
                    while True:
                        ob = t.read(2)
                        if len(ob) < 2:
                            break
                        op = struct.unpack(">H", ob)[0]
                        if op == 0:
                            break
                        if op == 1:
                            t.read(1)
                            break
                        if op <= 49:
                            i = struct.unpack(">h", t.read(2))[0]
                            if i != 0:
                                ov[(lv, x, z)] = ((i - 1) & 0xFFFF, (op - 2) >> 2)
    TERRAIN[key] = ov
    return ov


def spot_names():
    names = set()
    cur = None
    for line in open(NPC_DUMP, encoding="utf-8"):
        line = line.strip()
        if line.startswith("["):
            cur = line[1:-1]
        elif line.lower().startswith("name=") and line[5:].lower() in SPOT_NAMES:
            names.add(cur)
    return names


def spawns(names):
    out = set()
    for f in glob.glob(os.path.join(ROOT, "content/**/*.toml"), recursive=True):
        if os.sep + "build" + os.sep in f:
            continue
        npc = None
        for line in open(f, encoding="utf-8"):
            line = line.strip()
            if line.startswith("["):
                npc = None
            elif line.startswith("npc") and "=" in line:
                npc = line.split("=", 1)[1].strip().strip("'\"")
            elif line.startswith("coords") and "=" in line and npc in names:
                p = [int(v) for v in line.split("=", 1)[1].strip().strip("'\"").split("_")]
                out.add((p[1] * 64 + p[3], p[2] * 64 + p[4], p[0]))
    return sorted(out)


def main():
    tex = overlay_textures()
    rows = []
    for x, z, lv in spawns(spot_names()):
        # Caves and underground pools draw water without a water texture (plain colour or no
        # overlay): those origins are left out and the runtime uses collision there.
        here = terrain(x >> 6, z >> 6).get((lv, x & 63, z & 63))
        if here is None or tex.get(here[0]) not in WATER_TEXTURES:
            print("collision fallback (no water texture under the spot): %d,%d,%d" % (x, z, lv))
            continue
        mask = 0
        bit = 0
        for dx in range(-RADIUS, RADIUS + 1):
            for dz in range(-RADIUS, RADIUS + 1):
                tx, tz = x + dx, z + dz
                ov = terrain(tx >> 6, tz >> 6).get((lv, tx & 63, tz & 63))
                # Full water only (shape 0): a half-water edge tile looks like the bank.
                if ov is not None and ov[1] == 0 and tex.get(ov[0]) in WATER_TEXTURES:
                    mask |= 1 << bit
                bit += 1
        rows.append("%d\t%d\t%d\t%x" % (x, z, lv, mask))
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        f.write("# Generated by tools/fishing/spot_water.py: x z level hexmask (radius %d)\n" % RADIUS)
        f.write("\n".join(rows) + "\n")
    print("wrote %d origins to %s" % (len(rows), OUT))


if __name__ == "__main__":
    main()
