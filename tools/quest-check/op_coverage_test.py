#!/usr/bin/env python3
"""Fixtures for op_coverage.py runtime mode (C1). Synthetic ::unboundops dumps, no boot.

- must-fail: a loc with an unbound op in a built (A) square, in neither allow list nor baseline.
- must-pass: the same loc bound (the dump has no row for it), or its square not built, or listed.
- historic catches, as the dump would have written them before their fixes (op_coverage.HISTORIC
  keys): ESC-49 Draynor sewer trapdoor "Open" did nothing; ESC-131 Hairdresser op4 did nothing.
- fail-closed: a historic key masked by the baseline or the allow list, or its square not built;
  a missing dump (exit 2); an empty dump (exit 2).
- interceptors: a loc_transports_gated.tsv row (quest / var / item gated transports) claims its op
  as "transport", like the ungated loc_transports(_hand).tsv rows; not 7 tiles off, not another label.
- op19 (12-26): a loc row whose shown type has op19 0 in the cache is not judged; nameless, unknown, npc,
  a base's op19 and a variant with op19 1 still are; no enriched cache is exit 2.

usage: python3 -I tools/quest-check/op_coverage_test.py
"""
import contextlib
import io
import os
import re
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import op_coverage  # noqa: E402

HEAD = "type\tid\tname\top\tlabel\tsquare\tcount\tsample_coord\tnote\tbase\n"
SQ_LUMB = (3222 >> 6 << 8) | (3218 >> 6)  # 12853
SQ_DRAYNOR = (3118 >> 6 << 8) | (3244 >> 6)
SQ_FALADOR = (2944 >> 6 << 8) | (3380 >> 6)
SQ_EMPTY = (2500 >> 6 << 8) | (2500 >> 6)


def loc(i19, name="Rock"):
    """A decoded loc type as load_types gives it, as far as runtime() reads it."""
    return {"name": name, "i19": i19, "ops": ["Jump to", None, None, None, None], "multi": [], "active": True}


def run(rows, squares, allow="", baseline="", missing=False, locs=None, cache=None):
    """locs: the enriched cache's loc types runtime() sees (default none known: no row is hidden). cache: a real
    --cache folder instead, for the no-cache case."""
    real = op_coverage.runtime_locs
    if cache is None:
        op_coverage.runtime_locs = lambda args: dict(locs or {})
    try:
        return _run(rows, squares, allow, baseline, missing, cache)
    finally:
        op_coverage.runtime_locs = real


def _run(rows, squares, allow, baseline, missing, cache):
    with tempfile.TemporaryDirectory() as d:
        if missing:
            rows = squares = None
        if rows is not None:
            with open(os.path.join(d, "unbound-ops-c1.tsv"), "w", encoding="utf-8") as f:
                f.write(HEAD + "".join(r + "\n" for r in rows))
            with open(os.path.join(d, "unbound-ops-squares.tsv"), "w", encoding="utf-8") as f:
                f.write("square\tarea\n" + "".join(f"{s}\t{a}\n" for s, a in squares))
        allow_p = os.path.join(d, "allow.tsv")
        with open(allow_p, "w", encoding="utf-8") as f:
            f.write(allow)
        base_p = os.path.join(d, "baseline.tsv")
        with open(base_p, "w", encoding="utf-8") as f:
            f.write(baseline)
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = op_coverage.main(["--runtime", d, "--allow", allow_p, "--baseline", base_p, "--quiet"]
                                    + (["--cache", cache] if cache is not None else []))
        return code, out.getvalue()


GATED_TSV = "resources/org/rsmod/content/generic/locs/transports/loc_transports_gated.tsv"


def gated_cover(x, z, label="Board"):
    """Interceptors over a repo whose only transport file is loc_transports_gated.tsv (one row: loc
    99002 "Board" at 2510,3494,0): what claims the op at (x, z, 0)? -> (claim, "")."""
    with tempfile.TemporaryDirectory() as d:
        p = os.path.join(d, op_coverage.GL, GATED_TSV)
        os.makedirs(os.path.dirname(p))
        with open(p, "w", encoding="utf-8", newline="\n") as f:
            f.write("# loc_id\toption\tox\toz\tolevel\tdx\tdz\tdlevel\tskills\tduration\ttarget\tgates\tfare\n"
                    "99002\tBoard\t2510\t3494\t0\t2512\t3481\t0\t\t1\tLog raft\tquest:Waterfall Quest\t\n")
        root, op_coverage.ROOT = op_coverage.ROOT, d
        try:
            icpt = op_coverage.Interceptors({}, {"loc": {}}, {}, [])
        finally:
            op_coverage.ROOT = root
        t = {"name": "Log raft", "ops": [None, label, None, None, None], "multi": False, "content": None}
        return icpt.covers(99002, t, label, x, z, 0, 10), ""


