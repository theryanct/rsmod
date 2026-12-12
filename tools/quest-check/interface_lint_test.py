#!/usr/bin/env python3
"""Fixtures for interface_lint.py (C2). Synthetic repo (Kotlin refs, opens, ifSetEvents), boot dump and
cs2_args_check output; no boot, no cache.

Every case starts from a clean world (exit 0): the historic components are bound, every other row is
baselined, and one case changes one thing. must-fail: exit 1 (NEW row / masked historic / allow cap),
exit 2 (missing or empty input). must-pass: exit 0.

usage: python3 -I tools/quest-check/interface_lint_test.py
"""
import contextlib
import io
import os
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import interface_lint as il  # noqa: E402

DUMP_HEAD = "interface\tcomponent\tname\tv3\tbuttontype\tops\tstatic\toverlay\tmodal\tsubop\tonop\n"
SYM = {100: "testmodal", 101: "testover", 102: "unopened", 103: "autocast", 104: "poh_options",
       105: "bankmain"}
KT = '''
object TestInterfaces : InterfaceReferences() {
    val modal = find("testmodal")
    val over = find("testover")
    val poh = find("poh_options")
}
object TestComponents : ComponentReferences() {
    val dyn = find("testmodal:dyn")
    val cooked = find("testmodal:cooked")
    val spells = find("autocast:spells")
    val tabs = listOf(find("testover:tab1"), find("testover:tab2"))
}
class TestScript : PluginScript() {
    fun open() {
        ifOpenMainModal(TestInterfaces.modal)
        ifOpenOverlay(TestInterfaces.over)
        ifOpenSide(TestInterfaces.poh)
        ifSetEvents(TestComponents.dyn, 0..10, IfEvent.Op1)
        ifSetEvents(TestComponents.spells, 0..40, IfEvent.Op1)
        for (t in TestComponents.tabs) ifSetEvents(t, -1..-1, IfEvent.Op2)
        EVENTS_EXTRA
    }
    fun cs2() {
        runClientScript(EXAMINE, objId, text, price)
        runClientScript(OTHER, a, b)
    }
}
'''


def comp(iface, c, name, ops="", static="", overlay=0, modal=0, subop=0, v3=1, buttontype=0):
    return f"{iface}\t{c}\t{name}\t{v3}\t{buttontype}\t{ops}\t{static}\t{overlay}\t{modal}\t{subop}\t0"


BASE_DUMP = [
    comp(100, 1, "testmodal:ok", "Select", "1", modal=1),
    comp(101, 1, "testover:ok", "Toggle", "1", overlay=1),
    comp(103, 2, "autocast:spells", "", "", overlay=1),
    comp(104, 5, "poh_options:build_mode_on", "Select", "1", modal=1),
    comp(105, 9, "bankmain:search", "Search", "1"),
    comp(105, 10, "bankmain:deposit", "Deposit", "1", overlay=1),
] + [comp(100, 50 + i, f"testmodal:f{i}", "Poke", "1") for i in range(8)]
# The base world's real gaps: 8 baselined rows, so bankmain:search's 1 allow row is under 20%.
FILLER_BL = "".join(f"handler\ttestmodal:f{i}\top1\tPoke\t\n" for i in range(8))
DEFAULT_ALLOW = open(os.path.join(HERE, "interface_lint_allow.tsv"), encoding="utf-8").read()
CS2_LINE = ("{st}       content/x/src/main/kotlin/T.kt:{ln}  {sid} {name}: declared 6i/1s/1l; sent 6i/1s/0l")


def cs2_out(extra=""):
    lines = ["ok       content/x/src/main/kotlin/T.kt:5  1 ok_script: 1i/0s/0l"] + ([extra] if extra else [])
    return "\n".join(lines) + "\ncs2_args_check: 1 ok\n"


