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


def second_count(text):
    """BossSpecFiles.all read a second way, for the real-file pins below instead of a number set by hand (12-25: a boss
    release then never touches tools/ci). Independent of op_new.spec_keys/raw_list: no regex, no comment stripping,
    line by line on the raw text. From the one line `    public val all: List<String> = listOf(` to the first line
    `        )`, every line must be exactly `            "<name>",` (a-z, 0-9, _). Anything else: None, no count."""
    lines = text.replace("\r\n", "\n").split("\n")
    starts = [i for i, line in enumerate(lines) if line == "    public val all: List<String> = listOf("]
    if len(starts) != 1:
        return None
    names = []
    for line in lines[starts[0] + 1:]:
        if line == "        )":
            return names
        name = line[len('            "'):-len('",')] if line.startswith('            "') and line.endswith('",') else ""
        if not name or any(c not in "abcdefghijklmnopqrstuvwxyz0123456789_" for c in name):
            return None
        names.append(name)
    return None


def counts_agree(reader, second):
    """The pin: the reader under test and the second count name the same keys, in the same order, at least one."""
    return reader is not None and second is not None and len(second) > 0 and list(reader) == list(second)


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
        3: 'for (type in npcTypes.values) {\nif (!name.equals("Fishing spot", ignoreCase = true)) continue\n'
           'if (UNSUPPORTED_SPOTS.any { type.internalName.orEmpty().contains(it) }) continue\n'
           'if (type.internalName.orEmpty().startsWith(CONTEST_SPOT_PREFIX)) continue\n'
           'val method = FishingMethod.resolve(op, ops, type.internalName.orEmpty()) ?: continue\n'
           'registerOp(type, index + 1, method)\n}\n"harpoon" ->\n'
           'if ("big net" in spotOps || internalName.contains("memberfish")) SharkHarpoon\n"big net" -> BigNet',
        4: 'val special = SPECIAL_SPOTS.entries.firstOrNull { internalName.contains(it.key) }\n'
           'if (special != null) {\nreturn special.value[op]\n}\n'
           '"snakeboss_fishingspot" to mapOf("bait" to SacredEel),',
        5: 'for (stash in stashes) {\nval type = locTypes[stash.loc] ?: continue\nif (!isLocOpBound(type, 1)) {\n'
           'onOpLoc1(type) { build(stash) }\n}\nif (!isLocOpBound(type, 2)) {\nonOpLoc2(type) { search(stash) }\n}\n}\n'
           '.filter { it.tier == tier && it.kind == ClueKind.Emote && it.stashLoc != null }\n'
           'out += Stash(loc, tier, bit, byLoc.getValue(loc).outfit, varbit)',
    }
    files = {}  # two sweeps read Fishing.kt: one file holds both texts
    for i, s in enumerate(o.SWEEPS):
        files.setdefault(s[0], []).append(text[i])
    for path, parts in files.items():
        p = os.path.join(root, path)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w", encoding="utf-8") as f:
            f.write(change("\n".join(parts)))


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
    want("fishing: a memberfish spot's Big Net and Harpoon",
         o.swept("npc", "0_19_49_memberfish (14523)", "Big Net", f) and o.swept("npc", "0_19_49_memberfish (14523)", "Harpoon", f))
    want("fishing must-fail: a memberfish spot's other option stays red",
         not any(o.swept("npc", "0_19_49_memberfish (14523)", x, f) for x in ("Net", "Lure", "Bait", "Cage", "Talk-to")))
    want("fishing must-fail: another spot's Big Net or Harpoon stays red (only memberfish is taught)",
         not o.swept("npc", "0_37_59_tuna (5821)", "Big Net", f) and not o.swept("npc", "0_37_59_tuna (5821)", "Harpoon", f))
    want("fishing must-fail: a contest or unsupported spot named memberfish stays red",
         not o.swept("npc", "0_41_53_memberfish (1)", "Harpoon", f) and not o.swept("npc", "tempoross_memberfish (2)", "Harpoon", f))
    want("fishing must-fail: a loc, not an npc, stays red", not o.swept("loc", "0_19_49_memberfish (14523)", "Harpoon", f))
    for gone in ('"big net" -> BigNet', 'internalName.contains("memberfish")) SharkHarpoon', "UNSUPPORTED_SPOTS.any",
                 "startsWith(CONTEST_SPOT_PREFIX)", "registerOp(type, index + 1, method)"):
        tree(d, lambda t: t.replace(gone, "x"))
        want(f"fishing must-fail: without `{gone}` the sweep counts for nothing",
             not o.swept("npc", "0_19_49_memberfish (14523)", "Harpoon", o.sweeps(d)))
    tree(d)
    f = o.sweeps(d)
    want("sacred eels: Zul-Andra's spot's Bait", o.swept("npc", "snakeboss_fishingspot (6488)", "Bait", f))
    want("sacred eels must-fail: its other options stay red",
         not any(o.swept("npc", "snakeboss_fishingspot (6488)", x, f) for x in ("Net", "Harpoon", "Lure", "Talk-to")))
    want("sacred eels must-fail: another spot's Bait stays red (only that spot is taught)",
         not o.swept("npc", "0_37_59_tuna (5821)", "Bait", f) and not o.swept("npc", "snakeboss_fishingspot_2 (1)", "Bait", f))
    want("sacred eels must-fail: a loc, not an npc, stays red", not o.swept("loc", "snakeboss_fishingspot (6488)", "Bait", f))
    for gone in ('"snakeboss_fishingspot" to mapOf("bait" to SacredEel)', "return special.value[op]",
                 "SPECIAL_SPOTS.entries.firstOrNull", "registerOp(type, index + 1, method)"):
        tree(d, lambda t: t.replace(gone, "x"))
        want(f"sacred eels must-fail: without `{gone}` the sweep counts for nothing",
             not o.swept("npc", "snakeboss_fishingspot (6488)", "Bait", o.sweeps(d)))
    tree(d)
    f = o.sweeps(d)
    want("stash: hh_master002's Build and Search", o.swept("loc", "hh_master002 (29041)", "Build", f)
         and o.swept("loc", "hh_master002 (29041)", "Search", f))
    want("stash must-fail: its other options stay red", not o.swept("loc", "hh_master002 (29041)", "Open", f))
    want("stash must-fail: another unit stays red (only that unit is taught)",
         not o.swept("loc", "hh_master001 (29040)", "Build", f) and not o.swept("loc", "hh_master0021 (1)", "Build", f))
    want("stash must-fail: an npc, not a loc, stays red", not o.swept("npc", "hh_master002 (29041)", "Build", f))
    for gone in ("onOpLoc1(type) { build(stash) }", "onOpLoc2(type) { search(stash) }", "it.kind == ClueKind.Emote",
                 "for (stash in stashes) {", "out += Stash("):
        tree(d, lambda t: t.replace(gone, "x"))
        want(f"stash must-fail: without `{gone}` the sweep counts for nothing",
             not o.swept("loc", "hh_master002 (29041)", "Build", o.sweeps(d)))
    tree(d, lambda t: "\n".join("// " + x for x in t.split("\n")))
    want("a commented-out sweep counts for nothing", o.sweeps(d) == [])
    tree(d, lambda t: t.replace("in locTypes.values", "in mine").replace("webs)", "few)").replace("tiers)", "few)")
         .replace("in npcTypes.values", "in mine").replace("in stashes", "in mine")
         .replace("special.value[op]", "special.other"))
    want("a changed sweep counts for nothing", o.sweeps(d) == [])

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
want("real Fishing.kt: the fishing sweep is read and holds (a new shape: read the code, then teach the marks)",
     o.swept("npc", "0_19_49_memberfish (1)", "Harpoon", o.sweeps(ROOT)))
want("real Fishing.kt: the sacred eel sweep is read and holds", o.swept("npc", "snakeboss_fishingspot (1)", "Bait", o.sweeps(ROOT)))
want("real StashScript.kt: the stash sweep is read and holds", o.swept("loc", "hh_master002 (1)", "Search", o.sweeps(ROOT)))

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
    def __init__(self): self.got, self.by = set(), {}
    def add(self, kind, key, slot, source): self.got.add((key, slot))
    def any_type(self, kind, tid, level="type"): return False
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


def spec_kt(keys):
    return ("package x\n\n/** Every boss spec file. */\npublic object BossSpecFiles {\n    public val all: List<String> = listOf(\n"
            + "".join(f'            "{k}",\n' for k in keys) + "        )\n\n    public val quest: List<String> =\n"
            "        listOf(\n            \"flambeed\",\n        )\n}\n")


def whole(*locs, spec=None, placed="[]", fake=FAKE, files=None, keys=("boss",), calls=("Notices",), places=None, kt=None,
          **changed):
    with tempfile.TemporaryDirectory() as d:
        write(d, "tools/quest-check/op_coverage.py", fake.replace("PLACED = []", f"PLACED = {placed}"))
        agility(d, ["\t".join(["shortcut", x, "63", "0", "a", "2", "1,2,0", "3,4,0"]) for x in locs], **changed)
        if places is not None:
            write(d, "tools/ci/" + o.PLACES, places)
        if spec is not None or files:
            for name, text in (files or {"boss": spec}).items():
                write(d, os.path.join(o.SPECS, name + ".toml"), text)
            write(d, o.SPEC_KT, spec_kt(keys) if kt is None else kt)
            write(d, o.ARENA, "for (spec in arenas) {\n" + "".join(f"  bind{c}(spec)\n" for c in calls) + "}\n"
                  + "".join(f"private fun ScriptContext.bind{c}(spec: BossSpec) {{\n}}\n" for c in calls))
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
    rows, unread = whole(spec=TAB % (loc, json.dumps(say)[1:-1]), placed=placed)  # TOML takes JSON's \uXXXX escapes
    return ("tablet", "op1") not in rows and not unread, rows, unread


