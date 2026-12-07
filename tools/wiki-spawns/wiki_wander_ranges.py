"""Import npc wander ranges from OSRS Wiki infobox maps into a per-type table.

Args: cache_dir npc.sym out.tsv log.tsv --pages <pages.json...> --spawns <toml...> --hand <kt...>

pages.json: `fetch_wiki_spawns.py pages.json "Infobox NPC"` (and "Infobox Monster").
cache_dir: a packed game cache (server opcode 206 = current wander range; absent = 5).

Wiki convention for an infobox `map`/`mapN` = {{Map|...}}: `mtype=square|circle` with `r=N` draws
the npc's wander area (radius N); a plain pin (no mtype, no r) marks an npc that stands still (0).
Anything else (rectangle, polygon, line, a square with no r, a pin carrying an r) is ambiguous.
LocLine pins (monster/generic pages) carry no radius, so LocLine-only npcs get no data.

Wander range is per npc TYPE (NpcType.wanderRange), not per spawn: every [[spawn]] of the type
(any content toml) must match a Wiki map point (same plane, the spawned npc or its multinpc family
listed in that infobox version's ids, within MATCH tiles) and all matches must agree; else the type
is logged and left alone. Types with a hand-set wanderRange (the --hand editor sources) are skipped.
Only values that differ from the current cache value are written; r > MAX_RADIUS is ambiguous.
The table is applied at startup by world-spawns WikiWanderRanges (a runtime override, not a cache
edit: editing ~2000 npc types would change their identity hashes).
"""
import json, os, re, struct, sys
from collections import Counter, defaultdict

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "npc-anims"))
from jagcache import Cache  # noqa: E402
from infobox_npc_spawns import templates, top_fields, ints  # noqa: E402

MATCH = 8
# Bigger squares draw "found around here" areas (Frog (Zanaris) r=60, Cute Creature r=65).
MAX_RADIUS = 20
DEFAULT_WANDER = 5
# Wiki map radius disagrees with what OSRS/Ryan see; the hand value lives in StationaryNpcs.
HAND_TITLES = {"Sawmill operator"}
# Wiki radii our map can't hold (the npc wanders off a floor or onto water); value replaces the Wiki's.
MAP_FIXES = {
    # The Monastery's 1st floor is a 4-wide ring round an open courtyard: r=8 walked him into the
    # air (Ryan 2026-12-06: floating, Talk-to unreachable). 1 keeps him on the ring.
    "brother_jered": 1,
    # Port Sarim pier: r=12 walked him onto the water-side deck tiles (fix/world-customs-wander).
    "customs_officer": 2,
    # Pier sweep (12-06): Talk-to npcs on a dock whose Wiki square (r 6-13) reaches off it; the
    # spawn's 7x7 is mostly water (tools: water overlays 441/443/5 around the spawn).
    "captain_shanks": 2,
    "piscarilius_dockmaster": 2,
    "zeah_dock_captain_janaway": 2,
}
# A pin on an animal's page marks where it spawns, not that it stands still (Badger, Morytania
# spiders, Dog, enclosure sheep all roam in OSRS); monster pages likewise. Those pins are ambiguous.
ROAMING_RACE = re.compile(
    r"sheep|dog|cat\b|lynx|bird|eagle|quetzal|toucan|polly|badger|spider|squirrel|monkey|gorilla|"
    r"insect|fish|raccoon|frog|scorpion|rat\b|chicken|cow|duck|bear|wolf|goat|pig|camel|chameleon|"
    r"crab|penguin|rabbit|fox|deer|bat\b|snake|lizard|imp\b|unicorn|horse|kebbit|tortoise|turtle", re.I)


