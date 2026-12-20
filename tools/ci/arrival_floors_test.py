#!/usr/bin/env python3
"""Fixtures for tools/ci/arrival_floors.py on made-up map squares and Kotlin (no game cache needed). The shapes are the
real ones: a deck on a bridged column, and the level above it. Prints ARRIVAL-FLOORS-FIXTURES cases=N ok=M."""
import os
import shutil
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import arrival_floors as af  # noqa: E402

MX, MZ = 26, 88  # the wreck's map square: tile x,z in it is 1664+x, 5632+z
DRAWN, HIDDEN = 5, 6  # overlay ids
DECK, CRATE, BIG, WALL = 1, 2, 3, 4  # loc ids
BLOCK, LINK = 1, 2


def at(x, z, lv):
    return MX * 64 + x, MZ * 64 + z, lv


def terrain(tiles):
    """(level, x, z) -> list of ("over", id) / ("under", id) / ("flag", bits)."""
    out = bytearray()
    for lv in range(4):
        for x in range(64):
            for z in range(64):
                for kind, v in tiles.get((lv, x, z), ()):
                    if kind == "over":
                        out += (2).to_bytes(2, "big") + (v + 1).to_bytes(2, "big")
                    else:
                        out += ((49 if kind == "flag" else 81) + v).to_bytes(2, "big")
                out += b"\x00\x00"
    return bytes(out) + b"\x00"


def smart(n):
    return bytes([n]) if n < 128 else (n + 32768).to_bytes(2, "big")


def objects(placed):
    """(loc id, x, z, level, shape, angle) -> a map square's loc file."""
    out, last = b"", -1
    for lid in sorted({p[0] for p in placed}):
        out += smart(lid - last)
        last, prev = lid, 0
        for pos, info in sorted(((lv << 12) | (x << 6) | z, (s << 2) | a) for i, x, z, lv, s, a in placed if i == lid):
            out += smart(pos - prev + 1) + bytes([info])
            prev = pos
        out += b"\x00"
    return out + b"\x00"


class FakeCache:
    def __init__(self, tiles, placed):
        self.files = {
            (5, (MX << 8) | MZ): {0: terrain(tiles), 1: objects(placed)},
            (2, 6): {DECK: b"\x11\x00", CRATE: b"\x00", BIG: b"\x0e\x03\x00", WALL: b"\x00"},  # 17 = walk-through, 14 = width 3
            (2, 4): {DRAWN: b"\x01\x20\x30\x40\x00", HIDDEN: b"\x01\xff\x00\xff\x00"},
        }

    def index(self, archive):
        return {g: sorted(f) for (a, g), f in self.files.items() if a == archive}

    def group_files(self, archive, group, ids=None):
        return self.files[(archive, group)]


def world():
    tiles, placed = {}, []
    for x in range(64):
        for z in range(64):
            tiles[(0, x, z)] = [("under", 1), ("flag", BLOCK)]  # the sea
    # A ship, 10-14 x 20-26: a bridged column, its planks (walk-through objects) drawn one level up in the file.
    # The level above it holds only an invisible overlay; past it there is nothing.
    for x in range(10, 15):
        for z in range(20, 27):
            tiles[(1, x, z)] = [("over", HIDDEN), ("flag", LINK)]
            tiles[(2, x, z)] = [("over", HIDDEN)]
            placed.append((DECK, x, z, 1, 22, 0))
    # A closed room on level 2 with an invisible floor, 40-42 x 40-42, walled by blocked tiles.
    for x in range(39, 44):
        for z in range(39, 44):
            edge = x in (39, 43) or z in (39, 43)
            tiles[(2, x, z)] = [("flag", BLOCK)] if edge else [("over", HIDDEN)]
    tiles[(1, 50, 50)] = [("over", DRAWN)]
    # One tile with an invisible floor and a wall on each side (the last one is a corner piece), 45,45 on level 2.
    tiles[(2, 45, 45)] = [("over", HIDDEN)]
    placed += [(WALL, 45, 45, 2, 0, 0), (WALL, 45, 45, 2, 0, 1), (WALL, 45, 45, 2, 2, 2)]
    # The same with its west wall left out, 48,45.
    tiles[(2, 48, 45)] = [("over", HIDDEN)]
    placed += [(WALL, 48, 45, 2, 0, 1), (WALL, 48, 45, 2, 2, 2)]
    # A solid crate on drawn ground with nothing around it, 60,10, and one with floor to the south, 60,20.
    tiles[(1, 60, 10)] = [("over", DRAWN)]
    tiles[(1, 60, 20)] = [("over", DRAWN)]
    tiles[(1, 59, 19)] = [("over", DRAWN)]
    placed += [(CRATE, 60, 10, 1, 10, 0), (CRATE, 60, 20, 1, 10, 0)]
    # A solid crate on drawn ground with a wall on each side, 20,50.
    tiles[(1, 20, 50)] = [("over", DRAWN)]
    placed += [(CRATE, 20, 50, 1, 10, 0), *((WALL, 20, 50, 1, 0, a) for a in range(4))]
    # The same with its south side open, 20,55; and one shut in by a crate to the north and three walls, 24,50.
    for x, z in ((20, 55), (24, 50), (24, 51)):
        tiles[(1, x, z)] = [("over", DRAWN)]
        placed.append((CRATE, x, z, 1, 10, 0))
    placed += [(WALL, 20, 55, 1, 0, a) for a in (0, 1, 2)] + [(WALL, 24, 50, 1, 0, a) for a in (0, 2, 3)]
    placed.append((BIG, 55, 55, 1, 10, 1))  # 3 wide, turned: it covers z 55-57
    placed.append((BIG, 5, 62, 1, 10, 1))  # the same at the square's north edge: z 62, 63 and the next square's 0
    return af.World(FakeCache(tiles, placed))


