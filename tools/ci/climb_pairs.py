#!/usr/bin/env python3
"""Transport fallback lint (trust pyramid #6, 2026-12-10; the Goblin Village stairs class).

LadderFallback moves a player who clicks an unscripted ladder/stair/trapdoor by convention (up: level
+1 or underground -> surface z-6400; down: level -1 or surface -> underground z+6400) and lands them
next to the "paired" loc (one that climbs back) within PAIR_RADIUS tiles. With no pair there, the
player lands on a guessed tile: a wrong floor, a sealed room, the middle of nowhere.

  --regen [--cache DIR]  (local, from the vanilla cache map) write climb_unpaired.tsv: every placed
                         climb loc whose fallback destination has no paired loc
  (default, Batch boot)  fail on an unpaired loc type that no content script binds (onOpLoc / find of
                         its name outside the generic fallback), that the loc transport data does not
                         serve at every unpaired placement, and that climb_unpaired_baseline.txt does
                         not list. Baseline only shrinks; bind the loc (real destination), add a
                         loc_transports_hand.tsv row, or add a Wiki block message to fix a row.
A placement is "served" when loc_transports(.tsv|_hand.tsv) has a row for the same loc id with a climb
op in the same direction, on the same level, origin within TRANSPORT_RADIUS: TransportFallback runs
before the ladder guess and sends the player to that row's real destination.
Prints CLIMB-PAIRS unpaired_types=N bound=B served=S baseline=K new=M.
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
TRANSPORT_RADIUS = 6  # TransportFallback's ORIGIN_RADIUS
TRANSPORTS = os.path.join(ROOT, "content", "generic", "generic-locs", "src", "main", "resources", "org", "rsmod",
                          "content", "generic", "locs", "transports")
LOC_SYM = os.path.join(ROOT, ".data", "symbols", "loc.sym")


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


def bridge_tiles(terrain):
    """Local (x, z) of a map square whose LEVEL-1 tile has LINK_BELOW (settings & 2): the client and
    GameMapDecoder move that whole column down a level (a bridge deck onto the ground; a level-0 loc
    there is dropped). terrain: archive 5 file 0 (ushort opcodes, as MapTileDecoder reads them)."""
    links, i = set(), 0
    try:
        for lv in range(4):
            for x in range(64):
                for z in range(64):
                    while True:
                        op = (terrain[i] << 8) | terrain[i + 1]
                        i += 2
                        if op == 0:
                            break
                        if op == 1:
                            i += 1
                            break
                        if op <= 49:
                            i += 2
                        elif op <= 81 and lv == 1 and (op - 49) & 2:
                            links.add((x, z))
    except IndexError:
        pass
    return links


def placed_level(raw_level, local, links):
    """The level a loc stands on in game (GameMapDecoder.resolveLevel); -1 = dropped."""
    return raw_level - 1 if local in links else raw_level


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
                files = cache.group_files(5, (mx << 8) | mz) or {}
            except Exception:
                continue
            buf = files.get(1)
            if not buf:
                continue
            links = bridge_tiles(files[0]) if files.get(0) else set()
            try:
                for lid, lx, lz, raw in qs._map_locs(buf):
                    lv = placed_level(raw, (lx, lz), links)
                    if lid in dirs and lv >= 0:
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


def load_transports(paths):
    """{loc id: [(direction, x, z, level)]} from loc_transports-style TSVs (climb ops only)."""
    out = {}
    for path in paths:
        if not os.path.exists(path):
            continue
        for line in open(path, encoding="utf-8"):
            if line.startswith("#") or not line.strip():
                continue
            f = line.rstrip("\n").split("\t")
            d = direction(f[1]) if len(f) > 4 else None
            if d is None or not (f[0].isdigit() and f[2].lstrip("-").isdigit()):
                continue
            out.setdefault(int(f[0]), []).append((d, int(f[2]), int(f[3]), int(f[4])))
    return out


def load_ids(path):
    ids = {}
    if os.path.exists(path):
        for line in open(path, encoding="utf-8"):
            f = line.rstrip("\n").split("\t")
            if len(f) >= 2 and f[0].isdigit():
                ids[f[1]] = int(f[0])
    return ids


def served_types(rows, ids, transports):
    """Types whose every unpaired placement a transport row serves. rows: [(name, "x,z,lv", dir)]."""
    per = {}
    for name, at, d in rows:
        x, z, lv = map(int, at.split(","))
        want = UP if d == "up" else DOWN
        hit = any(td == want and tl == lv and max(abs(tx - x), abs(tz - z)) <= TRANSPORT_RADIUS
                  for td, tx, tz, tl in transports.get(ids.get(name, -1), []))
        per.setdefault(name, []).append(hit)
    return {n for n, hits in per.items() if all(hits)}


def unpaired_rows(path):
    return [tuple(l.rstrip("\n").split("\t")[:3]) for l in open(path, encoding="utf-8")
            if l.strip() and not l.startswith("#")]


def main(argv):
    if "--regen" in argv:
        regen(argv[argv.index("--cache") + 1] if "--cache" in argv else "~/code/rsmod/.data/cache/vanilla")
        return 0
    rows = unpaired_rows(OUT)
    types = sorted({r[0] for r in rows})
    transports = load_transports([os.path.join(TRANSPORTS, "loc_transports.tsv"),
                                  os.path.join(TRANSPORTS, "loc_transports_hand.tsv")])
    served = served_types(rows, load_ids(LOC_SYM), transports)
    bound = bound_names() | served
    base = set()
    if os.path.exists(BASELINE):
        base = {l.strip() for l in open(BASELINE, encoding="utf-8") if l.strip() and not l.startswith("#")}
    open_types = [t for t in types if t not in bound]
    new = [t for t in open_types if t not in base]
    print(f"CLIMB-PAIRS unpaired_types={len(types)} bound={len(types) - len(open_types)} served={len(served)} "
          f"baseline={len(base)} new={len(new)}")
    for t in new:
        print(f"::error::climb_pairs: {t}: the generic climb fallback lands it next to no paired loc (see climb_unpaired.tsv); bind its real destination or block it with the Wiki message")
    # A row the scan no longer finds open fails (#1098): left listed, the type could go unpaired again unseen.
    stale = sorted(base - set(open_types))
    for t in stale:
        print(f"::error::climb_pairs: baseline row bound now (remove it): {t}")
    return 1 if new or stale else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
