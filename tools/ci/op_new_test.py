"""Cases for op_new.py, no game cache needed. Run: python op_new_test.py"""
import json
import os
import subprocess
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import op_new as o  # noqa: E402

bad = []
cases = []


def want(name, cond):
    print(("ok   " if cond else "FAIL ") + name)
    cases.append(name)
    if not cond:
        bad.append(name)


def row(name, i, op, label, n=1, kind="loc"):
    return "\t".join((kind, str(i), op, label)), {"name": name, "id": str(i), "kind": kind, "op": op, "label": label,
                                                  "n": n, "at": "1,2,0"}


def S(*rows, unread=()):
    return {"rows": dict(rows), "unread": list(unread)}


OLD = row("tree", 10041, "op2", "Talk to", 3)
PEEK = row("crevice", 535, "op2", "Peek")
NONE = ({}, {})
want("the Thermy case is RED and names the option",
     (lambda r: r[0] is False and "crevice (535) op2 'Peek'" in r[1])(o.judge(S(OLD), S(OLD, PEEK), {}, {}, set())))
want("nothing new is ok", o.judge(S(OLD), S(OLD), {}, {}, set())[0] is True)
want("an empty scan is RED", o.judge(S(), S(OLD), {}, {}, set())[0] is False and o.judge(S(OLD), S(), {}, {}, set())[0] is False)
want("an option on the repo's allow list is ok", o.judge(S(OLD), S(OLD, PEEK), {}, {}, {("loc", "535", "op2", "Peek")})[0])
K = ("loc", "535", "op2", "Peek")
want("an option already on the repo's gap list for that square is ok", o.judge(S(OLD), S(OLD, PEEK), {K: {"0"}}, {K: {"0"}}, set())[0])
want("... but not for another square", o.judge(S(OLD), S(OLD, PEEK), {K: {"9"}}, {K: {"9"}}, set())[0] is False)
MORE = row("tree", 10041, "op2", "Talk to", 5)
T = ("loc", "10041", "op2", "Talk to")
want("a known gap in more places is RED", o.judge(S(OLD), S(MORE), {T: {"1"}}, {T: {"1"}}, set())[0] is False)
want("... ok when the repo's gap list grew with it", o.judge(S(OLD), S(MORE), {T: {"1"}}, {T: {"1", "2"}}, set())[0])
want("more places of an option the running server never listed is ok (a sweep)", o.judge(S(OLD), S(MORE), {}, {}, set())[0])
COND = row("crevice", 535, "op2?", "Peek")
want("a conditional option counts too", o.judge(S(OLD), S(OLD, COND), {}, {}, set())[0] is False)
want("a boss option the scan can't place is RED", o.judge(S(OLD), S(OLD, unread=["x"]), {}, {}, set())[0] is False)
want("... ok when main has it as well", o.judge(S(OLD, unread=["x"]), S(OLD, unread=["x"]), {}, {}, set())[0])

ALL = {"Entry", "Peek", "Exit", "Heal"}
FULL = ({"area": [[1, 2, 0], [3, 4, 0]], "entry": {"kind": "loc_op", "target": ["a", "b"], "op": "Enter", "peek": "Peek", "peek_npc": "n",
                               "peek_npc_op": "Listen"},
                     "exit": {"kind": "loc_op", "target": "c", "op": ["Cross", "Quick-escape"], "land": [1, 2, 0]},
                     "heal": {"target": "d", "op": "Eat"}})
A = o.arena_options(FULL, ALL)
want("arena options", sorted(A) == sorted([("loc", "a", "Enter"), ("loc", "a", "Peek"), ("loc", "b", "Enter"),
     ("loc", "b", "Peek"), ("npc", "n", "Listen"), ("loc", "c", "Cross"), ("loc", "c", "Quick-escape"), ("loc", "d", "Eat")]))
want("no loc_op, no option", o.arena_options({"area": [1], "entry": {"kind": "dig", "target": "a", "op": "Enter"}}, ALL) == [])
want("an arena without an area binds nothing", o.arena_options({k: v for k, v in FULL.items() if k != "area"}, ALL) == [])
for part, gone in (("Entry", {"Enter"}), ("Peek", {"Peek", "Listen"}), ("Exit", {"Cross", "Quick-escape"}), ("Heal", {"Eat"})):
    want(f"code that doesn't bind {part}: only its options are unhandled",
         {x[2] for x in A} - {x[2] for x in o.arena_options(FULL, ALL - {part})} == gone)
