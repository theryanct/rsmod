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
  An "Open" op is claimed by a loc_transports_open.tsv row only: those of the other files are the
  door code's.

usage: python3 -I tools/quest-check/op_coverage_test.py
"""
import contextlib
import io
import os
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


def run(rows, squares, allow="", baseline="", missing=False):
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
            code = op_coverage.main(["--runtime", d, "--allow", allow_p, "--baseline", base_p, "--quiet"])
        return code, out.getvalue()


TRANSPORTS = "resources/org/rsmod/content/generic/locs/transports/"


def gated_cover(x, z, label="Board", file="loc_transports_gated.tsv", option="Board"):
    """Interceptors over a repo whose only transport file is [file] (one row: loc 99002 [option] at
    2510,3494,0): what claims the op at (x, z, 0)? -> (claim, "")."""
    with tempfile.TemporaryDirectory() as d:
        p = os.path.join(d, op_coverage.GL, TRANSPORTS + file)
        os.makedirs(os.path.dirname(p))
        with open(p, "w", encoding="utf-8", newline="\n") as f:
            f.write("# loc_id\toption\tox\toz\tolevel\tdx\tdz\tdlevel\tskills\tduration\ttarget\tgates\tfare\n"
                    f"99002\t{option}\t2510\t3494\t0\t2512\t3481\t0\t\t1\tLog raft\tquest:Waterfall Quest\t\n")
        root, op_coverage.ROOT = op_coverage.ROOT, d
        try:
            icpt = op_coverage.Interceptors({}, {"loc": {}}, {}, [])
        finally:
            op_coverage.ROOT = root
        t = {"name": "Log raft", "ops": [None, label, None, None, None], "multi": False, "content": None}
        return icpt.covers(99002, t, label, x, z, 0, 10), ""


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
        check("must-pass: a loc_transports_open.tsv row covers its Open op",
              gated_cover(2511, 3494, "Open", "loc_transports_open.tsv", "Open"), "transport"),
        check("uncovered: an Open row of loc_transports.tsv claims nothing (the door code's)",
              gated_cover(2511, 3494, "Open", "loc_transports.tsv", "Open"), None),
    ]
    print(f"OP-COVERAGE-FIXTURES cases={len(results)} passed={sum(results)}")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