want("notices (scan): a tablet placed in the arena is bound", tablet(IN)[0])
want("notices (scan): ... and one NEAR tiles outside each side too", tablet(EDGE)[0])
for placed, why, said in ((FAR, f"{o.NEAR + 1} tiles east", "away from its arena"),
                          ('[("loc", 5, 105, 214, 0, 10)]', f"{o.NEAR + 1} tiles north", "away from its arena"),
                          ('[("loc", 5, 105, 196, 0, 10)]', f"{o.NEAR + 1} tiles south", "away from its arena"),
                          ('[("loc", 5, 96, 205, 0, 10)]', f"{o.NEAR + 1} tiles west", "away from its arena"),
                          ('[("loc", 5, 105, 205, 1, 10)]', "on another level", "away from its arena"),
                          ("[]", "placed nowhere", "not placed in its arena"),
                          ('[("loc", 4, 105, 205, 0, 10)]', "only another loc in the arena", "not placed in its arena"),
                          ('[("npc", 5, 105, 205, 0, 10)]', "an npc of that id in the arena", "not placed in its arena")):
    ok, rows, unread = tablet(placed)
    want(f"notices must-fail (scan): the tablet {why} stays unbound and is reported",
         not ok and ("tablet", "op1") in rows and any(said in u for u in unread))
want("notices (scan): a multiloc in the arena whose child is the loc counts", tablet('[("loc", 6, 105, 205, 0, 10)]')[0])
# N3 (12-24 review): the game binds the loc TYPE; one placement by the arena must not cover the type anywhere else.
for placed, why in (('[("loc", 5, 105, 205, 0, 10), ("loc", 5, 900, 900, 0, 10)]', "in the arena and far away"),
                    ('[("loc", 5, 105, 205, 0, 10), ("loc", 6, 900, 900, 0, 10)]', "in the arena, and a multiloc with it far away"),
                    ('[("loc", 6, 105, 205, 0, 10), ("loc", 5, 105, 205, 2, 10)]', "a child in the arena, itself on another level")):
    ok, rows, unread = tablet(placed)
    want(f"notices must-fail (scan, N3): the tablet {why}: stays unbound, says where",
         not ok and ("tablet", "op1") in rows and any("away from its arena" in u for u in unread))
for say in ("", "   ", "\t", "\u00a0", "\u200b", "\ufeff", "\u2060", "\u00ad", "\x00", "<col=ff0000></col>", "<br>", "\x85", "\x1f"):
    want(f"notices must-fail: say {say!r} binds nothing", o.arena_options({"area": [1], "notices": [
        {"loc": "t", "op": "Read", "say": say}]}, NA) == [] and not tablet(IN, say=say)[0])
for say in ("a", "0", "<col=ff0000>Hi</col>", "Ça"):
    want(f"notices: say {say!r} has words", o.has_words(say) and tablet(IN, say=say)[0])
for area, why in (("[[100, 200], 0]", "one corner"), ("[[100, 200], [110, 210]]", "no level"),
                  ("[[100, 200, 0], [110, 210, 1], \"x\"]", "corners on two levels"), ("[[100], [110, 210], 0]", "a corner without z"),
                  ("\"x\"", "not a list")):
    want(f"notices must-fail (scan): area {why} places nothing and is reported", (lambda r: ("tablet", "op1") in r[0]
         and any("is not one the game reads" in u for u in r[1]))(whole(spec=TAB.replace("[[100, 200], [110, 210], 0]", area)
                                                                         % ("tablet", "a"), placed=IN)))
# the game's own area forms (BossSpec.kt coord): corners [x, z, level] with no number at [2]; a level that is no number
for area in ("[[100, 200, 0], [110, 210, 0], \"x\"]", "[[100, 200, 0], [110, 210, 0], true]", "[[100.0, 200], [110, 210], 0]"):
    want(f"notices (scan): the game reads area {area}", (lambda r: ("tablet", "op1") not in r[0] and not r[1])(
        whole(spec=TAB.replace("[[100, 200], [110, 210], 0]", area) % ("tablet", "a"), placed=IN)))
want("game_area: level 'x' or true is no number (the corner's, else 0); a level-1 area by its corners",
     o.game_area([[1, 2], [3, 4], "0"]) == ((1, 2), (3, 4), 0) and o.game_area([[1, 2, 1], [3, 4, 1], True]) == ((1, 2), (3, 4), 1)
     and o.game_area([[3, 4], [1, 2], 2]) == ((1, 2), (3, 4), 2))

# N1 (12-24 review): the game binds the FIRST binder of a loc option (BossArena.kt isLocOpBound), across specs in
# BossSpecFiles.all's order: a blank notice first leaves the option saying nothing, whatever comes after.
TWO = ('[arena]\narea = [[100, 200], [110, 210], 0]\nnotices = [{loc = "tablet", op = "Read", say = "%s"}, '
       '{loc = "tablet", op = "%s", say = "%s"}]\n')
for text, why in ((TWO % ("", "Read", "Old words."), "a blank notice, then a worded one, same option"),
                  (TWO % ("", "READ", "Old words."), "... the second with the label in another case"),
                  (TWO % ("\u200b", "Read", "Old words."), "... the first only a zero-width space")):
    r = whole(spec=text, placed=IN)
    want(f"notices must-fail (N1): {why}: unbound, said why", ("tablet", "op1") in r[0] and any("says nothing" in u for u in r[1]))
want("notices (N1): a worded notice first, a blank one after: bound (the first wins)",
     (lambda r: ("tablet", "op1") not in r[0] and not r[1])(whole(spec=TWO % ("Old words.", "Read", ""), placed=IN)))
BLANK, WORDS = TAB % ("tablet", ""), TAB % ("tablet", "Old words.")
want("notices must-fail (N1): across two files, the game's order (BossSpecFiles.all), not the file names: blank first",
     (lambda r: ("tablet", "op1") in r[0] and any("zeta.toml" in u and "says nothing" in u for u in r[1]))(
         whole(files={"zeta": BLANK, "alpha": WORDS}, keys=("zeta", "alpha"), placed=IN)))
want("notices (N1): ... the same two files, worded first in the game's order: bound",
     (lambda r: ("tablet", "op1") not in r[0] and not r[1])(whole(files={"zeta": BLANK, "alpha": WORDS}, keys=("alpha", "zeta"), placed=IN)))


def binds(specs, parts=NA | {"Notices"}, ops=None, placed=(), kids=None, has_map=True, ids=None, places=None):
    """game_binds on made-up types: ops {name: [labels]} (ids in order from 1)."""
    ops = ops or {"tablet": ["Read"], "door": ["Enter", "Read"], "n": ["Listen"]}
    tid = {n: i for i, n in enumerate(ops, 1)}
    got = o.game_binds([(f"{k}.toml", a) for k, a in specs], parts,
                       lambda kind, name, label: (lambda s: (tid[name], s) if s else None)(o.game_slot(ops[name], label)) if name in ops else None,
                       list(placed), lambda i: (kids or {}).get(i, []), has_map, (ids or tid).get, places)
    return got


def places_of(text):
    with tempfile.TemporaryDirectory() as d:
        write(d, "tools/ci/" + o.PLACES, text)
        return o.notice_places(d)


# notice_places_allow.tsv (12-24, manager's call A): a far tile named as a boss's own, guarded, no dead rows.
FAR_TAB = {"area": [[100, 200], [110, 210], 0], "notices": [{"loc": "tablet", "op": "Read", "say": "W."}]}
AT_FAR = [("loc", 1, 105, 221, 0, 10)]  # 11 tiles north of the area
ROW = places_of("# spec\tloc\tx,z,level\twhy\na\ttablet\t105,221,0\tthe boss's own sign\n")
want("notice_places: a row reads as (spec file, loc) -> tile", ROW == ({("a.toml", "tablet"): {(105, 221, 0)}}, []))
want("notice_places must-fail: a far tile with no row is refused", (lambda r: r[0] == [] and "away from" in r[1][0])(
    binds([("a", FAR_TAB)], placed=AT_FAR)))
want("notice_places: the same tile named in a row counts, nothing said", binds([("a", FAR_TAB)], placed=AT_FAR, places=ROW[0])
     == ([("loc", 1, 1, "a.toml")], []))
for rows, why in (({("a.toml", "tablet"): {(105, 222, 0)}}, "a tile off by one"), ({("a.toml", "tablet"): {(105, 221, 1)}}, "another level"),
                  ({("b.toml", "tablet"): {(105, 221, 0)}}, "another spec"), ({("a.toml", "door"): {(105, 221, 0)}}, "another loc")):
    want(f"notice_places must-fail: a row for {why} does not excuse the tile, and is a dead row",
         (lambda r: r[0] == [] and any("away from" in u for u in r[1]) and any("dead row" in u for u in r[1]))(
             binds([("a", FAR_TAB)], placed=AT_FAR, places=rows)))
want("notice_places must-fail: a row naming a tile in the arena (not far: not needed) is a dead row",
     (lambda r: r[0] != [] and any("dead row" in u for u in r[1]))(
         binds([("a", FAR_TAB)], placed=[("loc", 1, 105, 205, 0, 10)], places={("a.toml", "tablet"): {(105, 205, 0)}})))
want("notice_places must-fail: a row whose notice is gone (the spec has none) is a dead row",
     any("dead row" in u for u in binds([("a", {"area": [[100, 200], [110, 210], 0]})], places=ROW[0])[1]))
for text, why in (("a\ttablet\t105,221,0\n", "no why"), ("a\ttablet\t105,221,0\t \n", "a blank why"), ("a\ttablet\t105,221\tw\n", "no level"),
                  ("a tablet 105,221,0 w\n", "spaces, not tabs"), ("A\ttablet\t105,221,0\tw\n", "a spec key in capitals"),
                  ("a\ttablet\tx,221,0\tw\n", "a tile not numbers")):
    want(f"notice_places must-fail: {why}: not read, said so", (lambda r: r[0] == {} and len(r[1]) == 1 and o.PLACES in r[1][0])(places_of(text)))
want("notice_places: no file, no rows", (lambda d: o.notice_places(d) == ({}, []))(tempfile.gettempdir() + "/no-such-op-new-root"))