want("an exit without a landing tile binds nothing", o.arena_options({"area": [1], "exit": {"kind": "loc_op", "target": "c", "op": "x"}}, ALL) == [])
want("an unknown arena part is not taken for handled", o.arena_options({"area": [1], "search": {"target": "a", "op": "Search"}}, ALL) == [])
# notices (#1530 item 8, BossArena.bindNotices): exactly one of say and scoreboard binds `op` on `loc`.
NOTE = {"area": [1], "notices": [{"loc": "t", "op": "Read", "scoreboard": "x_scoreboard"}, {"loc": "s", "op": "Inspect", "say": "Old."}]}
NA = ALL | {"Notices"}
want("notices: each one's option, scoreboard or say", sorted(o.arena_options(NOTE, NA)) == [("loc", "s", "Inspect"), ("loc", "t", "Read")])
want("notices: code that doesn't bind them binds none", o.arena_options(NOTE, ALL) == [])
want("notices: without an area, none (only arenas bind them)", o.arena_options({"notices": NOTE["notices"]}, NA) == [])
for wrong, why in (({"loc": "t", "op": "Read"}, "neither say nor scoreboard"),
                 ({"loc": "t", "op": "Read", "say": "a", "scoreboard": "b"}, "both say and scoreboard"),
                 ({"loc": ["t", "u"], "op": "Read", "say": "a"}, "a list of locs"), ({"loc": "t", "op": ["Read"], "say": "a"}, "a list of ops"),
                 ({"op": "Read", "say": "a"}, "no loc"), ("t", "not a table"), ({"loc": "t", "op": "Read", "say": 1}, "say not text")):
    want(f"notices must-fail: {why} binds nothing (the boot refuses it)", o.arena_options({"area": [1], "notices": [wrong]}, NA) == [])
want("notices: a notices value that is not a list binds nothing", o.arena_options({"area": [1], "notices": {"loc": "t"}}, NA) == [])

want("comments go, code and links stay", o.code_only("a // b\n/* c\n*/ d \"http://x\"").split() == ["a", "d", '"http://x"'])


def tree(root, change=lambda t: t):
    text = {
        0: 'for (type in locTypes.values) {\nif (!label.equals("Pray-at", ignoreCase = true)) x\nbind(type, index + 1)\n}',
        1: 'for ((web, slashed) in WaLocs.webs) onLocOpLabel(locTypes, web, "Slash") { }\nfind("web1") to find("cut1"),\nfind("other")',
        2: 'for ((npc, tier) in TanningNpcs.tiers) {\nonOpNpc3(npc) { open(tier, npc) }\n}\nprivate val eodan = find("eodan")',
    }
    for i, s in enumerate(o.SWEEPS):
        p = os.path.join(root, s[0])
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w", encoding="utf-8") as f:
            f.write(change(text[i]))


with tempfile.TemporaryDirectory() as d:
    want("no sweep files, no sweeps", o.sweeps(d) == [])
    tree(d)
    f = o.sweeps(d)
    want("all sweeps found", len(f) == len(o.SWEEPS))
    want("altar: by option, any object", o.swept("loc", "altar (1)", "Pray-at", f) and not o.swept("npc", "altar (1)", "Pray-at", f))
    want("web: only the listed ones", o.swept("loc", "web1 (2)", "Slash", f) and not o.swept("loc", "cut1 (3)", "Slash", f)
         and not o.swept("loc", "other (4)", "Slash", f))
    want("web: only its own option", not o.swept("loc", "web1 (2)", "Peek", f))
    want("tanner", o.swept("npc", "eodan (5)", "Tan-hides", f) and not o.swept("npc", "eodan (5)", "Talk-to", f))
    tree(d, lambda t: "\n".join("// " + x for x in t.split("\n")))
    want("a commented-out sweep counts for nothing", o.sweeps(d) == [])
    tree(d, lambda t: t.replace("in locTypes.values", "in mine").replace("webs)", "few)").replace("tiers)", "few)"))
    want("a changed sweep counts for nothing", o.sweeps(d) == [])