def run(dump=None, kt_extra="", allow=None, baseline="", cs2=None, missing_dump=False, cache=None,
        cs2_line_at=None):
    dump = BASE_DUMP if dump is None else dump
    with tempfile.TemporaryDirectory() as d:
        root = os.path.join(d, "repo")
        os.makedirs(os.path.join(root, ".data", "symbols"))
        os.makedirs(os.path.join(root, "content", "x", "src", "main", "kotlin"))
        with open(os.path.join(root, ".data", "symbols", "interface.sym"), "w", encoding="utf-8") as f:
            f.write("".join(f"{k}\t{v}\n" for k, v in SYM.items()))
        with open(os.path.join(root, "content", "x", "src", "main", "kotlin", "T.kt"), "w", encoding="utf-8") as f:
            f.write(KT.replace("EVENTS_EXTRA", kt_extra))
        logs = os.path.join(d, "logs")
        os.makedirs(logs)
        if not missing_dump:
            with open(os.path.join(logs, "interface-components.tsv"), "w", encoding="utf-8") as f:
                f.write(DUMP_HEAD + "".join(r + "\n" for r in dump))
        cs2_p = os.path.join(d, "cs2.txt")
        with open(cs2_p, "w", encoding="utf-8") as f:
            f.write(cs2_out() if cs2 is None else cs2)
        allow_p = os.path.join(d, "allow.tsv")
        with open(allow_p, "w", encoding="utf-8") as f:
            f.write(open(os.path.join(HERE, "interface_lint_allow.tsv"), encoding="utf-8").read()
                    if allow is None else allow)
        base_p = os.path.join(d, "baseline.tsv")
        with open(base_p, "w", encoding="utf-8") as f:
            f.write(FILLER_BL + baseline)
        argv = ["--runtime", logs, "--root", root, "--allow", allow_p, "--baseline", base_p, "--quiet"]
        argv += ["--cache", os.path.join(d, "no-cache")] if cache == "missing" else ["--cs2-output", cs2_p]
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = il.main(argv)
        return code, out.getvalue()


def check(name, got, want):
    ok = got[0] == want
    print(f"{'ok  ' if ok else 'FAIL'} {name}: exit {got[0]} (want {want})")
    if not ok:
        print(got[1])
    return ok


def bl(*rows):
    return "".join("\t".join(r) + "\n" for r in rows)