AREA = [[100, 200], [110, 210], 0]
want("game_binds (N1): an entry binds its option first; a notice on the same option after it changes nothing",
     binds([("a", {"area": AREA, "entry": {"kind": "loc_op", "target": "door", "op": "Read"},
                   "notices": [{"loc": "door", "op": "Read", "say": ""}]})]) == ([("loc", 2, 2, "a.toml")], []))
want("game_binds (N1): a blank notice before the entry's own option: the entry still binds it (entry, then notices)",
     binds([("a", {"area": AREA, "notices": [{"loc": "door", "op": "Enter", "say": ""}],
                   "entry": {"kind": "loc_op", "target": "door", "op": "Enter"}})]) == ([("loc", 2, 1, "a.toml")], []))
want("game_binds (N1): a spec earlier in the game's order takes the option; the later spec's blank notice is skipped",
     binds([("a", {"area": AREA, "notices": [{"loc": "tablet", "op": "Read", "say": "Words."}]}),
            ("b", {"area": AREA, "notices": [{"loc": "tablet", "op": "Read", "say": ""}]})],
           placed=[("loc", 1, 105, 205, 0, 10)]) == ([("loc", 1, 1, "a.toml")], []))
want("game_binds: no map read: a notice counts nowhere, said so",
     (lambda r: r[0] == [] and "not placed" in r[1][0])(binds([("a", {"area": AREA, "notices": [
         {"loc": "tablet", "op": "Read", "say": "Words."}]})], has_map=False)))

# the game's label rule (BossArena.kt: it?.trim().equals(label, ignoreCase = true), first match; 12-24 review P14)
want("game_slot: the cache label trimmed the Kotlin way, case ignored, first match (['Read ', 'Read'] is slot 1)",
     [o.game_slot(*x) for x in ((["Read ", "Read"], "read"), ([None, "\u00a0Read\u00a0"], "Read"), (["Read\x85"], "Read"),
                                 (["\tREAD\n"], "read"), (["Rea"], "Read"), (["Read"], " Read"), ([], "Read"),
                                 (["STRASSE"], "straße"), (["İ"], "i"), (["ß"], "SS"))]
     == [1, 2, None, 1, None, None, None, None, 1, None])
want("kotlin_trim: U+0085 stays (Java takes it for no whitespace), NBSP, U+2028 and U+001F go",
     o.kotlin_trim("\x85a\x85") == "\x85a\x85" and o.kotlin_trim("\u00a0\u2028\x1fa\u3000") == "a")

# N2 (12-24 review): op_new reads only the spec files the game loads: BossSpecFiles.all, in its order.
DRAFT = "# DRAFT\n" + WORDS
want("N2 must-fail: a draft in the folder but not in BossSpecFiles.all binds nothing",
     (lambda r: ("tablet", "op1") in r[0] and not r[1])(whole(files={"boss": "[npc]\n", "zulrah": DRAFT}, keys=("boss",), placed=IN)))
want("N2 must-fail: a quest boss's file (BossSpecFiles.quest, not all) binds nothing",
     (lambda r: ("tablet", "op1") in r[0])(whole(files={"boss": "[npc]\n", "flambeed": WORDS}, keys=("boss",), placed=IN)))
want("N2 must-fail: a draft's entry binds nothing either (main's behaviour until now)",
     (lambda r: ("door", "op1") in r[0])(whole(files={"boss": "[npc]\n", "vorkath": '[arena]\narea = [[1, 2], [3, 4], 0]\n'
                                                      'entry = { kind = "loc_op", target = "door", op = "Open" }\n'},
                                               keys=("boss",), calls=("Entry", "Notices"))))
want("N2: ... and the same entry in a listed file binds (the case above is not dead code)",
     (lambda r: ("door", "op1") not in r[0])(whole(files={"boss": '[arena]\narea = [[1, 2], [3, 4], 0]\n'
                                                      'entry = { kind = "loc_op", target = "door", op = "Open" }\n'},
                                               keys=("boss",), calls=("Entry", "Notices"))))
want("N2: a key of BossSpecFiles.all without its file is reported (the boot fails)",
     any("ghost.toml: in BossSpecFiles.all" in u for u in whole(files={"boss": WORDS}, keys=("boss", "ghost"), placed=IN)[1]))