with tempfile.TemporaryDirectory() as d:
    want("no BossArena.kt, no parts", o.arena_parts(d) == set())
    p = os.path.join(d, o.ARENA)
    os.makedirs(os.path.dirname(p))

    def arena(calls, funs):
        with open(p, "w", encoding="utf-8") as f:
            f.write("for (spec in arenas) {\n" + "".join(f"  {c}\n" for c in calls) + "}\n"
                    + "".join(f"private fun ScriptContext.bind{x}(spec: BossSpec) {{\n}}\n" for x in funs))
        return o.arena_parts(d)

    want("a part counts with its call and its function", arena(["bindEntry(spec)", "bindPeek(spec)"], ["Entry", "Peek"]) == {"Entry", "Peek"})
    want("the function alone is not enough", arena(["bindEntry(spec)"], ["Entry", "Peek"]) == {"Entry"})
    want("a commented-out call is not enough", arena(["bindEntry(spec)", "// bindPeek(spec)"], ["Entry", "Peek"]) == {"Entry"})
    want("the call alone is not enough", arena(["bindPeek(spec)"], []) == set())
    want("notices count with their call and function", arena(["bindNotices(spec)"], ["Notices"]) == {"Notices"}
         and arena(["// bindNotices(spec)"], ["Notices"]) == set())
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", o.ARENA), encoding="utf-8") as f:
        real = f.read()
    with open(p, "w", encoding="utf-8") as f:
        f.write(real)
    want("the real BossArena.kt binds all five parts", o.arena_parts(d) == {"Entry", "Peek", "Exit", "Heal", "Notices"})

KOTLIN = {
    "Agility.kt": """class Agility {
    override fun ScriptContext.startup() {
        // why
        for (x in AgilityData.shortcuts) register(x)
    }
    private fun ScriptContext.register(name: String) { onOpLoc1(name) }
    private suspend fun ProtectedAccess.obstacle(rows: Int) { mes("a") }
}""",
    "AgilityData.kt": "class Shortcut\nprivate val parsed: Parsed by lazy { load() }\nprivate fun load(): Parsed { split() }\n",
    "AgilityConfigs.kt": "object AgilityLocs : LocReferences() { find(it) }\nobject AgilityQuestVarps : VarpReferences() { find(it) }\n",
}
ROWS = ["# shortcut\tnote", "", "\t".join(["course", "k", "Title", "1", "2", "-"]),
        "\t".join(["obstacle", "k", "1", "log,net", "5", "1", "walk", "a", "2", "1,2,0", "-"]),
        "\t".join(["shortcut", "floor", "63", "0", "a", "2", "1,2,0", "3,4,0"]), "#shortcut\toff\t1"]
REAL = o.AGILITY_CODE
want("three pieces of agility code, each with a real fingerprint",
     [x[0] for x in REAL] == list(KOTLIN) and all(len(k) >= 1 and all(len(f) == 16 and int(f, 16) for f in k) for *_, k in REAL))
o.AGILITY_CODE = [(n, s, e, {o.fingerprint(KOTLIN[n], s, e)}) for n, s, e, _ in REAL]


def write(root, path, text):
    p = os.path.join(root, path)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8", newline="") as f:
        f.write(text)


def agility(root, rows=ROWS, **changed):
    for n, text in KOTLIN.items():
        old, new = changed.get(n[:-3], ("", ""))
        assert old in text, old
        write(root, o.AGILITY + n, text.replace(old, new, 1) if old else text)
    write(root, o.AGILITY_TSV, "\n".join(rows) + "\n")
    return o.agility_locs(root)