def walk_order_free():
    """The two content walks give the same result whatever order os.walk lists folders and files in (a runner's
    file system lists them differently from the laptop's; a name found twice used to depend on that)."""
    import random
    with tempfile.TemporaryDirectory() as d:
        for i, sub in enumerate(("content/a", "content/b/c", "content/z", "api/x")):
            os.makedirs(os.path.join(d, sub))
            for n in ("One.kt", "two.kt", f"F{i}.kt"):
                with open(os.path.join(d, sub, n), "w", encoding="utf-8") as f:
                    f.write(f"object Same : LocReferences() {{ val chest = find(\"{sub}/{n}\") }}\n")
            # Spawns as load_spawns reads them (npc/obj keys), a different tile per file, so the list's order shows.
            for j, n in enumerate(("a.toml", "B.toml", f"s{i}.toml")):
                with open(os.path.join(d, sub, n), "w", encoding="utf-8") as f:
                    f.write(f"[[spawn]]\nnpc = \"guard\"\ncoords = \"0_50_50_{i}_{j}\"\n")
        root, real_walk, op_coverage.ROOT = op_coverage.ROOT, os.walk, d
        syms = {"npc": {"guard": 7}, "obj": {}}
        try:
            want = (list(op_coverage.kotlin_sources().items()), op_coverage.load_spawns(syms))
            if len(want[1][0]) != 9:  # 3 content folders x 3 files (api/ is not walked for spawns)
                return False
            for seed in range(8):
                rnd = random.Random(seed)

                def shuffled(top, **kw):
                    for dp, dirs, fs in real_walk(top, **kw):
                        rnd.shuffle(dirs)
                        rnd.shuffle(fs)
                        yield dp, dirs, fs
                os.walk = shuffled
                if (list(op_coverage.kotlin_sources().items()), op_coverage.load_spawns(syms)) != want:
                    return False
            return True
        finally:
            os.walk, op_coverage.ROOT = real_walk, root


class FakeBinds:
    """Binds as built_areas asks it: any_type(kind, id, level) over {(kind, level, id)}."""
    def __init__(self, *keys):
        self.keys = set(keys)

    def any_type(self, kind, tid, level="type"):
        return (kind, level, tid) in self.keys


def built(placed, *binds):
    """built_areas over loc types 1282 (content group 70), 30177, 9, and npc 7, all in square 256 unless placed
    elsewhere. -> (A, B)"""
    types = {"loc": {1282: {"content": 70, "multi": []}, 30177: {"content": None, "multi": []},
                     9: {"content": None, "multi": []}},
             "npc": {7: {"content": None, "multi": []}}, "obj": {}}
    return op_coverage.built_areas(placed, types, FakeBinds(*binds))


def area_cases():
    """The static built area, per placement (long run 51763787443: Lieve McCracken's square 9016)."""
    content_first = [("loc", 1282, 64, 0, 0, 10), ("loc", 30177, 65, 0, 0, 10), ("npc", 7, 66, 0, 0, 0)]
    cave = ("loc", "type", 30177)
    group = ("loc", "content", 70)
    return [
        ("must-pass: a type-bound placement after a content-only one makes the square A (square 9016)",
         built(content_first, cave, group) == ({256}, {256})),
        ("must-pass: ... in either order", built(content_first[::-1], cave, group) == ({256}, {256})),
        ("must-pass: content-group only: B, not A", built(content_first, group) == (set(), {256})),
        ("must-pass: nothing scripted: neither", built(content_first) == (set(), set())),
        ("must-pass: a second square is judged on its own",
         built(content_first + [("loc", 9, 128, 0, 0, 10)], cave, group, ("loc", "type", 9)) == ({256, 512}, {256, 512})),
        ("must-pass: obj placements and unknown types count for nothing",
         built([("obj", 30177, 64, 0, 0, 10), ("loc", 4242, 64, 0, 0, 10)], cave) == (set(), set())),
    ]