def main():
    dead = comp(100, 3, "testmodal:dead", "Buy", "1")
    mism = CS2_LINE.format(st="MISMATCH", ln=17, sid=1234, name="examine_item")
    mism_moved = CS2_LINE.format(st="MISMATCH", ln=18, sid=1234, name="examine_item")
    unver = ("UNVERIFIED content/x/src/main/kotlin/T.kt:18  99 other_script: declared 2i/0s/0l;"
             " can't type ['a', 'b']")

    def key_of(line):
        code, out = run(cs2=cs2_out(line), dump=BASE_DUMP)
        for l in out.splitlines():
            if l.startswith("NEW\tcs2\t"):
                return l.split("\t")[1:5]
        return None

    mk, uk = key_of(mism), key_of(unver)
    results = [
        check("must-pass: clean world", run(), 0),
        # check 1
        check("must-fail: labelled op, no handler, opened modal", run(BASE_DUMP + [dead]), 1),
        check("must-pass: same component bound", run(BASE_DUMP + [dead.replace("\t0\t0\t0\t0", "\t0\t1\t0\t0")]), 0),
        check("must-pass: interface never opened and nothing bound in it",
              run(BASE_DUMP + [comp(102, 1, "unopened:x", "Buy", "1")]), 0),
        check("must-pass: unbound Close on the modal path", run(BASE_DUMP + [comp(100, 4, "testmodal:x", "Close", "1")]), 0),
        check("must-fail: unbound Close on an overlay", run(BASE_DUMP + [comp(101, 4, "testover:x", "Close", "1")]), 1),
        check("must-fail: ifSetEvents-only dynamic component, no handler",
              run(BASE_DUMP + [comp(100, 5, "testmodal:dyn", "", "")]), 1),
        check("must-fail: list-loop ifSetEvents target, no handler",
              run(BASE_DUMP + [comp(101, 6, "testover:tab2", "", "")]), 1),
        check("must-fail: a sub-op handler alone is not a button handler",
              run(BASE_DUMP + [comp(101, 7, "testover:sub", "Rub", "1", subop=1)]), 1),
        check("must-fail: if1 button, no handler", run(BASE_DUMP + [comp(100, 8, "testmodal:if1", "", "", v3=0, buttontype=1)]), 1),
        check("must-fail: unparsable ifSetEvents counts as transmitted (check 1)",
              run(BASE_DUMP + [comp(100, 9, "testmodal:cooked", "", "")],
                  kt_extra="ifSetEvents(TestComponents.cooked, 0..3, *events)"), 1),
        # check 2
        check("must-fail: bound modal component with no op enabled (tanning class)",
              run(BASE_DUMP + [comp(100, 10, "testmodal:noev", "Tan", "", modal=1)]), 1),
        check("must-pass: bound modal component enabled by ifSetEvents",
              run(BASE_DUMP + [comp(100, 5, "testmodal:dyn", "", "", modal=1)]), 0),
        check("must-fail: enabled only by an unparsable ifSetEvents (check 2)",
              run(BASE_DUMP + [comp(100, 9, "testmodal:cooked", "", "", modal=1)],
                  kt_extra="ifSetEvents(TestComponents.cooked, 0..3, *events)"), 1),
        check("must-pass: bound if1 button needs no events",
              run(BASE_DUMP + [comp(100, 11, "testmodal:if1b", "", "", modal=1, v3=0, buttontype=1)]), 0),
        check("must-pass: bound overlay component without events (check 2 is modal only)",
              run(BASE_DUMP + [comp(101, 12, "testover:noev", "Go", "", overlay=1)]), 0),
        # check 3
        check("must-fail: cs2 arg count mismatch (ESC-191 class)", run(cs2=cs2_out(mism)), 1),
        check("must-pass: baselined cs2 row (other script)", run(cs2=cs2_out(unver), baseline=bl(tuple(uk) + ("other_script",))), 0),
        check("must-pass: baselined cs2 row survives a line move (key hashes the call text)",
              run(cs2=cs2_out(unver.replace("T.kt:18", "T.kt:19")), baseline=bl(tuple(uk) + ("other_script",))), 0),
        check("must-fail: a new UNVERIFIED call", run(cs2=cs2_out(unver)), 1),
        check("must-pass: the boot fixture interface is ignored",
              run(BASE_DUMP + [comp(2, 6, "rangingguild_ticketexchange:value", "*", "1", overlay=1),
                               comp(2, 7, "rangingguild_ticketexchange:1", "*", "1")]), 0),
        # inputs
        check("must-fail: missing dump (exit 2)", run(missing_dump=True), 2),
        check("must-fail: empty dump (exit 2)", run(dump=[]), 2),
        check("must-fail: dump with nothing bound (exit 2)", run(dump=[comp(100, 1, "testmodal:ok", "Select", "1")]), 2),
        check("must-fail: missing cache (exit 2)", run(cache="missing"), 2),
        check("must-fail: cs2 check printed no calls (exit 2)", run(cs2="cs2_args_check: skipping\n"), 2),
        # historic + lists
        check("must-fail: ESC-61 key masked by the baseline",
              run(baseline=bl(("handler", "autocast:spells", "op1", "", ""))), 1),
        check("must-fail: ESC-70 key masked by an allow row",
              run(allow=DEFAULT_ALLOW + "handler\tpoh_options:build_mode_on\t*\t*\tx\n"), 1),
        check("must-fail: ESC-191 examine_item mismatch masked by the baseline",
              run(cs2=cs2_out(mism_moved), baseline=bl(tuple(mk) + ("examine_item",)))
              if mk else (1, "no key"), 1),
        check("must-fail: ESC-61 interface not server-opened",
              run(dump=[r for r in BASE_DUMP if "autocast" not in r] + [comp(103, 2, "autocast:spells", "", "")]), 1),
        check("must-pass: ESC-41 bankmain:search unbound but allow-listed (client-handled)", run(), 0),
        check("must-fail: ESC-41 would be NEW without its allow row", run(allow=""), 1),
        check("must-fail: allow list over 20%",
              run(BASE_DUMP + [dead], allow="handler\ttestmodal:*\t*\t*\tx\nhandler\tbankmain:search\t*\t*\tx\n"), 1),
        check("must-pass: allow under 20% (1 of 9 rows: the clean world)", run(), 0),
    ]
    print(f"INTERFACE-LINT-FIXTURES cases={len(results)} passed={sum(results)}")
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
