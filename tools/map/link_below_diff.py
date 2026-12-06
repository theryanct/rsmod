"""Map squares whose terrain collision / loc levels change between two LINK_BELOW rules.

old: a tile (or loc) shifts down a level when its own tile, or for locs the tile above, has the
     LINK_BELOW flag (GameMapDecoder before fix/world-map-link-below; plus the Agility Pyramid
     KEEP_ON_LEVEL_0 exception).
new: the client rule - a tile column shifts down a level when its level-1 tile has LINK_BELOW;
     anything that lands below level 0 is dropped.

Simulates putMaps' terrain collision under both rules (writes are set, not or'd, in level/x/z
order; old wraps level -1 to 3) and counts, per map square, tiles whose terrain walkability
changes (opened / closed / zone loaded-or-unloaded) and locs dropped / restored / moved a level.
Loc collision itself is not simulated.

usage: python -I link_below_diff.py <cache dir with main_file_cache.*> [top N] [out.tsv]
"""

import bz2
import os
import struct
import sys
import zlib

BLOCK, LINK, ROOF, COLOURED = 1, 2, 4, 8
KEEP_ON_LEVEL_0 = {(3354, 2831)}


class Cache:
    def __init__(self, d):
        self.d = d
        self.dat = open(os.path.join(d, 'main_file_cache.dat2'), 'rb')

    def raw(self, arch, gid):
        with open(os.path.join(self.d, f'main_file_cache.idx{arch}'), 'rb') as f:
            f.seek(gid * 6)
            b = f.read(6)
        size, sector = int.from_bytes(b[:3], 'big'), int.from_bytes(b[3:], 'big')
        out = bytearray()
        while len(out) < size:
            self.dat.seek(sector * 520)
            if gid > 0xFFFF:
                h = self.dat.read(10)
                nxt, dl = int.from_bytes(h[6:9], 'big'), 510
            else:
                h = self.dat.read(8)
                nxt, dl = int.from_bytes(h[4:7], 'big'), 512
            out += self.dat.read(min(dl, size - len(out)))
            sector = nxt
        return bytes(out)

    @staticmethod
    def decompress(b):
        t, ln = b[0], int.from_bytes(b[1:5], 'big')
        if t == 0:
            return b[5:5 + ln]
        data = b[9:9 + ln]
        return bz2.decompress(b'BZh1' + data) if t == 1 else zlib.decompress(data, 31)

    def index(self, arch):
        idx = self.decompress(self.raw(255, arch))
        p = 0
        proto = idx[p]; p += 1
        if proto >= 6:
            p += 4
        flags = idx[p]; p += 1

        def count():
            nonlocal p
            if proto >= 7 and idx[p] & 0x80:
                v = int.from_bytes(idx[p:p + 4], 'big') & 0x7FFFFFFF; p += 4
            else:
                v = int.from_bytes(idx[p:p + 2], 'big'); p += 2
            return v

        n = count(); gids = []; acc = 0
        for _ in range(n):
            acc += count(); gids.append(acc)
        # Layout per RuneLite IndexData: [name hashes] crcs [sizes] revisions.
        if flags & 1: p += 4 * n                      # name hashes
        p += 4 * n                                    # crcs
        if flags & 4: p += 8 * n                      # compressed + decompressed sizes
        p += 4 * n                                    # revisions
        fcounts = [count() for _ in range(n)]
        files = {}
        for g, fc in zip(gids, fcounts):
            acc = 0; ids = []
            for _ in range(fc):
                acc += count(); ids.append(acc)
            files[g] = ids
        return files

    def group_files(self, arch, gid, file_ids):
        data = self.decompress(self.raw(arch, gid))
        if len(file_ids) == 1:
            return {file_ids[0]: data}
        chunks = data[-1]
        n = len(file_ids)
        p = len(data) - 1 - chunks * n * 4
        sizes = [0] * n
        table = []
        for _ in range(chunks):
            acc = 0
            row = []
            for i in range(n):
                acc += struct.unpack('>i', data[p:p + 4])[0]; p += 4
                row.append(acc)
            table.append(row)
        out = [bytearray() for _ in range(n)]
        off = 0
        for row in table:
            for i in range(n):
                out[i] += data[off:off + row[i]]; off += row[i]
        return {fid: bytes(b) for fid, b in zip(file_ids, out)}


def terrain(b):
    """Per-tile flags as MapTileDecoder's simple decode: 1 block, 2 link below, 4 roofs, 8 coloured."""
    flags = bytearray(4 * 64 * 64)
    p = 0
    n = len(b)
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
                        if b[p] | b[p + 1]:
                            f |= COLOURED
                        p += 2
                    elif op <= 81:
                        f |= (op - 49) & 7
                    elif op - 81:
                        f |= COLOURED
                flags[(lv << 12) | (x << 6) | z] = f
    return flags


def locs(b):
    """(local x, local z, level) of every loc spawn in a loc file."""
    p = 0
    n = len(b)
    out = []

    def smart():
        nonlocal p
        if b[p] < 128:
            v = b[p]
            p += 1
            return v
        v = ((b[p] << 8) | b[p + 1]) - 32768
        p += 2
        return v

    lid = -1
    while p < n:
        off = 0
        v = smart()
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
            out.append(((pos >> 6) & 63, pos & 63, pos >> 12))
    return out