def op19_cases(built, keep, keep_base, hk):
    """A loc row whose shown type has op19 0 is not judged (release run 52019246715: loc 32235 "Jump to", 12-26). Only
    op19 0, only the shown variant (the row's id), only locs; a nameless type is still judged; no cache = exit 2."""
    def row(i, base, label="Jump to", sq=SQ_LUMB, kind="loc", name="null"):
        return f"{kind}\t{i}\t{name}\top1\t{label}\t{sq}\t1\t3222,3218,0\t\t{base}"

    e75 = hk["ESC-75"]  # the Observatory telescope: an unnamed multiloc base 25591 whose children are named
    tele = [(int(e75[4]), "A")]
    hidden = run([row(32235, 32235)], built, locs={32235: loc(0, "null")})
    out = []
    out.append(check("must-pass: loc 32235, op19 0 on its shown type, is not judged", hidden, 0))
    out.append(check("must-pass: ... and the boot log says so on its own line", (
        "\nC1 hidden loc rows 1:" in hidden[1] and not any(l.startswith("op_coverage: ") and "hidden" in l
                                                           for l in hidden[1].splitlines()), ""), True))
    out.append(check("must-pass: the summary line keeps its shape (release_count's op_coverage: N gaps ... NEW n)",
                     (any(re.match(r"op_coverage: \d+ gaps.*\bNEW 0\b", l) for l in hidden[1].splitlines()), ""), True))
    out.append(check("must-fail: the same row, its type not in the cache", run([row(32235, 32235)], built, locs={}), 1))
    for i19 in (1, None):
        out.append(check(f"must-fail: a nameless loc with op19 {i19} is still judged",
                         run([row(32235, 32235)], built, locs={32235: loc(i19, "null")}), 1))
        out.append(check(f"must-fail: a named loc with op19 {i19} is still judged",
                         run([row(32235, 32235)], built, locs={32235: loc(i19, "Ship")}), 1))
    out.append(check("must-fail: one variant op19 0 and another 1 under one key: the shown one is judged",
                     run([row(32235, 32235), row(32236, 32235)], built, locs={32235: loc(0), 32236: loc(1)}), 1))
    out.append(check("must-fail: ESC-75 telescope, unnamed base and named children, is still caught",
                     run([row(25438, 25591, "View", e75[4], name="Telescope")], built + tele,
                         locs={25591: loc(1, "null"), 25438: loc(1, "Telescope"), 25439: loc(1, "Telescope")}), 1))
    out.append(check("must-fail: a base with op19 0 never hides its shown child (the row's id decides)",
                     run([row(25438, 25591, "View", e75[4], name="Telescope")], built + tele,
                         locs={25591: loc(0, "null"), 25438: loc(1, "Telescope")}), 1))
    out.append(check("must-fail: a child with op19 0 under a placed base with op19 1 is still judged (the base may be asked)",
                     run([row(25438, 25591)], built, locs={25591: loc(1, "Telescope"), 25438: loc(0)}), 1))
    out.append(check("must-fail: a child with op19 0 under a base the cache doesn't have is still judged",
                     run([row(25438, 25591)], built, locs={25438: loc(0)}), 1))
    out.append(check("must-pass: a child with op19 0 under a base with op19 0 is not judged",
                     run([row(25438, 25591)], built, locs={25591: loc(0), 25438: loc(0)}), 0))
    out.append(check("must-pass: a child with op19 0 under a base with op19 unset is not judged",
                     run([row(25438, 25591)], built, locs={25591: loc(None), 25438: loc(0)}), 0))
    out.append(check("must-fail: an npc row is never hidden, whatever a loc of that id is",
                     run([row(32235, 32235, kind="npc")], built, locs={32235: loc(0)}), 1))
    out.append(check("must-pass: an op19 0 row beside a baselined row still leaves a judged dump",
                     run([keep, row(32235, 32235)], built, baseline=keep_base, locs={32235: loc(0)}), 0))
    with tempfile.TemporaryDirectory() as empty:
        out.append(check("must-fail: no enriched cache (exit 2)", run([keep], built, baseline=keep_base, cache=empty), 2))
    return out


def check(name, got, want):
    ok = got[0] == want
    print(f"{'ok  ' if ok else 'FAIL'} {name}: exit {got[0]} (want {want})")
    if not ok:
        print(got[1])
    return ok


