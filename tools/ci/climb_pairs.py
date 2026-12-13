#!/usr/bin/env python3
"""Transport fallback lint (trust pyramid #6, 2026-12-10; the Goblin Village stairs class).

LadderFallback moves a player who clicks an unscripted ladder/stair/trapdoor by convention (up: level
+1 or underground -> surface z-6400; down: level -1 or surface -> underground z+6400) and lands them
next to the "paired" loc (one that climbs back) within PAIR_RADIUS tiles. With no pair there, the
player lands on a guessed tile: a wrong floor, a sealed room, the middle of nowhere.

  --regen [--cache DIR]  (local, from the vanilla cache map) write climb_unpaired.tsv: every placed
                         climb loc whose fallback destination has no paired loc
  (default, Batch boot)  fail on an unpaired loc type that no content script binds (onOpLoc / find of
                         its name outside the generic fallback) and that climb_unpaired_baseline.txt
                         does not list. Baseline only shrinks; bind the loc (real destination) or add
                         a Wiki block message to fix a row.
Prints CLIMB-PAIRS unpaired_types=N bound=B baseline=K new=M.
"""
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
OUT = os.path.join(HERE, "climb_unpaired.tsv")
BASELINE = os.path.join(HERE, "climb_unpaired_baseline.txt")
WORDS = ("ladder", "stair", "steps", "trapdoor", "hatch", "manhole", "rope", "vine")
UP, DOWN = 1, -1
OFFSET, MAX_LEVEL, PAIR_RADIUS = 6400, 3, 20


def direction(label):
    l = (label or "").strip().lower().replace(" ", "-")
    return {"climb-up": UP, "walk-up": UP, "go-up": UP, "climb-down": DOWN, "walk-down": DOWN, "go-down": DOWN}.get(l)


def dest(x, z, lv, d):
    if d == UP and lv == 0 and z >= OFFSET:
        return x, z - OFFSET, 0
    if d == UP:
        return None if lv >= MAX_LEVEL else (x, z, lv + 1)
    if lv > 0:
        return x, z, lv - 1
    return x, z + OFFSET, 0


def regen(cache_dir):
    sys.path.insert(0, os.path.join(ROOT, "tools", "quest-check"))
    sys.path.insert(0, os.path.join(ROOT, "tools", "npc-anims"))
    import qh_semantic as qs
    from jagcache import Cache

    cache = Cache(os.path.expanduser(cache_dir))
    _, loc_dec = qs._cfg_decoders()
    names = qs._sym("loc", os.path.join(ROOT, ".data", "symbols"))
    dirs = {}  # loc id -> set of directions its ops climb
    climbable = set()
    for fid, data in cache.group_files(2, 6).items():
        try:
            c = loc_dec(data)
        except Exception:
            continue
        ds = {direction(o) for o in (c.get("ops") or []) if o} - {None}
        if ds:
            dirs[fid] = ds
            if any(w in (c.get("name") or "").lower() for w in WORDS):
                climbable.add(fid)
    placed, bad = [], 0
    for mx in range(100):
        for mz in range(256):
            try:
                buf = (cache.group_files(5, (mx << 8) | mz) or {}).get(1)
            except Exception:
                continue
            if not buf:
                continue
            try:
                for lid, lx, lz, lv in qs._map_locs(buf):
                    if lid in dirs:
                        placed.append((lid, mx * 64 + lx, mz * 64 + lz, lv))
            except IndexError:
                bad += 1
                continue
    # index: (level, x//32, z//32) -> [(x, z, dirs)]
    grid = {}
    for lid, x, z, lv in placed:
        grid.setdefault((lv, x // 32, z // 32), []).append((x, z, dirs[lid]))

    def paired(tx, tz, tl, want):
        for gx in range(tx // 32 - 1, tx // 32 + 2):
            for gz in range(tz // 32 - 1, tz // 32 + 2):
                for x, z, ds in grid.get((tl, gx, gz), []):
                    if abs(x - tx) <= PAIR_RADIUS and abs(z - tz) <= PAIR_RADIUS and want in ds:
                        return True
        return False

    rows = []
    for lid, x, z, lv in placed:
        if lid not in climbable:
            continue
        for d in sorted(dirs[lid]):
            t = dest(x, z, lv, d)
            if t and not paired(*t, -d):
                rows.append((names.get(str(lid), f"loc_{lid}"), f"{x},{z},{lv}", "up" if d == UP else "down", "%d,%d,%d" % t))
    rows.sort()
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        f.write("# Climb locs whose LadderFallback destination has no paired loc within 20 tiles (vanilla cache map;\n")
        f.write(f"# {bad} map squares unreadable: pairs there are unseen).\n")
        f.write("# Regenerate: python -I tools/ci/climb_pairs.py --regen [--cache ~/code/rsmod/.data/cache/vanilla]\n")
        f.write("# loc\tat\tdir\tfallback_dest\n")
        for r in rows:
            f.write("\t".join(r) + "\n")
    print(f"climb_pairs: {len(placed)} placed climb locs, {len(rows)} unpaired, {bad} unreadable map squares -> {os.path.relpath(OUT, ROOT)}")


def bound_names():
    """Loc names a content script references (find("name") / quoted), outside the generic fallbacks."""
    out = subprocess.run(["git", "-C", ROOT, "ls-files", "content/*.kt", "api/*.kt"], capture_output=True, text=True).stdout
    text = []
    for p in out.splitlines():
        if "/src/main/" in p and "/generic-locs/" not in p:
            text.append(open(os.path.join(ROOT, p), encoding="utf-8", errors="replace").read())
    return set(re.findall(r"\"([a-z0-9_]+)\"", "\n".join(text)))


def main(argv):
    if "--regen" in argv:
        regen(argv[argv.index("--cache") + 1] if "--cache" in argv else "~/code/rsmod/.data/cache/vanilla")
        return 0
    types = sorted({l.split("\t")[0] for l in open(OUT, encoding="utf-8") if l.strip() and not l.startswith("#")})
    bound = bound_names()
    base = set()
    if os.path.exists(BASELINE):
        base = {l.strip() for l in open(BASELINE, encoding="utf-8") if l.strip() and not l.startswith("#")}
    open_types = [t for t in types if t not in bound]
    new = [t for t in open_types if t not in base]
    print(f"CLIMB-PAIRS unpaired_types={len(types)} bound={len(types) - len(open_types)} baseline={len(base)} new={len(new)}")
    for t in new:
        print(f"::error::climb_pairs: {t}: the generic climb fallback lands it next to no paired loc (see climb_unpaired.tsv); bind its real destination or block it with the Wiki message")
    for t in sorted(base - set(open_types)):
        print(f"  baseline row bound now (remove it): {t}")
    return 1 if new else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