def decode_npc(d):
    """-> (name, multi children, wander range or None); mirrors NpcTypeDecoder incl. server ops."""
    p = 0
    name, kids, wander = "", [], None

    def u8():
        nonlocal p
        v = d[p]; p += 1; return v

    def u16():
        nonlocal p
        v = struct.unpack_from(">H", d, p)[0]; p += 2; return v

    def string():
        nonlocal p
        e = d.index(0, p); s = d[p:e].decode("cp1252"); p = e + 1; return s

    while True:
        op = u8()
        if op == 0: break
        if op == 1 or op == 60: n = u8(); p += 2 * n
        elif op in (61, 62): n = u8(); p += 4 * n
        elif op in (129, 130, 145, 147, 210): pass
        elif op in (126, 146, 204, 211, 213, 214, 215, 216): u16()
        elif op == 206: wander = u8()
        elif op in (200, 201, 202, 205, 207, 208, 209, 212): u8()
        elif op == 203: n = u8(); p += (n + 1) * 5
        elif op == 251: p += 2; string()
        elif op == 252: p += 1 + 2 + 2 + 4 + 4; string()
        elif op == 253: p += 1 + 2 + 2 + 2 + 4 + 4; string()
        elif op == 2: name = string()
        elif op == 3: string()
        elif op == 12: u8()
        elif op in (13, 14, 15, 16, 18): u16()
        elif op == 17: u16(); p += 6
        elif 30 <= op < 35: string()
        elif op in (40, 41): n = u8(); p += 4 * n
        elif op in (74, 75, 76, 77, 78, 79, 95, 97, 98, 103, 114, 116, 124): u16()
        elif op in (115, 117): p += 8
        elif op in (93, 99, 107, 109, 111, 122, 123): pass
        elif op in (100, 101): u8()
        elif op == 102:
            flags = u8(); i = 0
            while flags >> i:
                if flags & (1 << i):
                    if d[p] & 0x80: p += 4
                    else: p += 2
                    if d[p] < 128: p += 1
                    else: p += 2
                i += 1
        elif op in (106, 118):
            u16(); u16()
            if op == 118: u16()
            n = u8()
            for _ in range(n + 1):
                k = u16(); kids.append(k)
        elif op == 249:
            for _ in range(u8()):
                is_str = u8(); p += 3
                if is_str: string()
                else: p += 4
        else:
            raise ValueError(f"unknown npc opcode {op} at {p - 1}")
    return name, [k for k in kids if k != 0xFFFF], wander


def map_shape(val):
    """-> (points, plane, value or None, kind) for the first {{Map}} in an infobox map field."""
    maps = list(templates(val, "Map"))
    if not maps: return None
    named, pts = {}, []
    for a in (x.strip() for x in maps[0].split("|")[1:]):
        m = re.fullmatch(r"(?:x:\s*)?(\d+)(?:\.\d+)?\s*,\s*(?:y:\s*)?(\d+)(?:\.\d+)?(?:\s*,.*)?", a)
        if m: pts.append((int(m.group(1)), int(m.group(2)))); continue
        if "=" in a:
            k, v = a.split("=", 1); named[k.strip().lower()] = v.strip()
    if not pts and "x" in named and "y" in named and ints(named["x"]) and ints(named["y"]):
        pts = [(ints(named["x"])[0], ints(named["y"])[0])]
    plane = (ints(named.get("plane")) or [0])[0]
    mtype = named.get("mtype", "").lower() or "pin"
    r = ints(named.get("r")) if "r" in named else None
    if mtype in ("square", "circle") and r: return pts, plane, r[0], mtype
    if mtype == "pin" and r is None: return pts, plane, 0, "pin"
    return pts, plane, None, mtype + ("+r" if r else "")


