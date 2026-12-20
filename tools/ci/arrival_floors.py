#!/usr/bin/env python3
"""ARRIVAL FLOORS: no fixed landing puts a player on open air, or shuts them in.

Open air counts as walkable on the server, so a "walkable" test passes there. Six live landings did this until
2026-12-19 (Keep Le Faye's crate, Desert Treasure's ledge, Ghosts Ahoy's plank...). This reads the map itself.

What it reads: CoordGrid literals in main Kotlin code that reach a teleport (in the call, through a constant, or through
a helper that hands its CoordGrid on), and the destination columns of the transport, jewellery, agility and charter
tables. A landing fails when its tile, at the level the server uses, has neither drawn ground nor an object, and also
when a player can walk from it onto such a tile within STEPS steps (an invisible overlay, or a deck with an open edge).
It also fails when the tile is blocked and so is every side of it: the player can't take a step (thirteen live landings
until 2026-12-19, two of them on a quest's only way on: rsmod-backlog#1287).
Accepted tiles sit in tools/ci/arrival_floors_allow.tsv: x,z,level<TAB>reason. A row that no longer fails must go.
A reason with "known fault <repo>#<n>" is a fault still to be fixed: once one row of that issue must go, its other rows
need a new reason or must go too.

telejumpNear moves a player off a blocked tile to the first free one, so there the tile it picks is judged.

What it can't see:
  untraced=  literals it can't follow to a teleport (npc tiles, cameras, or a landing passed some other way): not judged.
  blocked=   landings on a blocked tile by a plain teleport that do have a free side: counted, not judged.
  Small closed spaces: a free tile passes even with every side closed, and one free side is enough for a solid one.
             The free tiles in the waterfall by Elid's root, or a one-tile gap on a dock, pass: only a played walk
             finds those.
  Other nearest-tile helpers: their set tile is judged, not the one they pick (such tiles are in the list by name).
  Not counted at all: tiles computed at run time, and landings in files outside TABLES (the boss specs' `land`).

Levels (GameMapDecoder.resolveLevel): where a column's level-1 tile has LINK_BELOW, terrain and objects sit one lower.

Usage: python3 -I tools/ci/arrival_floors.py [--root DIR] [--cache DIR]
"""
import collections
import io
import os
import re
import sys

sys.dont_write_bytecode = True
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, "tools", "map"))
sys.path.insert(0, os.path.join(ROOT, "tools", "quest-check"))
import link_below_diff as M  # noqa: E402
import loc_clickable_check as L  # noqa: E402

ALLOW = "tools/ci/arrival_floors_allow.tsv"
STEPS = 15
NEAR = 3  # telejumpNear's default radius
MIN_TILES, MIN_ARRIVALS = 8000, 7000  # 2026-12-19: 8578 read, 7276 arrivals. Far fewer = the scan broke.
SIDE = {0: (-1, 0), 1: (0, 1), 2: (1, 0), 3: (0, -1)}
# What World keeps of a tile, in one byte: 0-2 as drawn() says, and these. A wall's bit is WALL << its side.
DRAWN, COVER, SOLID, WALL = 3, 4, 8, 16
# Real tiles whose answer is known. The first is the Dragon Slayer II wreck landing, one level above its deck.
KNOWN = (((1695, 5664, 1), True), ((1695, 5664, 0), False), ((1631, 5713, 2), False), ((3222, 3218, 0), False))
# The old bottom of the Haunted Mine's stairs, and the tile beside them.
SHUT = (((2757, 4452, 0), True), ((2758, 4453, 0), False))


# ---------------------------------------------------------------- the map


def spawns(b):
    """(loc id, x, z, level, shape, angle) of every object in a map square's loc file."""
    p, n, lid = 0, len(b), -1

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
            return
        lid += off
        pos = 0
        while True:
            step = smart()
            if step == 0:
                break
            pos += step - 1
            a = b[p]
            p += 1
            yield lid, (pos >> 6) & 63, pos & 63, pos >> 12, a >> 2, a & 3