with tempfile.TemporaryDirectory() as d:
    write(d, o.SPEC_KT, spec_kt(["giant_mole", "brutus"]))
    want("spec_keys: the list, in its order", o.spec_keys(d) == (["giant_mole", "brutus"], None))
    for text, why in (("", "no BossSpecFiles"), (spec_kt(["a"]).replace('"a",', 'NAMES,'), "a name that is not a string"),
                      (spec_kt(["a"]) + spec_kt(["b"]), "two objects"), (spec_kt([]), "an empty list"),
                      (spec_kt(["a"]).replace('"a",', '"a" + "b",'), "an expression")):
        write(d, o.SPEC_KT, text)
        want(f"spec_keys must-fail: {why}: no spec counts, said so", (lambda r: r[0] is None and "BossSpecFiles" in r[1])(o.spec_keys(d)))
    write(d, o.SPEC_KT, spec_kt(["a"]).replace('"a",', '// "z",\n"a",'))
    want("spec_keys: a commented-out key is no key", o.spec_keys(d) == (["a"], None))
    os.remove(os.path.join(d, o.SPEC_KT))
    want("spec_keys: no BossSpec.kt and no specs folder: no bosses, nothing to say", o.spec_keys(d) == ([], None))
    os.makedirs(os.path.join(d, o.SPECS))
    want("spec_keys must-fail: the specs folder without BossSpec.kt", o.spec_keys(d)[0] is None)
    # 12-24 review should-fix 1: anything after listOf(...) makes it another list: unread, never guessed
    for tail, why in ((".filter { it != \"b\" }", "a filter after the list"), (" + listOf(\"c\")", "a second list added"),
                      (".reversed()", "a call on the list"), (" // the bosses", "a trailing comment (12-24 review 4: refused)")):
        write(d, o.SPEC_KT, spec_kt(["a", "b"]).replace("        )\n\n", "        )" + tail + "\n\n"))
        got = o.spec_keys(d)
        if "allowed" in why:
            want(f"spec_keys: {why} after the list reads the list", got == (["a", "b"], None))
        else:
            want(f"spec_keys must-fail: {why}: no spec counts, said so", got[0] is None and "BossSpecFiles" in got[1])
    write(d, o.SPEC_KT, spec_kt(["a", "b"]).replace("\n", "\r\n"))
    want("spec_keys: CRLF line ends read the same", o.spec_keys(d) == (["a", "b"], None))
    # 12-24 op_new review blocker: the same shapes after a line break (the game loads [a], a same-line check read [a, b])
    for tail, why in (("\n        .filter { it != \"b\" }", "a filter on the next line"),
                      ("\n        .minus(\"b\")", ".minus on the next line"), ("\n        .plus(\"c\")", ".plus on the next line"),
                      ("\n        ?.let { it }", "?.let on the next line"), ("\n\n        .filter { true }", "a blank line, then a filter"),
                      (" // why\n        .filter { true }", "a comment, then a filter on the next line"),
                      ("\n        get() = field.drop(1)", "a getter"), ("\n        + listOf(\"c\")", "a second list on the next line"),
                      ("\n        /* note */ .drop(1)", "a block comment, then a call")):
        for eol in ("\n", "\r\n"):
            write(d, o.SPEC_KT, spec_kt(["a", "b"]).replace("        )\n\n", "        )" + tail + "\n\n").replace("\n", eol))
            got = o.spec_keys(d)
            want(f"spec_keys must-fail: {why}{' (CRLF)' if eol != chr(10) else ''}: no spec counts, said so",
                 got[0] is None and "BossSpecFiles" in got[1])
    # 12-24 review 2: accessors that start with an allowed token (the game loads [b], a lax reader read [a, b])
    for tail, why in (("\n        public get() = field.drop(1)", "`public get()`"),
                      ("\n        @Suppress(\"x\") get() = field.drop(1)", "`@Suppress(..) get()`"),
                      ("\n        @JvmName(\"k\")\n        get() = field.drop(1)", "`@JvmName(..)` then `get()` on the next line"),
                      ("\n        private set", "a setter"), ("\n        as List<String>", "a cast"),
                      ("\n        @Foo(bar()) val x = 1", "an annotation with nested arguments (not read)"),
                      ("\n    const fun x() = 1", "`const` without `val`")):
        for eol in ("\n", "\r\n"):
            write(d, o.SPEC_KT, spec_kt(["a", "b"]).replace("        )\n\n", "        )" + tail + "\n\n").replace("\n", eol))
            got = o.spec_keys(d)
            want(f"spec_keys must-fail: {why}{' (CRLF)' if eol != chr(10) else ''}: no spec counts, the line shown",
                 got[0] is None and "BossSpecFiles" in got[1] and tail.strip().split("\n")[0][:20] in got[1])
    # 12-24 review 3: a parser of annotations backtracks into the name (`@Interval` read as `@Inter` + `val`), so no grammar
    # is parsed: after `)`, nothing on its line, then a new line that is `}` or a plain (visibility) val/var/fun/object/class.
    for tail, why in (("\n        @Interval get() = field.drop(1)", "`@Interval get()` (val inside the name)"),
                      ("\n        @get:Interval\n        val x = 1", "`@get:Interval`"), ("\n        @Eval get() = field", "`@Eval get()`"),
                      ("\n        @JsonObject get() = field", "`@JsonObject` (object inside the name)"),
                      ("\n        @Subclass get() = field", "`@Subclass` (class inside the name)"),
                      (" init { }", "`init` on the same line"), (" companion object { }", "`companion` on the same line"),
                      ("\n    @JvmStatic\n    public val q = 1", "an annotated next declaration (a human widens the rule)"),
                      ("\n    private const val X = 1", "`const val` (a wider shape)"), ("\n    companion object {}", "`companion object`"),
                      ("\n    init {}", "`init`"), ("\n    data class C(val a: Int)", "`data class`"), ("\n    interface I", "`interface`"),
                      ("\n    protected val x = 1", "another modifier")):
        for eol in ("\n", "\r\n"):
            write(d, o.SPEC_KT, spec_kt(["a", "b"]).replace("        )\n\n", "        )" + tail + "\n\n").replace("\n", eol))
            got = o.spec_keys(d)
            want(f"spec_keys must-fail: {why}{' (CRLF)' if eol != chr(10) else ''}: no spec counts, the line shown",
                 got[0] is None and "BossSpecFiles" in got[1] and tail.strip().split("\n")[0][:20] in got[1])
    for nxt in ("private val X = 1", "internal var y = 1", "fun z() = 1", "object O {}", "class C", "val v = 2"):
        write(d, o.SPEC_KT, spec_kt(["a", "b"]).replace("        )\n\n    public val quest", f"        )\n\n    {nxt}\n\n    public val quest"))
        want(f"spec_keys: a plain `{nxt}` line after the list reads the list", o.spec_keys(d) == (["a", "b"], None))
    write(d, o.SPEC_KT, spec_kt(["a", "b"]).replace("public val all", "val all"))
    want("spec_keys: no visibility modifier reads the list", o.spec_keys(d) == (["a", "b"], None))
    write(d, o.SPEC_KT, spec_kt(["a", "b"]).replace("public val all", "@JvmField public val all"))
    want("spec_keys must-fail: an annotation on `all` itself is another shape", o.spec_keys(d)[0] is None)
    for eol in ("\n", "\r\n"):
        write(d, o.SPEC_KT, spec_kt(["a", "b"]).replace("        )\n\n    public val quest", "        )\n\n    // the quest bosses\n    /** Kdoc. */\n\n    public val quest").replace(
            '"a",\n', '"a",\n            // between items\n').replace("\n", eol))
        want(f"spec_keys: whole-line `//` comments, a one-line KDoc and blank lines read the list{' (CRLF)' if eol != chr(10) else ''}",
             o.spec_keys(d) == (["a", "b"], None))
    # 12-24 review 4: comment stripping hid real code. Region checks on the RAW text, refused, nothing parsed.
    good = spec_kt(["a", "b"])
    for text, needle, why in (
            (good.replace("        )\n\n    public val quest", '        ) // see /*\n        .filter { it != "b" } // */\n    public val quest'),
             "", "A: `/*` inside a line comment after `)` swallows `.filter`"),
            (good.replace('"b",\n', '"b", // see /*\n').replace("        )\n\n", "        )\n        .filter { it != \"b\" } // */\n\n"),
             "", "A: `/*` inside a trailing item comment"),
            (good.replace("        )\n\n", '        ) // why\r        .filter { it != "b" }\n\n'), "lone CR", "B: a lone CR ends the `)` line's comment"),
            (good.replace("        )\n\n", "        )\n    // x\r        get() = field.drop(1)\n\n"), "lone CR", "B: a lone CR after a whole-line comment"),
            (good.replace('"b",\n', '"b",\n            /* "c", */\n'), "block comment", "`/* */` between items"),
            (good.replace("        )\n\n", "        )\n    /* x */\n\n"), "", "`/* */` after the list"),
            (good.replace("        )\n\n", "        )\n    /** a */ get() = field.drop(1)\n\n"), "", "a KDoc with code after it"),
            (good.replace('"a",\n', '"a", // x\n'), "", "a trailing `//` on an item line"),
            (good.replace("        )\n\n", "        ) // x\n\n"), "", "a trailing `//` on the `)` line"),
            (good.replace('"a",\n', '"a", "z",\n'), "", "two items on one line"),
            (good.replace("BossSpecFiles {\n", "BossSpecFiles {\n    // a note\n"), "", "a comment between the object line and `val all`")):
        for eol in ("\n", "\r\n"):
            write(d, o.SPEC_KT, text.replace("\n", eol))  # a lone CR stays lone: no case holds CRLF before this
            got = o.spec_keys(d)
            want(f"spec_keys must-fail: {why}{' (CRLF)' if eol != chr(10) else ''}: no spec counts",
                 got[0] is None and "BossSpecFiles" in got[1] and needle in got[1])
    real_kt = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", o.SPEC_KT), encoding="utf-8", newline="").read()
    want("spec_keys: the real BossSpec.kt's region reads on the raw text (the second count's names, its KDoc line allowed exactly)",
         o.raw_list(real_kt)[1] is None and counts_agree(o.raw_list(real_kt)[0], second_count(real_kt)))
    # 12-24 review 5: a decoy copy of the object the reader could take for the real one (the game loads [b])
    decoy_obj = "public object BossSpecFiles {\n    public val all: List<String> = listOf(\n            \"a\",\n            \"b\",\n        )\n}\n"
    real_b = spec_kt(["b"])
    spellings = (("public object `BossSpecFiles` {", "backticks"), ("public object BossSpecFiles  {", "two blanks"),
                 ("public object\nBossSpecFiles {", "object, then a newline"))
    for spelled, how in spellings:
        for wrap, kind in (('val d = """\n' + decoy_obj + '"""\n', "a raw string"), ("/*\n" + decoy_obj + "*/\n", "a block comment"),
                           ("/**\n" + "".join(" * " + x + "\n" for x in decoy_obj.splitlines()) + " */\n", "a KDoc")):
            text = real_b.replace("/** Every boss spec file. */\n", wrap).replace("public object BossSpecFiles {", spelled, 1)
            text = text.replace(wrap.replace("public object BossSpecFiles {", spelled, 1), wrap) if spelled in wrap else text
            for eol in ("\n", "\r\n"):
                write(d, o.SPEC_KT, text.replace("\n", eol))
                got = o.spec_keys(d)
                want(f"spec_keys must-fail: a decoy object in {kind}, the real one spelled with {how}{' (CRLF)' if eol != chr(10) else ''}",
                     got[0] is None and "BossSpecFiles" in got[1])
    write(d, o.SPEC_KT, "    public object BossSpecFiles {" + spec_kt(["a"]).split("public object BossSpecFiles {", 1)[1])
    want("spec_keys must-fail: the object line not at a line's start (indented)", o.spec_keys(d)[0] is None)
    write(d, o.SPEC_KT, spec_kt(["a"]) + "\nobject `BossSpecFiles` {\n}\n")
    want("spec_keys must-fail: a second object, spelled with backticks after the real one", o.spec_keys(d)[0] is None)
    # 12-24 review 6: the real object's name not followed by `{`, next to a nested decoy written at column 0
    for spelled, how in (("public object BossSpecFiles : Any() {", "a supertype"), ("public object BossSpecFiles // c\n{", "a comment, then `{`")):
        text = "public object Holder {\n" + decoy_obj + "}\n" + real_b.replace("public object BossSpecFiles {", spelled, 1)
        for eol in ("\n", "\r\n"):
            write(d, o.SPEC_KT, text.replace("\n", eol))
            got = o.spec_keys(d)
            want(f"spec_keys must-fail: the real object with {how}, a nested decoy at column 0{' (CRLF)' if eol != chr(10) else ''}",
                 got[0] is None and "named more than once" in got[1])
    want("spec_keys: the real BossSpec.kt names BossSpecFiles once, its 4 member references aside",
         len(o.re.findall(r"\bBossSpecFiles\b", real_kt)) == 5 and len(o.re.findall(r"\bBossSpecFiles\b(?!\.)", real_kt)) == 1)
    # comment_tricks, and the other readers it guards (sweeps, arena_parts, the agility fingerprints)
    for text, needle, why in (('x = """a"""\n', "raw string", "a raw string"), ("a\rb\n", "lone CR", "a lone CR"),
                              ("// see /*\nx\n", "not whole lines", "`/*` in a line comment"),
                              ("x /* y */\n", "not whole lines", "a trailing block comment"),
                              ("/*\n nope\n*/\n", "inside a block comment", "a block comment line without its `*`"),
                              ("/**\n * a /* b\n */\n", "inside a block comment", "a nested `/*`"),
                              ("/**\n * a", "never closes", "a block comment that never closes")):
        want(f"comment_tricks must-fail: {why}", needle in str(o.comment_tricks(text)))
    want("comment_tricks: whole-line KDocs (one line and several) and line comments pass",
         o.comment_tricks("/** a / b */\n/**\n * x\n *\n */\n// c\nval x = 1 // d\n") is None)
    want("comment_tricks: a pinned raw-string line passes, the same text elsewhere does not",
         o.comment_tricks('a\n' + o.PINNED_RAW[o.ARENA][0] + '\n', o.PINNED_RAW[o.ARENA]) is None
         and o.comment_tricks('a\n' + o.PINNED_RAW[o.ARENA][0] + ' \n', o.PINNED_RAW[o.ARENA]) is not None)
    write(d, o.ARENA, 'fun x() {\n    val s = """\n    bindEntry(spec)\n"""\n}\n')
    want("read_code must-fail: a raw string in BossArena.kt: the arena code is unread, no part counts", o.read_code(d, o.ARENA) is None
         and o.arena_parts(d) == set())
    write(d, o.ARENA, "fun x() { // a /*\n}\n")
    want("read_code must-fail: `/*` in a line comment in BossArena.kt: unread", o.read_code(d, o.ARENA) is None)
    sweep_path = o.SWEEPS[0][0]
    write(d, sweep_path, "a\rb\n")
    want("read_code must-fail: a lone CR in a sweep's file: unread, the sweep counts for nothing", o.read_code(d, sweep_path) is None)
    write(d, sweep_path, "a\r\nb\r\n")
    want("read_code: CRLF reads as LF", o.read_code(d, sweep_path) == "a\nb\n")
    root_real = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
    real_paths = [o.SPEC_KT, o.ARENA] + [s[0] for s in o.SWEEPS] + [o.AGILITY + a[0] for a in o.AGILITY_CODE]
    want("read_code: every real source op_new reads passes the comment-trick guard (BossArena.kt's one raw string pinned)",
         all(o.read_code(root_real, p) is not None for p in real_paths))
    write(d, o.SPEC_KT, spec_kt(["a", "b"]).split("\n\n    public val quest")[0] + "\n}\n")
    want("spec_keys: the object's end right after the list reads the list", o.spec_keys(d) == (["a", "b"], None))