KT = '''
package a
// telejump(CoordGrid(1111, 1, 0)) in a comment is not code
class Boat {
    fun ride() { telejump(CoordGrid(1675, 5655, 1)) }
    fun swim() { telejump(SHORE) }
    fun climb() { jump(CLIFF) }
    fun fly() { player.coords = deck(1676, 5656) }
    private fun jump(to: CoordGrid) = player.jumpTo(collision, to).also { telejump(to) }
    private fun deck(x: Int, z: Int, level: Int = 1) = CoordGrid(x, z, level)
    val text = "telejump(CoordGrid(1112, 1, 0))"
    companion object {
        val SHORE = CoordGrid(x = 1_677, z = 5657)
        val CLIFF = CoordGrid(1, 26, 88, 10, 11)
        val CAMERA = CoordGrid(1700, 5700, 1)
    }
}
'''


NEAR = '''
class N {
    fun jail() { telejumpNear(CELL) }
    fun both() { telejumpNear(DOOR, radius = 2); telejump(DOOR) }
    val CELL = CoordGrid(1724, 5642, 1)
    val DOOR = CoordGrid(1724, 5652, 1)
}
'''


def cases():
    w = world()
    out = [
        ("must fail: the voyage landing, one level above the ship's deck", "walk off" in (w.bad(*at(12, 23, 1)) or "")),
        ("must pass: the same tile on the deck (a bridged column sits one level lower)", w.bad(*at(12, 23, 0)) is None),
        ("must fail: nothing at all on the tile", "open air" in (w.bad(*at(30, 30, 1)) or "")),
        ("must fail: no such map square", "no such map" in (w.bad(100, 100, 0) or "")),
        ("must pass: drawn ground, even beside open air", w.bad(*at(50, 50, 1)) is None),
        ("must pass: an invisible floor that is closed in", w.bad(*at(41, 41, 2)) is None),
        ("must pass: an invisible floor with a wall on every side", w.bad(*at(45, 45, 2)) is None),
        ("must fail: the same floor with one wall missing", "walk off" in (w.bad(*at(48, 45, 2)) or "")),
        ("a turned object covers its own tiles", [w.floor(*at(55, 57, 1)), w.floor(*at(57, 55, 1))] == ["object", "air"]),
        ("an object past its square's edge: solid but no floor on the next square, and nothing on its own south edge",
         [w.floor(*at(5, z, 1)) for z in (61, 62, 63, 0)] == ["air", "object", "object", "air"]
         and [w.has(*at(5, z, 1), af.SOLID) for z in (61, 62, 63, 64, 65, 0)] == [False, True, True, True, False, False]
         and not w.has(*at(5, 64, 1), af.COVER)),
        ("shut in: a blocked tile among blocked tiles (the sea)", w.shut(*at(30, 30, 0))),
        ("shut in: a solid tile with a wall on every side", w.shut(*at(20, 50, 1))),
        ("not shut in: a solid tile with a free side", not w.shut(*at(60, 10, 1))),
        ("not shut in: a free tile", not w.shut(*at(50, 50, 1))),
        ("not shut in: a solid tile with one side open", not w.shut(*at(20, 55, 1))),
        ("shut in: a solid tile beside it and three walls", w.shut(*at(24, 50, 1))),
        ("not judged: a free tile with a wall on every side", not w.shut(*at(45, 45, 2))),
        ("the hint names the level with a floor", w.levels(*at(12, 23, 1)) == [0]),
    ]
    rows = af.scan_kotlin({"content/a/src/main/kotlin/Boat.kt": af.clean(KT)})
    traced = {r[4] for r in rows if r[0]}
    near = af.scan_kotlin({"content/a/src/main/kotlin/N.kt": af.clean(NEAR)})
    out += [
        ("scan: literal, constant, helper and short form are arrivals",
         traced == {(1675, 5655, 1), (1677, 5657, 0), (1674, 5643, 1), (1676, 5656, 1)}),
        ("scan: a camera tile is counted as untraced", [r[4] for r in rows if not r[0]] == [(1700, 5700, 1)]),
        ("scan: comments and strings are skipped", not any(r[4][0] in (1111, 1112) for r in rows)),
    ]
    sky, deck = at(12, 23, 1), at(12, 23, 0)
    landing = [(af.AT, "Voyage.kt", 7, "WRECK", sky)]
    errors, _ = af.judge(w, landing, {})
    out.append(("scan: telejumpNear is told apart, unless a plain teleport uses the tile too",
                [(r[0], r[4]) for r in near] == [(af.NEAR_KIND, at(60, 10, 1)), (af.AT, at(60, 20, 1))]))
    out.append(("judge: must fail: the near search steps off a blocked tile onto open air",
                len(af.judge(w, [(af.NEAR_KIND, "G.kt", 7, "CELL", at(60, 10, 1))], {})[0]) == 1))
    out.append(("judge: must pass: the near search finds the floor beside it",
                af.judge(w, [(af.NEAR_KIND, "G.kt", 7, "CELL", at(60, 20, 1))], {}) == ([], 0)))
    out.append(("judge: a bad landing is an error with its place and the right level",
                len(errors) == 1 and "Voyage.kt:7 WRECK" in errors[0] and "floor on level 0" in errors[0]))
    sea = [(af.AT, "Mine.kt", 7, "STAIRS", at(30, 30, 0))]
    shut, _ = af.judge(w, sea, {})
    out.append(("judge: must fail: a landing that shuts the player in", len(shut) == 1 and "Mine.kt:7 STAIRS" in shut[0] and "shut in" in shut[0]))
    out.append(("judge: a shut-in landing on the list passes", af.judge(w, sea, {at(30, 30, 0): "a reason"}) == ([], 1)))
    out.append(("judge: an accepted tile passes", af.judge(w, landing, {sky: "a reason"}) == ([], 1)))
    out.append(("judge: an accepted tile that is fine now must go",
                len(af.judge(w, [(af.AT, "V.kt", 7, "W", deck)], {deck: "a reason"})[0]) == 1))
    fault, both = "known fault a/b#7: not yet", landing + [(af.AT, "V.kt", 7, "W", deck)]
    out.append(("judge: must fail: a known fault's other row outlives the fix",
                len(af.judge(w, both, {sky: fault, deck: fault})[0]) == 2))
    out.append(("judge: must pass: a known fault that isn't fixed yet", af.judge(w, landing, {sky: fault}) == ([], 1)))
    out.append(("judge: another issue's fix leaves a known fault alone",
                len(af.judge(w, both, {sky: fault, deck: "known fault a/b#8: not yet"})[0]) == 1))
    out.append(("judge: an untraced tile is not judged", af.judge(w, [(None, "V.kt", 7, "CAM", sky)], {}) == ([], 0)))
    c = "2085\tCross\t2683\t3271\t0\t2683\t3268\t1\t\t3\tGangplank".split("\t")
    out.append(("table: a transport row gives its destination", af.TABLES["loc_transports.tsv"](c) == [(2683, 3268, 1)]))
    c = "obstacle\tgnome\t2\tnet\t1\t10\tclimb\tanim\t2\t*,3424,1\t2473,3420,2".split("\t")
    out.append(("table: an agility row gives its fixed tiles only", af.TABLES["agility.tsv"](c) == [(2473, 3420, 2)]))
    d = tempfile.mkdtemp(prefix="floors-")
    try:
        p = os.path.join(d, "allow.tsv")
        with open(p, "w", encoding="utf-8", newline="\n") as f:
            f.write("# a list\n1,2,0\ta good long reason\n3,4,0\tshort\nnonsense\n")
        allow, wrong = af.read_allow(p)
        out.append(("allow: a row needs a tile and a real reason", allow == {(1, 2, 0): "a good long reason"} and len(wrong) == 2))
        os.makedirs(os.path.join(d, "content", "a", "src", "main", "kotlin"))
        os.makedirs(os.path.join(d, "content", "a", "src", "integration", "kotlin"))
        for part in ("main", "integration"):
            with open(os.path.join(d, "content", "a", "src", part, "kotlin", "B.kt"), "w", encoding="utf-8") as f:
                f.write(KT)
        src, _, missing = af.read_content(d)
        out.append(("content: main code only, and a missing table is named",
                    list(src) == ["content/a/src/main/kotlin/B.kt"] and missing == sorted(af.TABLES)))
    finally:
        shutil.rmtree(d, ignore_errors=True)
    return out


def main():
    res = cases()
    for name, good in res:
        if not good:
            print(f"MISS {name}")
    ok = sum(bool(good) for _, good in res)
    print(f"ARRIVAL-FLOORS-FIXTURES cases={len(res)} ok={ok}")
    return 0 if ok == len(res) else 1


if __name__ == "__main__":
    sys.exit(main())