def loc_shape(raw):
    """(width, length, blockWalk) of a loc record; an unknown opcode raises, so nothing is skipped silently."""
    b = L.Buf(raw)
    w = le = 1
    walk = 2
    while True:
        op = b.u8()
        if op == 0:
            return w, le, walk
        if op == 14:
            w = b.u8()
        elif op == 15:
            le = b.u8()
        elif op == 17:
            walk = 0
        elif op == 27:
            walk = 1
        elif op == 2 or 30 <= op < 35:
            b.string()
        elif op in (1, 6):
            for _ in range(b.u8()):
                b.u16() if op == 1 else b.i32()
                b.u8()
        elif op in (5, 7):
            for _ in range(b.u8()):
                b.u16() if op == 5 else b.i32()
        elif op in (77, 92, 97, 98):
            b.u16()
            b.u16()
            if op in (92, 98):
                b.u24() if op == 98 else b.u16()
            for _ in range(b.u8() + 1):
                b.u24() if op >= 97 else b.u16()
        else:
            L.skip(op, b)


def invisible_overlay(raw):
    """Whether the client draws nothing for an overlay: no texture, and magenta or no colour."""
    b = L.Buf(raw)
    rgb = tex = None
    while True:
        op = b.u8()
        if op == 0:
            return tex is None and rgb in (None, 0xFF00FF)
        if op in (1, 7):
            v = b.u24()
            rgb = v if op == 1 else rgb
        elif op == 2:
            tex = b.u8()
        elif op != 5:
            raise KeyError(f"overlay opcode {op}")