# 12-24 review should-fix 2: the scan() wiring (each case breaks one line the parser tests can't see)
NEAR_W, NEAR_N = '[("loc", 5, 97, 205, 0, 10)]', '[("loc", 5, 105, 213, 0, 10)]'
want("notices (scan): exactly NEAR tiles west of the area counts", tablet(NEAR_W)[0])
want("notices (scan): exactly NEAR tiles north of the area counts", tablet(NEAR_N)[0])
FAR_ROW = "# spec\tloc\tx,z,level\twhy\nboss\ttablet\t114,205,0\tthe boss's own sign by the door\n"
want("scan reads notice_places_allow.tsv: a far tile its row names binds the tablet, nothing said",
     (lambda r: ("tablet", "op1") not in r[0] and not r[1])(whole(spec=TAB % ("tablet", "Old words."), placed=FAR, places=FAR_ROW)))
want("scan must-fail: ... and without that row the same tile is refused (the case above is not dead)",
     (lambda r: ("tablet", "op1") in r[0] and any("away from its arena" in u for u in r[1]))(
         whole(spec=TAB % ("tablet", "Old words."), placed=FAR, places="# spec\tloc\tx,z,level\twhy\n")))
want("scan must-fail: an unreadable row of the list is reported by the scan",
     any(o.PLACES in u and "can't read" in u for u in whole(spec=TAB % ("tablet", "Old words."), placed=IN, places="boss\ttablet\n")[1]))
want("notice_places must-fail: five cells (a why with a tab in it) is not read, said so",
     (lambda r: r[0] == {} and len(r[1]) == 1)(places_of("a\ttablet\t105,221,0\tw\tx\n")))
want("scan must-fail: a BossSpec.kt it can't read is reported, and nothing binds",
     (lambda r: ("tablet", "op1") in r[0] and any("BossSpecFiles" in u for u in r[1]))(
         whole(spec=TAB % ("tablet", "Old words."), placed=IN, kt="package x\n")))
want("scan must-fail: a notice whose loc has no such option is reported (has no option)",
     (lambda r: any("has no option 'Search'" in u for u in r[1]))(
         whole(spec=TAB.replace('op = "Read"', 'op = "Search"') % ("tablet", "Old words."), placed=IN)))

# 12-24 review should-fix 3: a notice the boot can't read fails the game at startup: reported, never dropped
for note, why in (('{loc = "tablet", op = "Read", say = "a", scoreboard = "kc"}', "both say and scoreboard"),
                  ('{loc = "tablet", op = "Read"}', "neither say nor scoreboard"),
                  ('{loc = "tablet", op = "Read", say = 3}', "a say that is no string"),
                  ('{op = "Read", say = "a"}', "no loc"), ('{loc = "tablet", say = "a"}', "no op")):
    spec = ('[arena]\narea = [[100, 200], [110, 210], 0]\nnotices = [' + note
            + ', {loc = "tablet", op = "Read", say = "Old words."}]\n')
    want(f"notices must-fail: a first notice with {why}, then a worded one: reported, not bound by the second",
         (lambda r: any("is not one the boot reads" in u for u in r[1]))(whole(spec=spec, placed=IN)))

want("arena_options: a notice the boot can't read is no option of the spec (nothing bound, nameless)",
     o.arena_options({"area": [1], "notices": [{"loc": "t", "op": "Read"}, {"op": "Read", "say": "a"}]}, NA) == [])

# 12-24 review should-fix 4: false reds
for say in ("...", "?", "!", "<col=ff0000>...</col>", "-"):
    want(f"notices: say {say!r} is something the player reads (no false red)", o.has_words(say) and tablet(IN, say=say)[0])
want("game_binds: a peek on an entry that is no loc_op binds first (bindPeek reads it whatever the kind); a blank"
     " notice on that option after it is skipped, not reported",
     binds([("a", {"area": AREA, "entry": {"kind": "npc_op", "target": "door", "peek": "Read"},
                   "notices": [{"loc": "door", "op": "Read", "say": ""}]})], parts=NA | {"Notices", "Peek"})
     == ([("loc", 2, 2, "a.toml")], []))

# Real files (12-24 review 5): the repo's BossSpec.kt, BossArena.kt and the two spec files with notices on main.
HERE_ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
REAL_KEYS, why = o.spec_keys(HERE_ROOT)
with open(os.path.join(HERE_ROOT, o.SPEC_KT), encoding="utf-8", newline="") as f:
    SECOND = second_count(f.read())
print(f"real BossSpec.kt: the second count reads {len(SECOND) if SECOND is not None else None} keys")
want("real BossSpec.kt: BossSpecFiles.all reads the second count's keys (no number set by hand), each file there",
     counts_agree(REAL_KEYS, SECOND) and all(os.path.isfile(os.path.join(HERE_ROOT, o.SPECS, k + ".toml")) for k in REAL_KEYS))


def spec_file_problems(root):
    """Every spec file is in BossSpecFiles.all, in .quest, or a '# DRAFT' (N2's marker); no draft is in .all (12-28: it
    replaces the pin on the four God Wars names, and holds before and after God Wars takes their DRAFT lines off)."""
    folder, keys = os.path.join(root, o.SPECS), set(o.spec_keys(root)[0] or ())
    with open(os.path.join(root, o.SPEC_KT), encoding="utf-8") as f:
        q = o.re.search(r"public val quest\b[^=]*=\s*listOf\((.*?)\)", o.code_only(f.read()), o.re.S)
    quest = set(o.re.findall(r'"([a-z0-9_]+)"', q.group(1))) if q else set()
    files = {n[:-5] for n in os.listdir(folder) if n.endswith(".toml")} - {"schema"}
    drafts = {n for n in files if open(os.path.join(folder, n + ".toml"), encoding="utf-8").read().startswith("# DRAFT")}
    return sorted(f"{n}.toml: in no list and no draft" for n in files - keys - quest - drafts) + sorted(
        f"{n}.toml: a draft in BossSpecFiles.all" for n in drafts & keys) + ([] if q else ["no BossSpecFiles.quest list"])


want("real specs: each file is in .all, in .quest or a draft, and no draft is in .all", not spec_file_problems(HERE_ROOT))
with tempfile.TemporaryDirectory() as d:
    write(d, o.SPEC_KT, spec_kt(["boss"]))
    for name, text in (("boss", WORDS), ("flambeed", WORDS), ("zulrah", DRAFT), ("schema", WORDS)):
        write(d, os.path.join(o.SPECS, name + ".toml"), text)
    want("spec files: a listed boss, a quest boss, a draft and the schema: nothing to say", not spec_file_problems(d))
    write(d, os.path.join(o.SPECS, "stray.toml"), WORDS)
    want("spec files must-fail: a file in no list and not a draft", spec_file_problems(d) == ["stray.toml: in no list and no draft"])
    os.remove(os.path.join(d, o.SPECS, "stray.toml"))
    write(d, o.SPEC_KT, spec_kt(["boss", "zulrah"]))
    want("spec files must-fail: a draft in BossSpecFiles.all", spec_file_problems(d) == ["zulrah.toml: a draft in BossSpecFiles.all"])
# The real declaration's shape, pinned (12-24 review 2): op_new reads one exact shape, so a change of it on the tree
# must show here first, by name, not as a silent "no spec counts".
with open(os.path.join(HERE_ROOT, o.SPEC_KT), encoding="utf-8") as f:
    REAL_CODE = o.code_only(f.read()).replace("\r\n", "\n")
REAL_DECL = o.re.search(r"object BossSpecFiles \{\n    public val all: List<String> = listOf\(\n((?:            \"[a-z0-9_]+\",\n)+)"
                      r"        \)\n\s*public val quest: List<String> =\n", REAL_CODE)
want("real BossSpec.kt: BossSpecFiles.all is still `public val all: List<String> = listOf(` + one name a line + `)`, then"
     " `public val quest` (a new shape: teach op_new.py's spec_keys and this pin together)",
     REAL_DECL is not None and SECOND is not None and len(REAL_DECL.group(1).splitlines()) == len(SECOND))
# The self-count may not be weaker than the pin it replaces (12-25): each way the two readers can part goes red.
REAL_TEXT = open(os.path.join(HERE_ROOT, o.SPEC_KT), encoding="utf-8", newline="").read()
want("self-count must-fail: the reader misses a key -> red",
     SECOND is not None and len(SECOND) > 1 and not counts_agree(SECOND[:-1], SECOND) and not counts_agree(SECOND[1:], SECOND))
want("self-count must-fail: the reader reads an extra key -> red",
     SECOND is not None and not counts_agree(SECOND + ["ghost"], SECOND) and not counts_agree(["ghost"] + SECOND, SECOND))
want("self-count must-fail: the same keys in another order -> red",
     SECOND is not None and len(SECOND) > 1 and not counts_agree(list(reversed(SECOND)), SECOND))
want("self-count must-fail: the reader reads nothing (None) or an empty list -> red",
     not counts_agree(None, SECOND) and not counts_agree([], []))
_extra = REAL_TEXT.replace("    public val all: List<String> = listOf(\n",
                           "    public val all: List<String> = listOf(\n            \"ghost_boss\",\n", 1)
_extra_crlf = REAL_TEXT.replace("    public val all: List<String> = listOf(\r\n",
                                "    public val all: List<String> = listOf(\r\n            \"ghost_boss\",\r\n", 1)
_extra = _extra if _extra != REAL_TEXT else _extra_crlf
want("self-count: a key added to the real file is counted by the second reader (one more, the new one first)",
     SECOND is not None and second_count(_extra) == ["ghost_boss"] + SECOND)
want("self-count must-fail: the real file with one key more, against the real file's keys -> red (a pin that moves by"
     " itself still catches a reader that stops at the old list)",
     not counts_agree(SECOND, second_count(_extra)) and counts_agree(o.raw_list(_extra)[0], second_count(_extra)))