with tempfile.TemporaryDirectory() as d:
    want("no agility files, no agility options", o.agility_locs(d) == ([], []))
    want("agility rows, not comments or courses", agility(d) == (["floor", "log", "net"], []))
    want("Windows line ends read the same", agility(d, [x + "\r" for x in ROWS]) == (["floor", "log", "net"], []))
    want("a comment or spacing changes nothing", agility(d, Agility=("// why", "// because\n\n"))[1] == [])
    want("code outside the binding changes nothing", agility(d, Agility=('mes("a")', 'mes("b")'))[1] == []
         and agility(d, AgilityData=("class Shortcut", "class Other"))[1] == [])
    for name, change in (
        ("a skip in the loop", {"Agility": ("register(x)", 'if (x == "y") continue else register(x)')}),
        ("a return at the top", {"Agility": ("startup() {", "startup() { return")}),
        ("another slot in register", {"Agility": ("onOpLoc1", "onOpLoc2")}),
        ("startup no longer an override", {"Agility": ("override fun", "fun")}),
        ("the binding commented out", {"Agility": ("for (x", "// for (x")}),
        ("a filter in the loader", {"AgilityData": ("split()", "split().take(1)")}),
        ("another name map", {"AgilityConfigs": ("find(it)", "find(other)")}),
    ):
        got = agility(d, **change)
        want(f"{name}: nothing counts and it says so", got[0] == [] and len(got[1]) == 1 and "changed" in got[1][0])
    for name, text in (("a short row", "shortcut\tzz"), ("an unknown row", "ladder\tzz\t1"), ("an indented row", " shortcut\tzz")):
        got = agility(d, ROWS + [text])
        want(f"{name}: nothing counts and it says so", got[0] == [] and len(got[1]) == 1 and "row" in got[1][0])
    want("odd line marks inside a comment start no row", agility(d, ROWS + ["# a\u2028shortcut\tzz", "# a\x0cshortcut\tzz"])[1] == [])
    agility(d)
    os.remove(os.path.join(d, o.AGILITY + "AgilityConfigs.kt"))
    want("a missing code file: nothing counts and it says so", (lambda r: r[0] == [] and len(r[1]) == 1)(o.agility_locs(d)))
want("only the first option that isn't Examine", o.first_slot([None, "examine", "Jump-over", "Peek", None]) == 3)
want("no option, no slot", o.first_slot([None, "Examine"]) is None and o.first_slot([None] * 5 + ["x"]) is None)

# The whole scan() on a tiny repo: a stand-in op_coverage.py that lists every option nobody bound, as the real one does.
FAKE = """
TYPES = {"loc": {1: {"ops": [None, "Jump-over", "Peek"]}, 2: {"ops": ["Cross"]}, 3: {"ops": [None, "Examine"]}, 4: {"ops": ["Open"]},
                 5: {"ops": ["Read"]}, 6: {"ops": [None], "kids": [5]}}, "npc": {}}
SYMS = {"loc": {"floor": 1, "log": 2, "blank": 3, "door": 4, "tablet": 5, "shrine": 6}, "npc": {}}
PLACED = []
class B:
    def __init__(self): self.got = set()
    def add(self, kind, key, slot, source): self.got.add((key, slot))
def slot_of(types, kind, tid, label):
    ops = types[kind][tid]["ops"]
    return next((i + 1 for i, x in enumerate(ops) if x == label), None)
def children(types, t): return t.get("kids", [])
def load_map(cache): return PLACED, 1
def scan_specs(b, resolver, types, syms): return 0
def main(args):
    b = B()
    load_map(None)
    scan_specs(b, None, TYPES, SYMS)
    names = {i: n for n, i in SYMS["loc"].items()}
    with open(args[args.index("--tsv") + 1], "w", encoding="utf-8") as f:
        f.write("head\\n")
        for i, t in TYPES["loc"].items():
            for s, op in enumerate(t["ops"], 1):
                if op and op != "Examine" and (("loc", i), s) not in b.got:
                    f.write("\\t".join(("loc", f"{names[i]} ({i})", f"op{s}", op, "1", "1,2,0", "")) + "\\n")
    return 0
"""


def whole(*locs, spec=None, placed="[]", fake=FAKE, **changed):
    with tempfile.TemporaryDirectory() as d:
        write(d, "tools/quest-check/op_coverage.py", fake.replace("PLACED = []", f"PLACED = {placed}"))
        agility(d, ["\t".join(["shortcut", x, "63", "0", "a", "2", "1,2,0", "3,4,0"]) for x in locs], **changed)
        if spec is not None:
            write(d, os.path.join(o.SPECS, "boss.toml"), spec)
            write(d, o.ARENA, "for (spec in arenas) {\n  bindNotices(spec)\n}\n"
                  "private fun ScriptContext.bindNotices(spec: BossSpec) {\n}\n")
        sys.modules.pop("op_coverage", None)
        keep = list(sys.path)
        try:
            o.scan(d, d, os.path.join(d, "out.json"))
        finally:
            sys.path[:] = keep
        with open(os.path.join(d, "out.json"), encoding="utf-8") as f:
            r = json.load(f)
    return sorted((x["name"], x["op"]) for x in r["rows"].values()), r["unread"]