def main():
    pos, opt, key = [], defaultdict(list), None
    for a in sys.argv[1:]:
        if a.startswith("--"): key = a[2:]
        elif key: opt[key].append(a)
        else: pos.append(a)
    cache_dir, sym_path, out_path, log_path = pos
    sym = {}
    for line in open(sym_path, encoding="utf-8"):
        q = line.rstrip("\n").split("\t")
        if len(q) == 2 and q[0].isdigit(): sym[int(q[0])] = q[1]
    by_sym = {v: k for k, v in sym.items()}
    npc, bad = {}, 0
    for i, d in Cache(cache_dir).group_files(2, 9).items():
        try: npc[i] = decode_npc(d)
        except (ValueError, IndexError, struct.error): bad += 1
    parent = {}
    for i, (_, kids, _) in npc.items():
        for k in kids: parent.setdefault(k, i)

    def family(i):
        base = parent.get(i, i)
        return {i, base, *npc.get(base, ("", [], None))[1]}

    # Wiki map entries: id -> [(plane, points, value, kind, title)].
    wiki = defaultdict(list)
    kinds = Counter()
    pages = {}
    for path in opt["pages"]:
        pages.update(json.load(open(path, encoding="utf-8")))
    for title, text in pages.items():
        boxes = [(b, False) for b in templates(text, "Infobox NPC")]
        boxes += [(b, True) for b in templates(text, "Infobox Monster")]
        for body, monster in boxes:
            f = top_fields(body)
            idxs = sorted({int(m) for k in f for m in re.findall(r"^(?:id|version|map)(\d+)$", k)}) or [0]
            for n in idxs:
                s = str(n) if n else ""
                get = lambda k: f.get(k + s) if f.get(k + s) is not None else f.get(k, "")
                shape = map_shape(get("map") or "")
                if not shape or not shape[0]: continue
                pts, plane, value, kind = shape
                race = re.sub(r"[\[\]]", "", get("race") or "")
                if kind == "pin" and (monster or ROAMING_RACE.search(race)):
                    value, kind = None, "pin (monster/animal)"
                kinds[kind] += 1
                if title in HAND_TITLES: kind, value = "hand", None
                for i in ints(get("id")):
                    if i in sym: wiki[i].append((plane, pts, value, kind, title))

    hand = set()
    for path in opt["hand"]:
        src = open(path, encoding="utf-8").read()
        hand |= set(re.findall(r'find\("([^"]+)"', src))
        hand |= {m for m in re.findall(r"\bnpcs\.(\w+)", src)}  # BaseNpcs vals share the sym name

    spawns = defaultdict(list)  # type name -> [(plane, x, z, file)]
    for path in opt["spawns"]:
        rel = path.replace("\\", "/").split("content/", 1)[-1]
        for n, c in re.findall(r"npc\s*=\s*'([^']+)'\s*\ncoords\s*=\s*'([^']+)'", open(path, encoding="utf-8").read()):
            lv, mx, mz, lx, lz = map(int, c.split("_"))
            spawns[n].append((lv, (mx << 6) | lx, (mz << 6) | lz, rel))

    def spawn_values(i, lv, x, z):
        vals = set(); titles = set()
        for k in family(i):
            for plane, pts, value, kind, title in wiki.get(k, ()):
                if plane != lv: continue
                if kind.startswith(("pin", "square", "circle", "hand")) or len(pts) == 1:
                    near = any(max(abs(px - x), abs(pz - z)) <= MATCH for px, pz in pts)
                else:  # rectangle / polygon / line: inside the bounding box grown by MATCH
                    xs, zs = [p[0] for p in pts], [p[1] for p in pts]
                    if kind.startswith("rectangle") and len(pts) == 1: xs, zs = xs * 2, zs * 2
                    near = min(xs) - MATCH <= x <= max(xs) + MATCH and min(zs) - MATCH <= z <= max(zs) + MATCH
                if near: vals.add(value if kind not in ("hand",) else "hand"); titles.add(title)
        return vals, titles

    stats, out, log = Counter(), [], []
    for name in sorted(spawns):
        rows = spawns[name]
        stats["types"] += 1; stats["spawns"] += len(rows)
        i = by_sym.get(name)
        if i is None or i not in npc:
            log.append((name, "unknown type", "")); stats["unknown"] += 1; continue
        per, titles, missing = [], set(), 0
        for lv, x, z, _ in rows:
            vals, t = spawn_values(i, lv, x, z)
            if vals: per.append(vals); titles |= t; stats["spawns_matched"] += 1
            else: missing += 1
        if not per:
            stats["no_wiki_map"] += 1; continue
        stats["types_matched"] += 1
        flat = set().union(*per)
        where = ",".join(sorted(titles))[:120]
        if "hand" in flat:
            log.append((name, "hand override", where)); stats["hand"] += 1; continue
        if missing:
            log.append((name, f"ambiguous: {missing}/{len(rows)} spawns have no Wiki map point", where))
            stats["ambiguous"] += 1; continue
        if None in flat or len(flat) != 1:
            why = "shape without a radius" if None in flat else "spawns disagree " + str(sorted(flat))
            log.append((name, "ambiguous: " + why, where)); stats["ambiguous"] += 1; continue
        value = MAP_FIXES.get(name, flat.pop())
        if name in hand:
            log.append((name, f"hand-set wanderRange kept (Wiki {value})", where)); stats["hand"] += 1; continue
        current = npc[i][2] if npc[i][2] is not None else DEFAULT_WANDER
        if value == current:
            stats["same"] += 1; continue
        if value > MAX_RADIUS:
            log.append((name, f"ambiguous: r={value} (an area square, not a wander radius)", where))
            stats["ambiguous"] += 1; continue
        out.append((name, value, current, where)); stats["changed"] += 1

    with open(out_path, "w", encoding="utf-8", newline="\n") as fo:
        fo.write("# Npc wander ranges imported from OSRS Wiki infobox maps (square r=N -> N, pin -> 0) by\n"
                 "# tools/wiki-spawns/wiki_wander_ranges.py (log: wander_ranges_log.tsv); only types whose\n"
                 "# every [[spawn]] matched. Applied at startup by WikiWanderRanges. Columns: npc, range, page.\n")
        for name, value, _, where in out:
            fo.write(f"{name}\t{value}\t{where}\n")
    with open(log_path, "w", encoding="utf-8", newline="\n") as fo:
        fo.write("npc\treason\twiki\n")
        for row in log: fo.write("\t".join(row) + "\n")
        for name, value, cur, where in out: fo.write(f"{name}\tchanged {cur} -> {value}\t{where}\n")
    print("decode errors", bad, "wiki map kinds", dict(kinds))
    print(dict(stats))


if __name__ == "__main__":
    main()