_first = f'            "{SECOND[0]}",' if SECOND else "?"
_last = f'            "{SECOND[-1]}",' if SECOND else "?"
for _why, _bad in (("an indented start line", REAL_TEXT.replace("    public val all", "     public val all", 1)),
                   ("a trailing comment on a name line", REAL_TEXT.replace(_first, _first + " // x", 1)),
                   ("two names on one line", REAL_TEXT.replace(_first, _first + ' "x",', 1)),
                   ("two start lines", REAL_TEXT + "\n    public val all: List<String> = listOf(\n        )\n"),
                   ("no closing line after the list", REAL_TEXT.replace(_last + "\n        )", _last + "\n         )", 1)
                    .replace(_last + "\r\n        )", _last + "\r\n         )", 1))):
    want(f"self-count must-fail: {_why}: the second reader gives no count", _bad != REAL_TEXT and second_count(_bad) is None)


def real_spec(key):
    import tomllib
    with open(os.path.join(HERE_ROOT, o.SPECS, key + ".toml"), "rb") as f:
        return tomllib.load(f)["arena"]


VARD, AMOX = real_spec("vardorvis"), real_spec("amoxliatl")
REAL_OPS = {"vardorvis_scoreboard_vis": ["Read"], "vardorvis_scoreboard_vis_awakened": ["Read", "Read (Awakened)"],
            "dt2_stranglewood_lore_chest_6": ["Search"], "amoxliatl_scoreboard_op": ["Read"],
            "vardorvis_scoreboard": [None], "amoxliatl_scoreboard": [None]}
RID = {n: i for i, n in enumerate(REAL_OPS, 1)}
# every placement of the five notice locs on the real cache (run 51523053733, OPNEW-NOTICE lines): the tablets'
# multilocs at the specs' own stand-in tiles, the lore chest 11 tiles north-west of the ring
REAL_PLACED = [("loc", RID["vardorvis_scoreboard"], 1116, 3426, 0, 10), ("loc", RID["amoxliatl_scoreboard"], 1616, 9635, 0, 10),
               ("loc", RID["dt2_stranglewood_lore_chest_6"], 1113, 3438, 0, 10)]
REAL_ROWS, REAL_BAD = o.notice_places(HERE_ROOT)
want("notice_places_allow.tsv: the rows, pinned by name: only Vardorvis's lore chest at its real tile, with a why",
     REAL_ROWS == {("vardorvis.toml", "dt2_stranglewood_lore_chest_6"): {(1113, 3438, 0)}} and REAL_BAD == []
     and (lambda t: [x.split("\t")[:3] for x in t.splitlines() if x.strip() and not x.startswith("#")]
          == [["vardorvis", "dt2_stranglewood_lore_chest_6", "1113,3438,0"]])(
         open(os.path.join(HERE_ROOT, "tools", "ci", o.PLACES), encoding="utf-8").read()))
REAL_KIDS = {RID["vardorvis_scoreboard"]: [RID["vardorvis_scoreboard_vis"], RID["vardorvis_scoreboard_vis_awakened"]],
             RID["amoxliatl_scoreboard"]: [RID["amoxliatl_scoreboard_op"]]}
PARTS = {"Entry", "Peek", "Exit", "Heal", "Notices"}
REAL_SPECS = [("vardorvis", {k: v for k, v in VARD.items() if k not in ("entry", "exit", "heal")}),
              ("amoxliatl", {k: v for k, v in AMOX.items() if k not in ("entry", "exit", "heal")})]
REAL = binds(REAL_SPECS, PARTS, REAL_OPS, REAL_PLACED, REAL_KIDS, places=REAL_ROWS)
want("real specs (Z-real): Vardorvis's tablet 4 tiles off his ring and Amoxliatl's by the ruins door, each at its own"
     " stand-in tile, the lore chest by its row: all five notices bound, nothing reported", len(REAL[0]) == 5 and REAL[1] == [])
want("real specs must-fail: without the list's row the lore chest 11 tiles out is refused (NEAR stays 3)",
     (lambda r: len(r[0]) == 4 and len(r[1]) == 1 and "dt2_stranglewood_lore_chest_6" in r[1][0] and "1113,3438,0" in r[1][0])(
         binds(REAL_SPECS, PARTS, REAL_OPS, REAL_PLACED, REAL_KIDS)))
FAR_COPY = REAL_PLACED + [("loc", RID["vardorvis_scoreboard"], 3200, 3200, 0, 10)]
want("real specs must-fail (N3): one more vardorvis_scoreboard placed far away: both tablet children refused there",
     (lambda r: len(r[0]) == 2 and sum("away from its arena" in u for u in r[1]) == 3)(
         binds(REAL_SPECS, PARTS, REAL_OPS, FAR_COPY, REAL_KIDS, places=REAL_ROWS)))
want("real specs must-fail: Amoxliatl's tablet multiloc not at the stand-in tile (moved one tile): her notice unplaced",
     (lambda r: any("amoxliatl.toml: notice loc amoxliatl_scoreboard_op" in u and "away from its arena" in u for u in r[1]))(
         binds([("amoxliatl", {k: v for k, v in AMOX.items() if k not in ("entry", "exit", "heal")})], PARTS, REAL_OPS,
               [("loc", RID["amoxliatl_scoreboard"], 1617, 9635, 0, 10)], REAL_KIDS)))
want("stand-ins: another spec's stand-in that puts the loc far away refuses the notice; one with a `from` not on the map"
     " places nothing", (lambda far, ghost: far[0] == [] and any("away from" in u for u in far[1]) and ghost[0] != [] and not ghost[1])(
         binds([("a", {"area": AREA, "notices": [{"loc": "tablet", "op": "Read", "say": "W."}]}),
                ("b", {"stand_ins": [{"into": "tablet", "at": [900, 900, 0]}]})], placed=[("loc", 1, 105, 205, 0, 10)]),
         binds([("a", {"area": AREA, "notices": [{"loc": "tablet", "op": "Read", "say": "W."}]}),
                ("b", {"stand_ins": [{"from": "door", "into": "tablet", "at": [900, 900, 0]}]})], placed=[("loc", 1, 105, 205, 0, 10)])))
want("notices must-fail (scan): no map placements read (an op_coverage without load_map) places nothing",
     any("not placed" in u for u in whole(spec=TAB % ("tablet", "a"), placed=IN,
                                          fake=FAKE.replace("    load_map(None)\n", "").replace("def load_map", "def no_map"))[1]))
MANY = [row(f"n{i}", i, "op1", "Go") for i in range(20)]
want("what the check can't read comes first, before a long list", "TEACH" in o.judge(S(OLD), S(OLD, *MANY, unread=["TEACH"]), {}, {}, set())[1])

# The built area (type_level_area, long run 51763787443): a stand-in op_coverage.py whose main() has the old area loop
# (`if sq in sq_b: continue`) and a gap loop. Square 256 holds, in this order: a loc only content-group scripted (it put
# the square in B first), the cave entrance (type-bound, on the head only), and Lieve (npc 7, Talk-to, no handler).
# Square 512 holds an old gap the base has too.
AREA = """
import collections
PLACED = [("loc", 1282, 64, 0), ("loc", 30177, 65, 0), ("npc", 7, 66, 0), ("loc", 9, 128, 0), ("loc", 5, 129, 0)]
TYPES = {"loc": {1282: {"ops": ["Use"], "content": 70}, 30177: {"ops": ["Enter"], "content": None},
                 9: {"ops": ["Open"], "content": None}, 5: {"ops": ["Pull"], "content": None}},
         "npc": {7: {"ops": ["Talk-to"], "content": None}}}
SYMS = {"loc": {"spade": 1282, "cave_entrance": 30177, "chest": 9, "lever": 5}, "npc": {"lieve": 7}}
MISSING = None
class Binds:
    def __init__(self):
        self._by = collections.defaultdict(lambda: collections.defaultdict(list))
        if MISSING != "by":
            self.by = self._by
    def add(self, kind, target, slot, site, level="type"):
        self._by[(kind, level, target[1])][slot].append(site)
    def has(self, kind, level, tid, slot):
        return slot in self._by.get((kind, level, tid), {})
    def any_type(self, kind, tid, level="type"):
        return bool(self._by.get((kind, level, tid)))
if MISSING == "any_type":
    del Binds.any_type
def slot_of(types, kind, tid, label): return None
def scan_specs(b, resolver, types, syms): return 0
def main(args):
    b = Binds()
    b.add("loc", ("content", 70), 1, "content.kt", "content")
    b.add("loc", ("loc", 5), 1, "lever.kt")
    if HEAD:
        b.add("loc", ("loc", 30177), 1, "Kraken.kt")
    scan_specs(b, None, TYPES, SYMS)
    def scripted(kind, tid, with_content):
        return b.any_type(kind, tid) or with_content and b.any_type(kind, TYPES[kind][tid]["content"], "content")
    sq_a, sq_b = set(), set()
    for kind, tid, x, z in PLACED:
        sq = ((x >> 6) << 8) | (z >> 6)
        if sq in sq_b:
            continue
        if scripted(kind, tid, False):
            sq_a.add(sq); sq_b.add(sq)
        elif scripted(kind, tid, True):
            sq_b.add(sq)
    names = {k: {i: n for n, i in SYMS[k].items()} for k in SYMS}
    with open(args[args.index("--tsv") + 1], "w", encoding="utf-8") as f:
        f.write("head\\n")
        for kind, tid, x, z in PLACED:
            sq = ((x >> 6) << 8) | (z >> 6)
            for s, op in enumerate(TYPES[kind][tid]["ops"], 1):
                if sq in sq_a and not b.has(kind, "type", tid, s) and not b.has(kind, "content", TYPES[kind][tid]["content"], s):
                    f.write("\\t".join((kind, f"{names[kind][tid]} ({tid})", f"op{s}", op, "1", f"{x},{z},0", "")) + "\\n")
    return 0
"""