class World:
    """Floors and walls read from a cache; squares load when first asked for. A tile is one byte (as entries of Python sets
    the same facts took about 800 MB, 2026-12-20)."""

    def __init__(self, cache):
        self.cache = cache
        self.maps = cache.index(5)
        self.recs = cache.group_files(2, 6, cache.index(2)[6])
        self.hidden = {i for i, raw in cache.group_files(2, 4, cache.index(2)[4]).items() if invisible_overlay(raw)}
        self.squares, self.shapes = {}, {}
        self.tiles = {}  # map square -> its 4 * 64 * 64 tiles; an object at the edge also marks the square next to it

    def mark(self, x, z, lv, bit):
        key = ((x >> 6) << 8) | (z >> 6)
        if key not in self.tiles:
            self.tiles[key] = bytearray(4 * 64 * 64)
        self.tiles[key][(lv << 12) | ((x & 63) << 6) | (z & 63)] |= bit

    def has(self, x, z, lv, bit):
        tiles = self.tiles.get(((x >> 6) << 8) | (z >> 6))
        return bool(tiles and lv < 4 and tiles[(lv << 12) | ((x & 63) << 6) | (z & 63)] & bit)

    def drawn(self, b):
        """Per tile: 2 ground that is drawn, 1 only an invisible overlay, 0 nothing."""
        out = bytearray(4 * 64 * 64)
        p = 0
        for i in range(len(out)):
            over = under = shape = 0
            while True:
                op = (b[p] << 8) | b[p + 1]
                p += 2
                if op == 0:
                    break
                if op == 1:
                    p += 1
                    break
                if op <= 49:
                    over = (b[p] << 8) | b[p + 1]
                    shape = op - 2
                    p += 2
                elif op > 81:
                    under = op - 81
            hidden = over and over - 1 in self.hidden
            # A full-tile overlay replaces the underlay; a partial one leaves some of it.
            out[i] = 1 if hidden and (shape < 4 or not under) else 2 if over or under else 0
        return out

    def square(self, mx, mz):
        key = (mx << 8) | mz
        if key in self.squares:
            return self.squares[key]
        ids = self.maps.get(key)
        if not ids or 0 not in ids:
            self.squares[key] = None
            return None
        files = self.cache.group_files(5, key, ids)
        flags = M.terrain(files[0])
        for i, v in enumerate(self.drawn(files[0])):
            if v:
                self.mark((mx << 6) + ((i >> 6) & 63), (mz << 6) + (i & 63), i >> 12, v)
        for lid, x, z, lv, shape, ang in spawns(files[1]) if 1 in files else ():
            if flags[(1 << 12) | (x << 6) | z] & M.LINK:
                lv -= 1
            if lv < 0:
                continue
            if lid not in self.shapes:
                self.shapes[lid] = loc_shape(self.recs[lid])
            w, le, walk = self.shapes[lid]
            if ang & 1:
                w, le = le, w
            gx, gz = (mx << 6) + x, (mz << 6) + z
            if shape in (0, 2) and walk:
                for a in (ang,) if shape == 0 else (ang, (ang + 1) & 3):
                    dx, dz = SIDE[a]
                    self.mark(gx, gz, lv, WALL << a)
                    self.mark(gx + dx, gz + dz, lv, WALL << (a ^ 2))
            solid = walk and shape >= 9 if shape != 22 else walk == 1
            cover = shape in (10, 11, 22)
            for i in range(w) if solid or cover else ():
                for j in range(le):
                    # An object counts as floor only within its own map square.
                    own = x + i < 64 and z + j < 64
                    self.mark(gx + i, gz + j, lv, (SOLID if solid else 0) | (COVER if cover and own else 0))
        self.squares[key] = flags
        return flags

    @staticmethod
    def raw(flags, x, z, lv):
        i = ((x & 63) << 6) | (z & 63)
        return i, lv + 1 if flags[(1 << 12) | i] & M.LINK else lv

    def floor(self, x, z, lv):
        """ground, object, unseen (an invisible overlay only), air, or nomap."""
        flags = self.square(x >> 6, z >> 6)
        if flags is None:
            return "nomap"
        raw = self.raw(flags, x, z, lv)[1]
        return ("ground" if self.has(x, z, raw, 2) else "object" if self.has(x, z, lv, COVER)
                else "unseen" if self.has(x, z, raw, DRAWN) else "air")

    def blocked(self, x, z, lv):
        flags = self.square(x >> 6, z >> 6)
        if flags is None or self.has(x, z, lv, SOLID):
            return True
        i, raw = self.raw(flags, x, z, lv)
        return raw < 4 and bool(flags[(raw << 12) | i] & M.BLOCK)

    def load_around(self, x, z):
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                self.square((x >> 6) + dx, (z >> 6) + dz)

    def near(self, x, z, lv):
        """Where telejumpNear (ProtectedAccess.kt) puts the player: the tile, else the first free one in its order."""
        self.load_around(x, z)
        for r in range(NEAR + 1):
            for dx in range(-r, r + 1):
                for dz in range(-r, r + 1):
                    if max(abs(dx), abs(dz)) == r and not self.blocked(x + dx, z + dz, lv):
                        return x + dx, z + dz, lv
        return x, z, lv

    def bad(self, x, z, lv):
        """Why a player can't land here, or None."""
        what = self.floor(x, z, lv)
        if what == "ground":
            return None
        if what == "nomap":
            return "no such map square"
        if what == "air":
            return "open air: no ground and no object"
        self.load_around(x, z)
        seen, queue = {(x, z)}, collections.deque([(x, z, 0)])
        while queue:
            a, b, d = queue.popleft()
            if self.floor(a, b, lv) == "air":
                return f"no drawn ground here, and you can walk off onto open air at {a},{b}"
            if d == STEPS:
                continue
            for side, (dx, dz) in SIDE.items():
                t = (a + dx, b + dz)
                if t not in seen and not self.has(a, b, lv, WALL << side) and not self.blocked(*t, lv):
                    seen.add(t)
                    queue.append((*t, d + 1))
        return None

    def shut(self, x, z, lv):
        """Whether a player set down here can't take a step: a blocked tile with every side blocked or walled off. (A
        diagonal step needs both sides beside it free, so the four sides decide.)"""
        self.load_around(x, z)
        return self.blocked(x, z, lv) and all(
            self.has(x, z, lv, WALL << side) or self.blocked(x + dx, z + dz, lv) for side, (dx, dz) in SIDE.items())

    def levels(self, x, z, lv):
        return [o for o in range(4) if o != lv and self.floor(x, z, o) in ("ground", "object")]


# ---------------------------------------------------------------- the content