def main():
    test_loc = f"loc\t99001\tTest chest\top1\tOpen\t{SQ_LUMB}\t1\t3222,3218,0\t"
    hk = {esc: k for esc, _, k in op_coverage.HISTORIC if k}
    e49, e131 = hk["ESC-49"], hk["ESC-131"]  # (kind, base, opN, label, square)
    trapdoor = f"{e49[0]}\t{e49[1]}\tTrapdoor\t{e49[2]}\t{e49[3]}\t{e49[4]}\t1\t3118,3244,0\t\t{e49[1]}"
    hairdresser = f"{e131[0]}\t{e131[1]}\tHairdresser\t{e131[2]}\t{e131[3]}\t{e131[4]}\t1\t2944,3380,0\t\t{e131[1]}"
    hist = [(int(k[4]), "A") for k in hk.values()]
    built = [(SQ_LUMB, "A"), (SQ_DRAYNOR, "A"), (SQ_FALADOR, "A")] + hist
    # One baselined row so the "nothing to report" cases are not an empty dump.
    keep = f"loc\t90100\tKept\top1\tPoke\t{SQ_LUMB}\t1\t3222,3218,0\t\t90100"
    keep_base = f"loc\t90100\top1\tPoke\t{SQ_LUMB}\n"
    not_built = [(SQ_LUMB, "A")] + [(s, "B") for s, _ in hist]
    child = f"loc\t8536\tPatch child\top2\tInspect\t{SQ_LUMB}\t1\t3222,3218,0\t\t8552"
    child2 = f"loc\t8537\tPatch child\top2\tInspect\t{SQ_LUMB}\t1\t3222,3218,0\t\t8552"
    child_new_label = f"loc\t8538\tPatch child\top2\tLook\t{SQ_LUMB}\t1\t3222,3218,0\t\t8552"
    other_sq = test_loc.replace(str(SQ_LUMB), str(SQ_DRAYNOR))
    filler = [f"loc\t{90000 + i}\tFiller\top1\tPoke\t{SQ_LUMB}\t1\t3222,3218,0\t\t{90000 + i}" for i in range(4)]
    filler_base = "".join(f"loc\t{90000 + i}\top1\tPoke\t{SQ_LUMB}\n" for i in range(4))
    results = [
        check("must-fail: unbound op in a built square", run([test_loc], built), 1),
        check("must-pass: bound (no dump row of its own)", run([keep], built, baseline=keep_base), 0),
        check("must-pass: square not built", run([test_loc.replace(str(SQ_LUMB), str(SQ_EMPTY))], built), 0),
        check("must-pass: square is B only (C1 uses A)", run([test_loc], [(SQ_LUMB, "B")] + hist), 0),
        check("must-pass: allow-listed (1 of 5 rows, under 20%)",
              run([test_loc] + filler, built, allow="loc\t99001\top1\tOpen\ttest: by design\n",
                  baseline=filler_base), 0),
        check("must-pass: baselined", run([test_loc], built, baseline=f"loc\t99001\top1\tOpen\t{SQ_LUMB}\n"), 0),
        check("must-fail: baselined type in a new built square",
              run([test_loc, other_sq], built, baseline=f"loc\t99001\top1\tOpen\t{SQ_LUMB}\n"), 1),
        check("must-pass: multi children collapse to the base key",
              run([child, child2], built, baseline=f"loc\t8552\top2\tInspect\t{SQ_LUMB}\n"), 0),
        check("must-fail: a child with a new label is a new key",
              run([child, child_new_label], built, baseline=f"loc\t8552\top2\tInspect\t{SQ_LUMB}\n"), 1),
        check("must-fail: allow list over 20%",
              run([test_loc] * 1 + [child], built, allow="loc\t99001\top1\tOpen\tx\nloc\t8552\top2\tInspect\tx\n"), 1),
        check("must-fail: a dump note is not coverage", run([test_loc + "note: POH template"], built), 1),
        check("must-pass: the boot fixture row is ignored",
              run([f"loc\t8870\tKelda Stout\top1\tLevel\t12850\t1\t3220,3236,0\t\t8870"], built), 0),
        check("historic ESC-49 Draynor sewer trapdoor Open (loc 6434)", run([trapdoor], built), 1),
        check("historic ESC-131 Hairdresser op4", run([hairdresser], built), 1),
        check("must-fail: a historic key masked by the baseline",
              run([keep], built, baseline=keep_base + "\t".join(e49) + "\n"), 1),
        check("must-fail: a historic key masked by the allow list",
              run([keep], built, baseline=keep_base, allow="\t".join(e49[:4]) + "\tx\n"), 1),
        check("must-fail: a historic square not in built area A", run([keep], not_built, baseline=keep_base), 1),
        check("must-fail: missing dump (exit 2)", run([], built, missing=True), 2),
        check("must-fail: empty dump (exit 2)", run([], built), 2),
        check("must-fail: no built A square (exit 2)", run([keep], [(s, "B") for s, _ in built], baseline=keep_base), 2),
        check("must-pass: a loc_transports_gated.tsv row covers its op", gated_cover(2511, 3494), "transport"),
        check("uncovered: a gated row 7 tiles away claims nothing", gated_cover(2517, 3494), None),
        check("uncovered: a gated row claims only its own label", gated_cover(2511, 3494, "Inspect"), None),
        check("must-pass: the scan does not depend on the file system's listing order", (walk_order_free(), ""), True),
    ] + [check(name, (ok, ""), True) for name, ok in area_cases()] + op19_cases(built, keep, keep_base, hk)
    print(f"OP-COVERAGE-FIXTURES cases={len(results)} passed={sum(results)}")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