def area_scan(head, patched=True, missing=None):
    """scan() on the AREA stand-in: its JSON, or the text it stopped with; patched=False: the old op_new's way."""
    with tempfile.TemporaryDirectory() as d:
        write(d, "tools/quest-check/op_coverage.py", f"HEAD = {head}\n" + AREA.replace("MISSING = None", f"MISSING = {missing!r}"))
        agility(d, [])
        sys.modules.pop("op_coverage", None)
        keep, real = list(sys.path), getattr(o, "type_level_area", None)  # absent on the old op_new.py
        if not patched:
            o.type_level_area = lambda b: None
        try:
            o.scan(d, d, os.path.join(d, "out.json"))
        except SystemExit as e:
            return str(e)
        finally:
            sys.path[:] = keep
            if real is None:
                o.__dict__.pop("type_level_area", None)
            else:
                o.type_level_area = real
        with open(os.path.join(d, "out.json"), encoding="utf-8") as f:
            return json.load(f)


AH, AB = area_scan(True), area_scan(False)


def area_names(r):
    return sorted(x["name"] for x in r["rows"].values()) if isinstance(r, dict) else r


want("area: a square a type bind makes built is judged though a content-only placement came first (Lieve listed)",
     area_names(AH) == ["chest", "lieve"])
want("area must-fail: the old way (the scan's own old loop) never judges that square: no Lieve",
     "lieve" not in area_names(area_scan(True, patched=False)))
want("area: without the release's bind the square is not built: no Lieve on the base", "lieve" not in area_names(AB))
want("area: a square with only a content-group-scripted loc stays out (as the running server's area A)",
     isinstance(AH, dict) and all(x["at"] != "64,0,0" for x in AH["rows"].values()))
AJ = o.judge(AB, AH, {}, {}, set()) if isinstance(AH, dict) and isinstance(AB, dict) else (True, "")
want("area: the release that newly builds the square is RED and names her option",
     AJ[0] is False and "lieve (7) op1 'Talk-to' at 66,0,0" in AJ[1])
LK = ("npc", "7", "op1", "Talk-to")
want("area: ... ok once the repo's gap list has her in that square",
     isinstance(AH, dict) and isinstance(AB, dict) and o.judge(AB, AH, {}, {LK: {"256"}}, set())[0])
want("area: ... ok when nothing new is built (base against base)", isinstance(AB, dict) and o.judge(AB, AB, {}, {}, set())[0])
for gone in ("by", "any_type"):
    got = area_scan(True, missing=gone)
    want(f"area must-fail: a Binds without `{gone}` stops the scan (fail closed)", isinstance(got, str) and "teach op_new.py" in got)


class Plain:
    def __init__(self):
        self.by = {("loc", "type", 1): {1: ["a"]}, ("loc", "content", 70): {1: ["b"]}}

    def any_type(self, kind, tid, level="type"):
        return bool(self.by.get((kind, level, tid)))


AP = Plain()
getattr(o, "type_level_area", lambda b: None)(AP)
want("type_level_area: a type bind still counts, a content bind no longer does, has() is not touched",
     AP.any_type("loc", 1) and not AP.any_type("loc", 70, "content") and not AP.any_type("loc", 2) and not hasattr(AP, "has"))

# TYPE_SWEEPS: Cooking.kt's and DepositBoxScript.kt's loops over every loc type, bound as the game binds them. The two
# Gauntlet lobby locs (cache: 36077 'Range' [Cook], 36086 'Bank Deposit Box' [Deposit]) pass; what a loop does not take
# (another name, another label) is still reported; without the rows, or with a loop changed, nothing is bound.
class TB:
    def __init__(self): self.got = set()
    def add(self, kind, key, slot, source): self.got.add((key[1], slot))


TS_TYPES = {"loc": {
    36077: {"name": "Range", "ops": ["Cook", None, None, None, None]},
    36086: {"name": "Bank Deposit Box", "ops": ["Deposit", None, None, None, None]},
    900: {"name": "Bank chest", "ops": ["Deposit", None, None, None, None]},           # the right label, another name
    901: {"name": "Bank Deposit Box", "ops": ["Deposit-all", None, None, None, None]},  # the right name, another label
    902: {"name": "Fire", "ops": ["Light", None, None, None, None]},
    903: {"name": "Deposit box", "ops": [None, " deposit ", None, None, None]},         # trimmed, case ignored: slot 2
    904: {"name": "Range", "ops": ["Cook-at", None, None, None, None]},
    905: {"name": None, "ops": ["Deposit", None, None, None, None]},                   # no name: not a deposit box
    906: {"name": "Stove", "ops": ["Use", "Cook", "Cook", None, None]},                # only the first Cook: slot 2
}}
REAL_TS = o.type_sweeps(HERE_ROOT)
want("type sweeps: both loops are in the real code, with their labels and the deposit box's three names",
     REAL_TS == [("Cook", None), ("deposit", {"bank deposit box", "deposit box", "bank deposit chest"})])
tb = TB()
o.bind_type_sweeps(HERE_ROOT, tb, TS_TYPES)
want("type sweeps: 36077 Cook and 36086 Deposit are bound in slot 1", {(36077, 1), (36086, 1)} <= tb.got)
want("type sweeps: a 'Deposit' on another name, 'Deposit-all', 'Cook-at', no name and another label are not bound",
     not {k for k, _ in tb.got} & {900, 901, 902, 904, 905})
want("type sweeps: the game's slot (trimmed, case ignored; the first match only)",
     (903, 2) in tb.got and (906, 2) in tb.got and (906, 3) not in tb.got)
saved = o.TYPE_SWEEPS
try:
    o.TYPE_SWEEPS = []
    tb0 = TB()
    o.bind_type_sweeps(HERE_ROOT, tb0, TS_TYPES)
    want("type sweeps must-fail: without the rows 36077 and 36086 are not bound (op_new reports them)", not tb0.got)
finally:
    o.TYPE_SWEEPS = saved
COOK_KT, DEPOSIT_KT = (p for p, *_ in o.TYPE_SWEEPS)


def real_lf(path):
    with open(os.path.join(HERE_ROOT, path), encoding="utf-8", newline="") as f:
        return f.read().replace("\r\n", "\n")


def swept_with(changes):
    """type_sweeps on a copy of the two real sources, each with its (old, new) replacements made exactly once."""
    with tempfile.TemporaryDirectory() as d:
        for path in (COOK_KT, DEPOSIT_KT):
            text = real_lf(path)
            for old, new in changes.get(path, ()):
                if text.count(old) != 1:
                    return f"the case's text is in {path} {text.count(old)} times"
                text = text.replace(old, new)
            os.makedirs(os.path.dirname(os.path.join(d, path)), exist_ok=True)
            with open(os.path.join(d, path), "w", encoding="utf-8", newline="") as f:
                f.write(text)
        return o.type_sweeps(d)


want("type sweeps: an unchanged copy of both sources keeps both loops", swept_with({}) == REAL_TS)
want("type sweeps: CRLF sources keep both loops",
     (lambda d: [os.makedirs(os.path.dirname(os.path.join(d, p)), exist_ok=True) or
                 open(os.path.join(d, p), "w", encoding="utf-8", newline="").write(real_lf(p).replace("\n", "\r\n"))
                 for p in (COOK_KT, DEPOSIT_KT)] and o.type_sweeps(d))(tempfile.mkdtemp()) == REAL_TS)
# The call at startup() taken out: the definition still reads "bindHeatSources()", the call line is what counts.
want("type sweeps must-fail: Cooking's startup() without the bindHeatSources() call binds no Cook",
     swept_with({COOK_KT: [("    override fun ScriptContext.startup() {\n        bindHeatSources()\n",
                            "    override fun ScriptContext.startup() {\n")]})
     == [("deposit", {"bank deposit box", "deposit box", "bank deposit chest"})])
# A line added inside a loop's head (a new skip): the block is broken, the loop counts no more.
want("type sweeps must-fail: a `continue` added in Cooking's loop binds no Cook",
     swept_with({COOK_KT: [("            val heat = type.heatSource()",
                            "            if (type.id < 0) continue\n            val heat = type.heatSource()")]})
     == [("deposit", {"bank deposit box", "deposit box", "bank deposit chest"})])
want("type sweeps must-fail: a `continue` added in the deposit box loop binds no deposit",
     swept_with({DEPOSIT_KT: [("            val op = type.op.indexOfFirst",
                               "            if (type.id < 0) continue\n            val op = type.op.indexOfFirst")]})
     == [("Cook", None)])
want("type sweeps must-fail: an early return in bindCookOp, above its `when (op)`, binds no Cook",
     swept_with({COOK_KT: [("    ) {\n        when (op) {\n            1 -> if (!isLocOpBound",
                            "    ) {\n        if (op > 0) return\n        when (op) {\n            1 -> if (!isLocOpBound")]})
     == [("deposit", {"bank deposit box", "deposit box", "bank deposit chest"})])
want("type sweeps must-fail: an early return in bindLocOp, above its isClaimed check, binds no deposit",
     swept_with({DEPOSIT_KT: [("            }\n        if (eventBus.isClaimed(event, type.id)) {",
                               "            }\n        if (op > 0) return false\n        if (eventBus.isClaimed(event, type.id)) {")]})
     == [("Cook", None)])
want("type sweeps must-fail: a fourth deposit box name (a changed line) binds no deposit",
     swept_with({DEPOSIT_KT: [('|| name == "bank deposit chest"', '|| name == "bank deposit chest" || name == "bank chest"')]})
     == [("Cook", None)])
want("type sweeps must-fail: a loop line commented out binds nothing",
     swept_with({COOK_KT: [("            if (cookOp >= 0) {\n", "            // if (cookOp >= 0) {\n")],
                 DEPOSIT_KT: [("                bound++\n", "                // bound++\n")]}) == [])
want("type sweeps: a comment or blank line added inside a block changes nothing",
     swept_with({COOK_KT: [("            if (cookOp >= 0) {\n", "\n            // note\n            if (cookOp >= 0) {\n")]})
     == REAL_TS)

