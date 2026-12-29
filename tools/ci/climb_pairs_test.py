#!/usr/bin/env python3
"""Fixtures for tools/ci/climb_pairs.py: when a loc transport row serves an unpaired climb, and the
default mode's pass/fail on a scratch unpaired list + baseline. Prints CLIMB-PAIRS-FIXTURES cases=N ok=M."""
import io
import os
import shutil
import sys
import tempfile
from contextlib import redirect_stdout

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import climb_pairs as cp  # noqa: E402

HDR = "# loc_id\toption\tox\toz\tolevel\tdx\tdz\tdlevel\tskills\tduration\ttarget\n"


def tsv(rows):
    return HDR + "".join("\t".join(map(str, r)) + "\n" for r in rows)


def write(d, name, text):
    p = os.path.join(d, name)
    with open(p, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)
    return p


def cases():
    out = []
    d = tempfile.mkdtemp(prefix="climbs-")
    try:
        t = cp.load_transports([write(d, "t.tsv", tsv([
            (10, "Climb-up", 100, 200, 0, 100, 200, 1, "", 1, "Ladder"),
            (11, "Climb-down", 300, 300, 1, 300, 300, 0, "", 1, "Ladder"),
            (12, "Open", 50, 50, 0, 51, 50, 0, "", 1, "Door"),
        ])), os.path.join(d, "missing.tsv")])
        ids = {"lad_a": 10, "lad_b": 11, "door": 12}
        out.append(("transports: climb ops kept, Open dropped, missing file ignored", sorted(t) == [10, 11]))
        s = cp.served_types([("lad_a", "100,200,0", "up")], ids, t)
        out.append(("served: same id, direction, level, origin on the tile", s == {"lad_a"}))
        s = cp.served_types([("lad_a", "106,194,0", "up")], ids, t)
        out.append(("served: origin 6 tiles away (TransportFallback radius)", s == {"lad_a"}))
        s = cp.served_types([("lad_a", "107,200,0", "up")], ids, t)
        out.append(("not served: origin 7 tiles away", s == set()))
        s = cp.served_types([("lad_a", "100,200,0", "down")], ids, t)
        out.append(("not served: the row climbs the other way", s == set()))
        s = cp.served_types([("lad_a", "100,200,1", "up")], ids, t)
        out.append(("not served: another level", s == set()))
        s = cp.served_types([("lad_a", "100,200,0", "up"), ("lad_a", "900,900,0", "up")], ids, t)
        out.append(("not served: one of two placements has no row", s == set()))
        t2 = cp.load_transports([write(d, "t2.tsv", tsv([
            (20, "Walk-up", 10, 10, 0, 10, 10, 1, "", 1, "Stairs"),
            (21, "Ascend", 10, 10, 0, 10, 10, 1, "", 1, "Stairs"),
            (22, "Climb-up", 10, 10, 0, 10, 10, 1, "60 Agility", 1, "Ladder"),
        ]))])
        s = cp.served_types([("st_w", "10,10,0", "up"), ("st_a", "10,10,0", "up"), ("lad_k", "10,10,0", "up")],
                            {"st_w": 20, "st_a": 21, "lad_k": 22}, t2)
        # walk-up shares the up key in game; "ascend" also does there, but the lint stays stricter (keeps it
        # listed); a skill-gated row still serves: LadderFallback defers to any near row, so no guessed tile
        out.append(("served: walk-up synonym and skill-gated rows; ascend stays listed", s == {"st_w", "lad_k"}))
        s = cp.served_types([("nameless", "100,200,0", "up")], ids, t)
        out.append(("not served: name with no loc id", s == set()))

        # bridge levels (GameMapDecoder.resolveLevel): only a level-1 tile's LINK_BELOW (settings & 2) counts
        def terrain(flags):
            out = bytearray()
            for lv in range(4):
                for x in range(64):
                    for z in range(64):
                        for op in flags.get((lv, x, z), []):
                            out += op.to_bytes(2, "big") + (b"\x00\x07" if op <= 49 else b"")
                        out += b"\x00\x00"
            return bytes(out)
        links = cp.bridge_tiles(terrain({(1, 5, 7): [49 + 2], (1, 6, 7): [49 + 1], (2, 9, 9): [49 + 2],
                                         (1, 8, 8): [10, 49 + 3]}))
        out.append(("bridge: level-1 LINK_BELOW (alone or with other bits, after an overlay) only",
                    links == {(5, 7), (8, 8)}))
        out.append(("bridge: a level-1 loc there stands on level 0, a level-0 one is dropped",
                    (cp.placed_level(1, (5, 7), links), cp.placed_level(0, (5, 7), links),
                     cp.placed_level(1, (6, 7), links)) == (0, -1, 1)))

        # default mode on scratch files
        unp = write(d, "unp.tsv", "# loc\tat\tdir\tdest\nlad_a\t100,200,0\tup\t100,200,1\n"
                                  "lad_c\t500,500,0\tup\t500,500,1\n")
        sym = write(d, "loc.sym", "10\tlad_a\n13\tlad_c\n")
        trans = os.path.join(d, "trans")
        os.makedirs(trans)
        write(trans, "loc_transports.tsv", tsv([(10, "Climb-up", 100, 200, 0, 100, 200, 1, "", 1, "Ladder")]))
        saved = (cp.OUT, cp.BASELINE, cp.TRANSPORTS, cp.LOC_SYM, cp.bound_names)
        cp.OUT, cp.TRANSPORTS, cp.LOC_SYM, cp.bound_names = unp, trans, sym, (lambda: set())

        def run(base_rows):
            cp.BASELINE = write(d, "base.txt", "# baseline\n" + "".join(r + "\n" for r in base_rows))
            buf = io.StringIO()
            with redirect_stdout(buf):
                rc = cp.main([])
            return rc, buf.getvalue()

        try:
            rc, txt = run(["lad_c"])
            out.append(("main: served type needs no row; listed open type passes",
                        rc == 0 and "served=1" in txt and "new=0" in txt))
            rc, txt = run([])
            out.append(("main: an open type missing from the baseline fails", rc == 1 and "lad_c" in txt))
            rc, txt = run(["lad_a", "lad_c"])
            out.append(("main: a served type still in the baseline fails, named for removal (#1098)",
                        rc == 1 and "bound now (remove it): lad_a" in txt))
        finally:
            cp.OUT, cp.BASELINE, cp.TRANSPORTS, cp.LOC_SYM, cp.bound_names = saved
    finally:
        shutil.rmtree(d, ignore_errors=True)
    return out


def main():
    res = cases()
    ok = 0
    for name, good in res:
        ok += bool(good)
        if not good:
            print(f"MISS {name}")
    print(f"CLIMB-PAIRS-FIXTURES cases={len(res)} ok={ok}")
    return 0 if ok == len(res) else 1


if __name__ == "__main__":
    sys.exit(main())