def collision(F, rule):
    """Terrain collision as GameMapDecoder.putMaps writes it: {(x, z, level): mask}, set (not or)
    in level/x/z order. old: a tile's own LINK_BELOW shifts it, level -1 wraps to 3 (level and 3);
    new: the level-1 tile's LINK_BELOW shifts the column, below 0 is skipped."""
    out = {}
    for lv in range(4):
        for x in range(64):
            for z in range(64):
                f = F[(lv << 12) | (x << 6) | z]
                if f == 0:
                    continue
                if rule == "old":
                    r = (lv - 1) & 3 if f & LINK else lv
                else:
                    r = lv - 1 if F[(1 << 12) | (x << 6) | z] & LINK else lv
                    if r < 0:
                        continue
                out[(x, z, r)] = f & (BLOCK | ROOF)
    return out


def loc_levels(F, lb, mx, mz, rule):
    """Where each loc lands (level, or None if dropped), in file order."""
    res = []
    for x, z, lv in locs(lb):
        if rule == "old":
            own = F[(lv << 12) | (x << 6) | z]
            above = own if lv >= 3 else F[((lv + 1) << 12) | (x << 6) | z]
            resolved = above if above & LINK else own
            r = lv - 1 if resolved & LINK else lv
            if r < 0 and (mx * 64 + x, mz * 64 + z) in KEEP_ON_LEVEL_0:
                r = 0
        else:
            r = lv - 1 if F[(1 << 12) | (x << 6) | z] & LINK else lv
        res.append((x, z, r if r >= 0 else None))
    return res


def walk_state(coll, locs_at, x, z, lv):
    """0 unallocated (blocked: no map), 1 blocked by terrain, 2 open (terrain; locs not applied)."""
    zone = (x >> 3, z >> 3, lv)
    if zone not in coll["zones"] and zone not in locs_at:
        return 0
    return 1 if coll["tiles"].get((x, z, lv), 0) & BLOCK else 2


def diff(mx, mz, tb, lb):
    """Per square: [opened, closed, unloaded-loaded change] tiles, [locs kept->dropped, dropped->kept, moved]."""
    F = terrain(tb)
    sims = {}
    for rule in ("old", "new"):
        tiles = collision(F, rule)
        zones = {(x >> 3, z >> 3, lv) for (x, z, lv) in tiles}
        ll = loc_levels(F, lb, mx, mz, rule)
        lzones = {(x >> 3, z >> 3, r) for (x, z, r) in ll if r is not None}
        sims[rule] = ({"tiles": tiles, "zones": zones}, lzones, ll)
    walk = [0, 0, 0]
    for lv in range(4):
        for x in range(64):
            for z in range(64):
                a = walk_state(sims["old"][0], sims["old"][1], x, z, lv)
                b = walk_state(sims["new"][0], sims["new"][1], x, z, lv)
                if a == b:
                    continue
                if a == 0 or b == 0:
                    walk[2] += 1
                elif b == 2:
                    walk[0] += 1
                else:
                    walk[1] += 1
    moved = [0, 0, 0]
    for (_, _, a), (_, _, b) in zip(sims["old"][2], sims["new"][2]):
        if a == b:
            continue
        if b is None:
            moved[0] += 1
        elif a is None:
            moved[1] += 1
        else:
            moved[2] += 1
    return walk, moved


def main():
    c = Cache(sys.argv[1])
    top = int(sys.argv[2]) if len(sys.argv) > 2 else 20
    out = sys.argv[3] if len(sys.argv) > 3 else None
    idx = c.index(5)
    rows = []
    for gid, ids in idx.items():
        if gid >= 65536 or 0 not in ids or 1 not in ids or len(ids) > 5:
            continue
        fs = c.group_files(5, gid, ids)
        t, m = diff(gid >> 8, gid & 255, fs[0], fs[1])
        if any(t) or any(m):
            rows.append((sum(t) + sum(m), gid >> 8, gid & 255, t, m))
    rows.sort(reverse=True)

    def tot(i, j):
        return sum(r[i][j] for r in rows)

    print(f"squares changed: {len(rows)}")
    print(f"tiles opened/closed/loaded-or-unloaded: {tot(3, 0)}/{tot(3, 1)}/{tot(3, 2)}; "
          f"locs dropped/restored/moved: {tot(4, 0)}/{tot(4, 1)}/{tot(4, 2)}")
    tab = chr(9)
    cols = ["square", "region_id", "base_x", "base_z", "tiles_opened", "tiles_closed", "tiles_load_change",
            "locs_dropped", "locs_restored", "locs_moved"]
    head = tab.join(cols)

    def line(r):
        return tab.join(map(str, [f"{r[1]}_{r[2]}", (r[1] << 8) | r[2], r[1] * 64, r[2] * 64] + r[3] + r[4]))

    print(head)
    for r in rows[:top]:
        print(line(r))
    if out:
        with open(out, "w", encoding="utf-8") as f:
            f.write(head + chr(10))
            for r in rows:
                f.write(line(r) + chr(10))


if __name__ == "__main__":
    main()