# LABEL_LOOPS: BankBooth's bank chest Use, the GE's bank Collect, shops.tsv's and thieving.tsv's npcs, each bound on the
# one slot the game binds, only while its code is in. What the loops don't take stays reported.
ALL_LOOPS = ["bank chest Use", "bank Collect", "shops.tsv", "thieving.tsv"]
want("label loops: all four are in the real code", o.label_loops(HERE_ROOT) == ALL_LOOPS)
LL_TYPES = {
    "loc": {
        50: {"name": "Bank chest", "ops": ["Use", None, "Collect", None, None]},  # colosseum_bank's shape: both bound
        51: {"name": "Bank chest", "ops": ["Open", None, None, None, None]},      # another option: not bound
        52: {"name": "Bank chest", "ops": ["Bank", "Use", None, None, None]},     # a Bank option: Use is not bound
        53: {"name": "Chest", "ops": ["Use", None, "Collect", None, None]},       # no bank name, no Bank option
        54: {"name": "<col=ffff00>Bank Crab</col>", "ops": [None, "Collect", None, None, None]},  # a bank word: slot 2
        55: {"name": "Bankrupt", "ops": ["Collect", None, None, None, None]},     # not the word "bank"
        56: {"name": "Bank chest", "ops": [" use ", None, None, None, None]},     # trimmed and lower cased: slot 1
    },
    "npc": {
        10: {"name": "Aemad", "ops": ["Talk-to", None, "Trade", None, None]},
        11: {"name": "Black-eye", "ops": ["Talk-to", "Pick-pocket", None, None, None]},  # normalizedOp: "pick pocket"
        12: {"name": "Gummy", "ops": ["Talk-to", "Pickpocket", None, None, None]},
        13: {"name": "Stranger", "ops": ["Talk-to", "Trade", "Pickpocket", None, None]},  # in neither tsv
        14: {"name": "Mernia", "ops": ["Talk-to", None, None, None, "Trade"]},  # manual_shops.tsv alias, op 5 (#1699)
    },
}
LL_SYMS = {"loc": {}, "npc": {"aemad": 10, "tol_npc_builder01": 11, "tol_npc_builder03": 12, "nobody_listed": 13,
                              "fossil_gardener_underwater": 14}}


class LB:
    def __init__(self): self.got = set()
    def add(self, kind, key, slot, source): self.got.add((kind, key[1], slot))


lb = LB()
o.bind_label_loops(HERE_ROOT, lb, LL_TYPES, LL_SYMS)
want("label loops: a bank chest's Use (slot 1) and Collect (slot 3) are bound, as colosseum_bank's",
     {("loc", 50, 1), ("loc", 50, 3)} <= lb.got)
want("label loops: a bank chest with another option, or with a Bank option, keeps its rows",
     not {k for _, k, s in lb.got if k == 51} and ("loc", 52, 2) not in lb.got)
want("label loops: Collect needs the word bank or a Bank option (tags out); 'Bankrupt' and 'Chest' stay red",
     ("loc", 54, 2) in lb.got and not {k for _, k, _ in lb.got} & {53, 55})
want("label loops: the bank chest's Use is trimmed and case ignored", ("loc", 56, 1) in lb.got)
want("label loops: a shops.tsv npc row binds its own slot (aemad: 3)", ("npc", 10, 3) in lb.got)
want("label loops: a manual_shops.tsv alias row binds its op (Mernia, 'Farming Supplies': 5)", ("npc", 14, 5) in lb.got)
want("label loops: thieving.tsv binds the first Pickpocket of a listed npc; 'Pick-pocket' is not that",
     ("npc", 12, 2) in lb.got and not {k for _, k, _ in lb.got} & {11})
want("label loops: an npc in neither tsv keeps its rows", not {k for _, k, _ in lb.got} & {13})
LOOP_FILES = sorted({p for _, _, _, files in o.LABEL_LOOPS for p, _ in files} | set(o.SHOP_FILES) | {o.THIEVING_TSV})


def loops_with(changes):
    """label_loops on a copy of the real sources, each (old, new) made exactly once."""
    with tempfile.TemporaryDirectory() as d:
        for path in LOOP_FILES:
            text = real_lf(path)
            for old, new in changes.get(path, ()):
                if text.count(old) != 1:
                    return f"the case's text is in {path} {text.count(old)} times"
                text = text.replace(old, new)
            os.makedirs(os.path.dirname(os.path.join(d, path)), exist_ok=True)
            with open(os.path.join(d, path), "w", encoding="utf-8", newline="") as f:
                f.write(text)
        return o.label_loops(d)


want("label loops: an unchanged copy keeps all four", loops_with({}) == ALL_LOOPS)
want("label loops must-fail: BankBooth's startup() without bindBanksByOp() binds no bank chest Use",
     loops_with({o.BANK_KT: [("        bindBanksByOp()\n    }", "    }")]}) == ALL_LOOPS[1:])
want("label loops must-fail: a changed BankConfigs booth line (another content.bank_booth type) binds no bank chest Use",
     loops_with({o.BANK_CONFIGS: [("        booth(bank_locs.bankbooth_multi)\n",
                                   "        booth(bank_locs.other)\n")]})
     == ALL_LOOPS[1:])
want("label loops must-fail: a third booth() ADDED in BankConfigs' init binds no bank chest Use",
     loops_with({o.BANK_CONFIGS: [("        booth(bank_locs.bankbooth_multi)\n",
                                   "        booth(bank_locs.bankbooth_multi)\n        booth(bank_locs.other)\n")]})
     == ALL_LOOPS[1:])
want("label loops must-fail: a third find() ADDED in BankLocs binds no bank chest Use",
     loops_with({o.BANK_CONFIGS: [('    val bankbooth_multi = find("aide_bankbooth_multi")\n',
                                   '    val bankbooth_multi = find("aide_bankbooth_multi")\n    val other = find("other_booth")\n')]})
     == ALL_LOOPS[1:])
want("label loops: a content.bank_booth type (BankConfigs.kt) is skipped like BankBooth.kt skips it",
     o._bank_chest_use({"loc": {7: {"name": "Bank chest", "ops": ["Use", None, None, None, None]}}}, HERE_ROOT,
                       {"loc": {"aide_bankbooth": 7}}) == {})
want("label loops must-fail: the bank chest's Use line taken out binds none",
     loops_with({o.BANK_KT: [("                if (bindLocOp(type, use)) chests++\n", "")]}) == ALL_LOOPS[1:])
want("label loops must-fail: bindBankCollect() no longer called binds no Collect",
     loops_with({o.GE_KT: [("        val banks = bindBankCollect()\n", "        val banks = 0\n")]})
     == ["bank chest Use", "shops.tsv", "thieving.tsv"])
want("label loops must-fail: the shop's onNpcOp line taken out binds no shops.tsv npc",
     loops_with({o.SHOPS_KT: [("                onNpcOp(npc, op, shop.title) { target ->\n", "                run {\n")]})
     == ["bank chest Use", "bank Collect", "thieving.tsv"])
want("label loops must-fail: GenericShopData's alias loop taken out binds no shops.tsv npc",
     loops_with({o.SHOPS_DATA: [("                    shop.npcs + (npc to op),\n", "                    shop.npcs,\n")]})
     == ["bank chest Use", "bank Collect", "thieving.tsv"])


def alias_with(old, new):
    """_shop_npcs on a copy of the real shop tsvs, manual_shops.tsv's [old] made [new] once."""
    with tempfile.TemporaryDirectory() as d:
        for path in o.SHOP_FILES:
            text = real_lf(path)
            if path.endswith("/manual_shops.tsv"):
                if text.count(old) != 1:
                    return f"the case's text is in {path} {text.count(old)} times"
                text = text.replace(old, new)
            os.makedirs(os.path.dirname(os.path.join(d, path)), exist_ok=True)
            with open(os.path.join(d, path), "w", encoding="utf-8", newline="") as f:
                f.write(text)
        return o._shop_npcs(LL_TYPES, d, LL_SYMS)


MERNIA = "alias\tfossil_gardener_underwater\t5\tFarming Supplies\n"
want("label loops: the alias case's copy binds Mernia on 5", alias_with(MERNIA, MERNIA).get(14) == 5)
want("label loops must-fail: an alias whose store title no shop row has binds nothing (stays red)",
     14 not in alias_with(MERNIA, "alias\tfossil_gardener_underwater\t5\tNo Such Store\n"))
want("label loops must-fail: an alias on op 6 binds nothing (the script's when() refuses it)",
     14 not in alias_with(MERNIA, "alias\tfossil_gardener_underwater\t6\tFarming Supplies\n"))
want("label loops must-fail: thieving's listed-npc loop taken out binds no thieving.tsv npc",
     loops_with({o.THIEVING_KT: [("                if (bindPickpocket(npc, pickpocket, registeredNpcs)) listedNpcs++\n", "")]})
     == ALL_LOOPS[:3])
want("label loops must-fail: a commented-out binding line counts no more",
     loops_with({o.GE_KT: [("            onOpLocSlot(type, slot) { openCollectionBox() }\n",
                            "            // onOpLocSlot(type, slot) { openCollectionBox() }\n")]})
     == ["bank chest Use", "shops.tsv", "thieving.tsv"])
saved_ll = o.LABEL_LOOPS
try:
    o.LABEL_LOOPS = []
    lb0 = LB()
    o.bind_label_loops(HERE_ROOT, lb0, LL_TYPES, LL_SYMS)
    want("label loops must-fail: without the rows nothing is bound", not lb0.got)
finally:
    o.LABEL_LOOPS = saved_ll

with tempfile.TemporaryDirectory() as d:
    def call(args, cwd=None, timeout=0):
        return subprocess.CompletedProcess(args, 1, "", "boom")
    want("a scan that fails is RED", (lambda r: r[0] is False and "boom" in r[1])(o.run(d, d, d, d, call)))
print(f"{len(bad)} failed")
print(f"OP-NEW-FIXTURES cases={len(cases)} passed={len(cases) - len(bad)}")
sys.exit(1 if bad else 0)