NEARBY = re.compile(r"\btelejumpNear\s*\(")
ARRIVE = re.compile(r"(?:\b\w*(?:[tT]ele(?:jump|port)|[cC]limbTo|moveTo|forceMove|exactMove|[rR]espawn)\w*\s*\(|\bcoords\s*=(?!=))")
PLAIN = re.compile(ARRIVE.pattern.replace(r"(?:\b\w*", r"(?:\b(?!telejumpNear\b)\w*", 1))
AT, NEAR_KIND = "at", "near"
LITERAL = re.compile(r"\bCoordGrid\(([^()]*)\)")
SHORT = re.compile(r"fun (\w+)\(([^()]*)\)\s*(?::\s*CoordGrid\s*)?=\s*CoordGrid\(([^()]*)\)")
DECL = re.compile(r"\b(?:val|var)\s+(\w+)[^=\n]*?(?:=|\bby\b)")
FUN = re.compile(r"((?:\b(?:private|internal|public|protected|suspend|override|inline)\s+)*)\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?(\w+)\(")


def clean(s):
    """Comments and strings blanked, line breaks kept."""
    return re.sub(r'"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|//[^\n]*|/\*[\s\S]*?\*/',
                  lambda m: re.sub(r"[^\n]", " ", m.group(0)), s)


def nums(args, params=None):
    """(x, z, level) of a CoordGrid's arguments, or None when one isn't a number."""
    named, pos = {}, []
    for a in filter(None, (a.strip() for a in args.split(","))):
        m = re.match(r"(\w+)\s*=\s*(.+)$", a)
        k, v = (m.group(1), m.group(2).strip()) if m else (None, a)
        v = (params or {}).get(v, v)
        if not re.match(r"^\d[\d_]*$", v):
            return None
        if k:
            named[k] = int(v.replace("_", ""))
        else:
            pos.append(int(v.replace("_", "")))
    if len(pos) == 5 or "mx" in named:
        o = dict(zip(("level", "mx", "mz", "lx", "lz"), pos), **named)
        return (o["mx"] * 64 + o["lx"], o["mz"] * 64 + o["lz"], o["level"]) if len(o) == 5 else None
    o = dict(zip(("x", "z", "level"), pos), **named)
    return (o["x"], o["z"], o.get("level", 0)) if {"x", "z"} <= set(o) else None


def close(s, i):
    """Index just past the bracket closing the one at s[i]."""
    d = 0
    for j in range(i, len(s)):
        if s[j] in "([{":
            d += 1
        elif s[j] in ")]}":
            d -= 1
            if d == 0:
                return j + 1
    return len(s)


def statement_end(s, i):
    d = 0
    for j in range(i, len(s)):
        c = s[j]
        if c in "([{":
            d += 1
        elif c in ")]}":
            d -= 1
            if d < 0:
                return j
        elif c == "\n" and d == 0 and s[i:j].strip() and not re.match(r"\s*[.?]", s[j + 1:j + 80]):
            return j
    return len(s)


def arg_spans(s, matches):
    return [(m.end(), close(s, m.end() - 1) if s[m.end() - 1] == "(" else statement_end(s, m.end())) for m in matches]


def calls_of(names):
    return re.compile(r"(?<!fun )\b(?:" + "|".join(sorted(names)) + r")\(") if names else None


def find_helpers(src):
    """Functions that hand a CoordGrid parameter on to a teleport: per file when private, else per package."""
    helpers = collections.defaultdict(set)
    for _ in range(4):  # helpers call helpers
        before = sum(map(len, helpers.values()))
        for f, s in src.items():
            if "CoordGrid" not in s:
                continue
            pat = calls_of(helpers[f] | helpers[os.path.dirname(f)])
            for m in FUN.finditer(s):
                end = close(s, m.end() - 1)
                grids = re.findall(r"(\w+)\s*:\s*CoordGrid\b", s[m.end():end])
                start = re.compile(r"[^{=\n]*([{=])").match(s, end) if grids else None
                if not start:
                    continue
                at = start.end() - 1
                body = s[at:close(s, at) if s[at] == "{" else statement_end(s, at + 1)]
                found = [*ARRIVE.finditer(body), *(pat.finditer(body) if pat else ())]
                inside = " ".join(body[a:b] for a, b in arg_spans(body, found))
                if any(re.search(r"\b" + g + r"\b", inside) for g in grids):
                    helpers[f if "private" in m.group(1) else os.path.dirname(f)].add(m.group(2))
        if sum(map(len, helpers.values())) == before:
            break
    return helpers