want("scan: only the first option of the agility objects is bound", whole("floor", "log") == (
    [("door", "op1"), ("floor", "op3"), ("tablet", "op1")], []))
want("scan: an object without an option is reported", (lambda r: len(r[1]) == 1 and "blank" in r[1][0])(whole("blank")))
want("scan: an unknown object is reported", (lambda r: len(r[1]) == 1 and "nosuch" in r[1][0])(whole("nosuch")))
want("scan: changed code binds nothing and is reported", (lambda r: len(r[0]) == 5 and len(r[1]) == 1)(
    whole("floor", "log", Agility=("onOpLoc1", "onOpLoc2"))))
# notices: the loc must stand in its arena (or NEAR tiles round it), on its level; `say` must have words.
TAB = '[arena]\narea = [[100, 200], [110, 210], 0]\nnotices = [{loc = "%s", op = "Read", say = "%s"}]\n'
IN, EDGE, FAR = '[("loc", 5, 105, 205, 0, 10)]', '[("loc", 5, 113, 197, 0, 10)]', '[("loc", 5, 114, 205, 0, 10)]'


def tablet(placed, loc="tablet", say="Old words."):
    rows, unread = whole(spec=TAB % (loc, say), placed=placed)
    return ("tablet", "op1") not in rows and not unread, rows, unread


want("notices (scan): a tablet placed in the arena is bound", tablet(IN)[0])
want("notices (scan): ... and one NEAR tiles outside each side too", tablet(EDGE)[0])
for placed, why in ((FAR, f"{o.NEAR + 1} tiles outside"), ('[("loc", 5, 105, 214, 0, 10)]', f"{o.NEAR + 1} tiles north"),
                    ('[("loc", 5, 105, 196, 0, 10)]', f"{o.NEAR + 1} tiles south"),
                    ('[("loc", 5, 105, 205, 1, 10)]', "on another level"),
                    ("[]", "placed nowhere"), ('[("loc", 4, 105, 205, 0, 10)]', "only another loc in the arena"),
                    ('[("npc", 5, 105, 205, 0, 10)]', "an npc of that id in the arena")):
    ok, rows, unread = tablet(placed)
    want(f"notices must-fail (scan): the tablet {why} stays unbound and is reported",
         not ok and ("tablet", "op1") in rows and any("not placed in its arena" in u for u in unread))
want("notices (scan): a multiloc in the arena whose child is the loc counts", tablet('[("loc", 6, 105, 205, 0, 10)]')[0])
for say in ("", "   "):
    want(f"notices must-fail: say {say!r} binds nothing", o.arena_options({"area": [1], "notices": [
        {"loc": "t", "op": "Read", "say": say}]}, NA) == [] and not tablet(IN, say=say)[0])
want("notices must-fail (scan): an area that is not [[x, z], [x, z], level] places nothing", not whole(
    spec=TAB.replace("[[100, 200], [110, 210], 0]", "[[100, 200], 0]") % ("tablet", "a"), placed=IN)[1] == [])
want("notices must-fail (scan): no map placements read (an op_coverage without load_map) places nothing",
     any("not placed" in u for u in whole(spec=TAB % ("tablet", "a"), placed=IN,
                                          fake=FAKE.replace("    load_map(None)\n", "").replace("def load_map", "def no_map"))[1]))
MANY = [row(f"n{i}", i, "op1", "Go") for i in range(20)]
want("what the check can't read comes first, before a long list", "TEACH" in o.judge(S(OLD), S(OLD, *MANY, unread=["TEACH"]), {}, {}, set())[1])

with tempfile.TemporaryDirectory() as d:
    def call(args, cwd=None, timeout=0):
        return subprocess.CompletedProcess(args, 1, "", "boom")
    want("a scan that fails is RED", (lambda r: r[0] is False and "boom" in r[1])(o.run(d, d, d, d, call)))
print(f"{len(bad)} failed")
print(f"OP-NEW-FIXTURES cases={len(cases)} passed={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
