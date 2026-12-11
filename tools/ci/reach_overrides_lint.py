#!/usr/bin/env python3
"""Lint for api/route's loc-reach-overrides.tsv (manager-approved 2026-12-10, BKF grill).

Each row lets one loc at exact coords be used from extra tiles. A wrong row silently opens reach
somewhere else, so every row must hold:
  - the loc name is in .data/symbols/loc.sym and its id column is that name's id;
  - the cache map places that loc id at those coords (vanilla cache archive 5);
  - every tile is on the loc's level and within 3 tiles (Chebyshev) of it;
  - the source column cites Quest Helper (QH ...) or the Wiki.
Usage: reach_overrides_lint.py [cache dir, default .data/cache/vanilla]
Prints REACH-OVERRIDES rows=N bad=K.
"""
import os
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
TABLE = os.path.join(ROOT, "api", "route", "src", "main", "resources", "org", "rsmod", "api", "route", "loc-reach-overrides.tsv")
MAX_DIST = 3


def coords(text):
    x, z, lv = (int(v) for v in text.strip().split(","))
    return x, z, lv


def placed(cache, lid, x, z, lv):
    sys.path.insert(0, os.path.join(ROOT, "tools", "quest-check"))
    import qh_semantic as qs

    mx, mz = x >> 6, z >> 6
    buf = (cache.group_files(5, (mx << 8) | mz) or {}).get(1)
    if not buf:
        return False
    return any(i == lid and mx * 64 + lx == x and mz * 64 + lz == z and l == lv for i, lx, lz, l in qs._map_locs(buf))


def main(argv):
    cache_dir = argv[0] if argv else os.path.join(ROOT, ".data", "cache", "vanilla")
    sym = {}
    for line in open(os.path.join(ROOT, ".data", "symbols", "loc.sym"), encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) >= 2:
            sym[p[1]] = int(p[0])
    cache = None
    if os.path.isdir(cache_dir):
        sys.path.insert(0, os.path.join(ROOT, "tools", "npc-anims"))
        from jagcache import Cache

        cache = Cache(cache_dir)
    rows, bad = 0, []
    for n, line in enumerate(open(TABLE, encoding="utf-8"), 1):
        if not line.strip() or line.startswith("#"):
            continue
        rows += 1
        p = line.rstrip("\n").split("\t")
        if len(p) < 5:
            bad.append(f"line {n}: needs 5 columns (loc, id, x,z,level, tiles, source)")
            continue
        name, lid, at, tiles, source = p[0].strip(), p[1].strip(), p[2], p[3], p[4].strip()
        if name not in sym:
            bad.append(f"line {n}: loc '{name}' is not in loc.sym")
        elif not lid.isdigit() or int(lid) != sym[name]:
            bad.append(f"line {n}: id {lid} is not {name} ({sym[name]})")
        try:
            x, z, lv = coords(at)
            ts = [coords(t) for t in tiles.split(";") if t.strip()]
        except ValueError:
            bad.append(f"line {n}: coords must be x,z,level")
            continue
        if not ts:
            bad.append(f"line {n}: no tiles")
        for t in ts:
            if t[2] != lv or max(abs(t[0] - x), abs(t[1] - z)) > MAX_DIST:
                bad.append(f"line {n}: tile {t} is not within {MAX_DIST} of {name} at {(x, z, lv)} on its level")
        if not (source.startswith("QH") or "wiki" in source.lower()):
            bad.append(f"line {n}: source must cite Quest Helper (QH ...) or the Wiki")
        if cache is None:
            bad.append(f"line {n}: no cache at {cache_dir} to check {name} is placed at {at}")
        elif name in sym and not placed(cache, sym[name], x, z, lv):
            bad.append(f"line {n}: the cache map has no {name} at {at}")
    print(f"REACH-OVERRIDES rows={rows} bad={len(bad)}")
    for b in bad:
        print(f"::error::reach_overrides: {b}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