def scan_kotlin(src):
    """(kind, file, line, name, tile) of every numeric CoordGrid in `src` (file -> cleaned text). The kind is AT, NEAR
    (it goes straight to telejumpNear, and to no other teleport) or None (untraced)."""
    at = trace(src, find_helpers(src), ARRIVE)
    near = {r[:4] for r in trace(src, collections.defaultdict(set), NEARBY) if r[4]}
    plain = {r[:4] for r in trace(src, find_helpers(src), PLAIN) if r[4]}
    return [((NEAR_KIND if r[:4] in near and r[:4] not in plain else AT) if r[4] else None, r[0], r[1], r[2], r[3]) for r in at]


def trace(src, helpers, calls):
    """(file, line, name, tile, whether it reaches one of `calls` or a helper) of every numeric CoordGrid."""
    spans, qualified, rows = {}, set(), []
    for f, s in src.items():
        pat = calls_of(helpers[f] | helpers[os.path.dirname(f)])
        spans[f] = arg_spans(s, [*calls.finditer(s), *(pat.finditer(s) if pat else ())])
        for a, b in spans[f]:
            qualified |= set(re.findall(r"\b(\w+)\.(\w+)\b", s[a:b]))
    for f, s in src.items():
        if "CoordGrid" not in s:
            continue
        hits = [(m.start(), nums(m.group(1))) for m in LITERAL.finditer(s)]
        for m in SHORT.finditer(s):  # fun deck(x: Int, z: Int) = CoordGrid(x, z, 1)
            ps = [p for p in (p.strip() for p in m.group(2).split(",")) if p]
            known = {p.split(":")[0].strip(): p.split("=")[1].strip() for p in ps if "=" in p}
            for c in re.finditer(r"(?<!fun )\b" + m.group(1) + r"\(([^()]*)\)", s):
                given = [a.strip() for a in c.group(1).split(",") if a.strip()]
                hits.append((c.start(), nums(m.group(3), {**known, **dict(zip((p.split(":")[0].strip() for p in ps), given))})))
        words = set(re.findall(r"\b\w+\b", " ".join(s[a:b] for a, b in spans[f])))
        types = set(re.findall(r"\b(?:class|object|interface)\s+(\w+)", s))
        decls = [(m.start(), statement_end(s, m.end()), m.group(1)) for m in DECL.finditer(s)]
        for at, t in hits:
            if not t or not 1000 <= t[0] < 6400:
                continue
            owner = [n for a, b, n in decls if a <= at < b]
            arrival = (any(a <= at < b for a, b in spans[f])
                       or any(n in words or any((c, n) in qualified for c in types) for n in owner))
            rows.append((f, s.count("\n", 0, at) + 1, owner[0] if owner else "-", t, arrival))
    return rows


def triples(cells):
    return [tuple(map(int, c.split(","))) for c in cells if re.match(r"^\d+,\d+,\d$", c)]


def transport(c):
    return [(int(c[5]), int(c[6]), int(c[7]))] if len(c) > 7 and c[5].isdigit() else []


TABLES = {
    "loc_transports.tsv": transport, "loc_transports_gated.tsv": transport, "loc_transports_hand.tsv": transport,
    "jewellery.tsv": lambda c: [(int(c[4]), int(c[5]), int(c[6]))] if c[0] == "DEST" and c[4].isdigit() else [],
    "agility.tsv": lambda c: triples(c[7:] if c[0] == "obstacle" else c[6:] if c[0] == "shortcut" else []),
    "brimhaven.tsv": lambda c: triples(c[3:]),
    "pyramid.tsv": lambda c: triples(c[3:]),
    "charter.tsv": lambda c: [(int(c[3]), int(c[4]), 0)] if c[0] == "dest" else [],
}


def read_content(root):
    """(Kotlin sources, table rows, names of the tables not found) under `root`."""
    src, rows, found = {}, [], set()
    for base in ("content", "api", "server", "engine"):
        for d, _, files in os.walk(os.path.join(root, base)):
            rel = os.path.relpath(d, root).replace(os.sep, "/") + "/"
            if "/src/main/" not in rel:
                continue
            for f in files:
                if f.endswith(".kt"):
                    src[rel + f] = clean(io.open(os.path.join(d, f), encoding="utf-8").read())
                elif f in TABLES:
                    found.add(f)
                    for i, ln in enumerate(io.open(os.path.join(d, f), encoding="utf-8"), 1):
                        if ln.strip() and not ln.startswith("#"):
                            rows += [(AT, rel + f, i, f, t) for t in TABLES[f](ln.rstrip("\r\n").split("\t"))]
    return src, rows, sorted(set(TABLES) - found)


# ---------------------------------------------------------------- the verdict

FAULT = re.compile(r"known fault (\S+#\d+)")


def read_allow(path):
    """tile -> reason, and what is wrong with the list itself."""
    out, wrong = {}, []
    for i, ln in enumerate(io.open(path, encoding="utf-8"), 1):
        if not ln.strip() or ln.startswith("#"):
            continue
        tile, _, reason = ln.rstrip("\r\n").partition("\t")
        if not re.match(r"^\d+,\d+,\d$", tile) or len(reason.strip()) < 10:
            wrong.append(f"{ALLOW}:{i}: want x,z,level<TAB>reason (10 letters or more)")
        else:
            out[tuple(map(int, tile.split(",")))] = reason
    return out, wrong


def judge(world, rows, allow):
    """(errors, number accepted by the list)."""
    where = collections.defaultdict(list)
    for kind, f, line, name, t in rows:
        if kind:
            where[world.near(*t) if kind == NEAR_KIND else t].append(f"{f}:{line} {name}")
    errors, used = [], set()
    for t in sorted(where):
        why = world.bad(*t) or ("solid, and so is every side of it: the player is shut in" if world.shut(*t) else None)
        if not why:
            continue
        if t in allow:
            used.add(t)
            continue
        there = world.levels(*t)
        errors.append(f"{'; '.join(where[t][:3])}: lands on {','.join(map(str, t))}: {why}"
                      + (f" (a floor on level {', '.join(map(str, there))})" if there else ""))
    errors += [f"{ALLOW}: {','.join(map(str, t))} is fine now or no longer used: remove its row" for t in sorted(set(allow) - used)]
    fixed = {m.group(1) for t in set(allow) - used for m in [FAULT.search(allow[t])] if m}
    for t in sorted(used):
        m = FAULT.search(allow[t])
        if m and m.group(1) in fixed:
            errors.append(f"{ALLOW}: {','.join(map(str, t))}: another row of {m.group(1)} is fine now, so this reason is out of date")
    return errors, len(used)


def known_problems(world):
    out = [f"the map reader is wrong: {t} should {'fail' if want else 'pass'}" for t, want in KNOWN if bool(world.bad(*t)) != want]
    return out + [f"the map reader is wrong: {t} should {'' if want else 'not '}be shut in" for t, want in SHUT if world.shut(*t) != want]


def main(argv):
    def arg(name, default):
        return argv[argv.index(name) + 1] if name in argv else default

    root = arg("--root", ROOT)
    world = World(M.Cache(arg("--cache", os.path.join(root, ".data", "cache", "vanilla"))))
    src, rows, missing = read_content(root)
    rows = scan_kotlin(src) + rows
    allow, errors = read_allow(os.path.join(root, ALLOW))
    errors += known_problems(world) + [f"table {t} not found" for t in missing]
    arrivals = sum(bool(r[0]) for r in rows)
    if len(rows) < MIN_TILES or arrivals < MIN_ARRIVALS:
        errors.append(f"only {len(rows)} tiles and {arrivals} arrivals read (need {MIN_TILES} and {MIN_ARRIVALS}): the scan broke")
    bad, accepted = judge(world, rows, allow)
    errors += bad
    blocked = len({r[4] for r in rows if r[0] == AT and world.blocked(*r[4])})
    for e in errors:
        print("::error::arrival_floors: " + e)
    print(f"ARRIVAL-FLOORS tiles={len(rows)} arrivals={arrivals} untraced={len(rows) - arrivals} blocked={blocked} accepted={accepted} errors={len(errors)}")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
