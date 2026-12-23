#!/usr/bin/env python3
"""Fixtures for table_rows.py and affected_tests.py's "rows", "bosslist" and "gradle" rules: must-pass and must-fail.

Each table: a new row under a new key picks only that key; the seeded mistakes (a new row over an old key, rows
moved, a changed head or default, a line the loader won't take, an id with no name, a changed shared table, a .sym
id used again) fall back. Then the rules on made-up repositories, and the table list against the real tree.
Usage: python3 -I tools/ci/table_rows_test.py
"""
import os
import re
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import table_rows as t  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(HERE))
NPCS = {1: "goblin", 2: "imp", 3: "duke", 4: "hydra"}

DROP = """# head comment
shared\tgem
main\t1623\t1\t1\t0\t1\t4\t# uncut_sapphire

table\t1\t# Goblin
always\t526\t1\t1\t0\t# big_bones
main\t995\t1\t5\t0\t1\t10\t# gold_coins
sharedref\tgem\t1\t100

table\t2\t# Imp
main\t1\t1\t1\t0\t1\t2\t# imp_hat
"""
DUKE = "\ntable\t3\t# Duke\nmain\t4087\t5\t7\t0\t1\t100\t# dragon_platelegs\ntertiary\t28333\t1\t1\t0\t5\t129\t# duke_tablet\n"
CLUE = "# clue rows\nclue\teasy\t1\t1\t64\t# Goblin\nclue\thard\t2\t1\t128\t# Imp\n"
NPCS_TOML = "[[config]]\nnpc = 'goblin'\nexamine = \"A goblin.\"\n\n[[config]]\nnpc = 'imp'\nattack_anim = 10\n"
SYM = "10\tgoblin_varp\n11\timp_varp\n"


def case_rows(kind, old, new, npcs=NPCS):
    return t.diff(kind, old, new, npcs)


def added(r):
    return None if r is None else sorted(r.added)


CASES = [
    # drop tables
    ("drop: a new table for a new npc is one new key, its npc only", added(case_rows("drop", DROP, DROP + DUKE)) == ["table 3"]
     and case_rows("drop", DROP, DROP + DUKE).added["table 3"] == {"duke"} and case_rows("drop", DROP, DROP + DUKE).names == set()),
    ("drop: comments only change nothing (the loader drops #...)", repr(case_rows("drop", DROP, DROP.replace("# gold_coins", "# coins"))) == repr(t.Rows({}, [], [], set()))),
    ("drop: a changed row names all of its table", (lambda r: r is not None and r.changed == ["table 1"] and {"goblin", "big_bones", "gold_coins"} <= r.names)(
        case_rows("drop", DROP, DROP.replace("main\t995\t1\t5", "main\t995\t2\t5")))),
    ("drop: a removed table names it", (lambda r: r is not None and r.removed == ["table 2"] and "imp" in r.names)(
        case_rows("drop", DROP, DROP.split("\ntable\t2")[0] + "\n"))),
    ("drop: SEEDED a new table over an old npc falls back", case_rows("drop", DROP, DROP + "\ntable\t1\nmain\t1\t1\t1\t0\t1\t2\n") is None),
    ("drop: SEEDED an npc in two tables falls back", case_rows("drop", DROP, DROP + "\ntable\t3,1\nmain\t1\t1\t1\t0\t1\t2\n") is None),
    ("drop: SEEDED rows moved falls back", case_rows("drop", DROP, DROP.replace("table\t1\t# Goblin", "TMP").replace("table\t2\t# Imp", "table\t1\t# Goblin").replace("TMP", "table\t2\t# Imp")) is None),
    ("drop: SEEDED a changed shared table falls back", case_rows("drop", DROP, DROP.replace("main\t1623\t1\t1\t0\t1\t4", "main\t1623\t1\t1\t0\t1\t8")) is None),
    ("drop: SEEDED a line the loader won't take falls back", case_rows("drop", DROP, DROP + DUKE.replace("main\t4087\t5\t7", "main\t4087\tfive\t7")) is None
     and case_rows("drop", DROP, DROP + DUKE.replace("tertiary", "tertary")) is None and case_rows("drop", DROP, DROP + DUKE.replace("\t100\t", "\t")) is None),
    ("drop: SEEDED an npc id with no name falls back", case_rows("drop", DROP, DROP + DUKE.replace("table\t3", "table\t9")) is None),
    ("drop: SEEDED a changed head (a line before the first table) falls back", case_rows("drop", DROP, "rolls\t2\n" + DROP) is None),
    ("drop: a row shifted into the next table changes both", (lambda r: r is not None and sorted(r.changed) == ["table 1", "table 2"])(
        case_rows("drop", DROP, DROP.replace("sharedref\tgem\t1\t100\n\ntable\t2\t# Imp\n", "\ntable\t2\t# Imp\nsharedref\tgem\t1\t100\n")))),
    ("drop: alwaysref outside a table falls back", case_rows("drop", DROP, "alwaysref\tgem\n" + DROP) is None),
    ("drop: alwaysref in a new table to a known shared table is a new key", added(case_rows("drop", DROP, DROP + DUKE + "alwaysref\tgem\n")) == ["table 3"]),
    ("drop: SEEDED alwaysref or sharedref to an unknown shared table falls back", case_rows("drop", DROP, DROP + DUKE + "alwaysref\tnone\n") is None
     and case_rows("drop", DROP, DROP + DUKE + "sharedref\tnone\t1\t10\n") is None),
    ("drop: SEEDED alwaysref to an empty shared table falls back", case_rows("drop", "shared\tempty\n" + DROP, "shared\tempty\n" + DROP + DUKE + "alwaysref\tempty\n") is None),
    ("drop: SEEDED a denominator 0 falls back (main, tertiary, sharedref)", case_rows("drop", DROP, DROP + DUKE.replace("\t1\t100\t", "\t1\t0\t")) is None
     and case_rows("drop", DROP, DROP + DUKE.replace("\t5\t129", "\t5\t0")) is None and case_rows("drop", DROP, DROP + DUKE + "sharedref\tgem\t1\t0\n") is None),
    ("drop: SEEDED rolls 0 (the table's or a line's) falls back", case_rows("drop", DROP, DROP + DUKE + "rolls\t0\n") is None
     and case_rows("drop", DROP, DROP + DUKE.replace("\t5\t129", "\t5\t129\t0")) is None),
    ("drop: SEEDED a number above the Int range falls back", case_rows("drop", DROP, DROP + DUKE.replace("4087", "4294967296")) is None),
    ("drop: SEEDED an npc id written 03 (the loader's 3) falls back", case_rows("drop", DROP, DROP + DUKE.replace("table\t3", "table\t03")) is None),
    ("drop: SEEDED a removed shared table falls back", case_rows("drop", DROP, DROP.replace("shared\tgem\nmain\t1623\t1\t1\t0\t1\t4\t# uncut_sapphire\n", "")) is None),
    ("drop: a changed row's old text names count (a removed item's name)", (lambda r: r is not None and "gold_coins" in r.names)(
        case_rows("drop", DROP, DROP.replace("main\t995\t1\t5\t0\t1\t10\t# gold_coins\n", "")))),
    # clue drops
    ("clue: a new row for a new npc is one new key", (lambda r: r is not None and sorted(r.added) == ["clue elite 3"] and r.added["clue elite 3"] == {"duke"})(
        case_rows("clue", CLUE, CLUE + "clue\telite\t3\t1\t160\t# Duke\n"))),
    ("clue: a new tier for an old npc is new, under that npc's name", (lambda r: r is not None and r.added == {"clue elite 1": {"goblin"}})(
        case_rows("clue", CLUE, CLUE + "clue\telite\t1\t1\t160\n"))),
    ("clue: SEEDED the same tier and npc again falls back", case_rows("clue", CLUE, CLUE + "clue\teasy\t3,1\t1\t64\n") is None),
    ("clue: SEEDED a changed rate is a change", (lambda r: r is not None and r.changed == ["clue easy 1"] and "goblin" in r.names)(
        case_rows("clue", CLUE, CLUE.replace("1\t64", "1\t65")))),
    ("clue: SEEDED a bad number or a stray line falls back", case_rows("clue", CLUE, CLUE + "clue\televen\t3\t1\tx\n") is None
     and case_rows("clue", CLUE, CLUE + "clues\televen\t3\t1\t9\n") is None),
    ("clue: SEEDED a denominator 0 or an npc written 01 falls back", case_rows("clue", CLUE, CLUE + "clue\telite\t3\t1\t0\n") is None
     and case_rows("clue", CLUE, CLUE + "clue\telite\t01\t1\t64\n") is None),
    ("clue: SEEDED rows moved falls back", case_rows("clue", CLUE, "# clue rows\n" + "\n".join(reversed(CLUE.strip().splitlines()[1:])) + "\n") is None),
    # npcs.toml
    ("npcs: a new block is its npc only", (lambda r: r is not None and r.added == {"npc duke": {"duke"}} and r.names == set())(
        case_rows("npcs", NPCS_TOML, NPCS_TOML + "\n[[config]]\nnpc = 'duke'\nattack_anim = 10176\ndeath_anim = 'npc_duke_death'\n"))),
    ("npcs: a changed block names its npc and its values, not its keys", (lambda r: r is not None and r.changed == ["npc imp"] and r.names == {"imp", "imp_attack_seq"})(
        case_rows("npcs", NPCS_TOML, NPCS_TOML.replace("attack_anim = 10", "attack_anim = 'imp_attack_seq'")))),
    ("npcs: SEEDED a second block for an old npc falls back", case_rows("npcs", NPCS_TOML, NPCS_TOML + "\n[[config]]\nnpc = 'goblin'\nexamine = \"x\"\n") is None),
    ("npcs: SEEDED a changed default (a key before the first block) falls back", case_rows("npcs", NPCS_TOML, "freeze_resistance = 10\n" + NPCS_TOML) is None),
    ("npcs: SEEDED another table, a block without npc, a multi-line string fall back",
     case_rows("npcs", NPCS_TOML, NPCS_TOML + "\n[defaults]\nx = 1\n") is None and case_rows("npcs", NPCS_TOML, NPCS_TOML + "\n[[config]]\nexamine = 'x'\n") is None
     and case_rows("npcs", NPCS_TOML, NPCS_TOML + "\n[[config]]\nnpc = 'duke'\nexamine = '''a\nb'''\n") is None),
    ("npcs: SEEDED blocks moved falls back", case_rows("npcs", NPCS_TOML, NPCS_TOML.split("\n\n")[1] + "\n\n" + NPCS_TOML.split("\n\n")[0] + "\n") is None),
    # .sym
    ("sym: a new name under a new id is that name only", (lambda r: r is not None and r.added == {"duke_varp": {"duke_varp"}})(case_rows("sym", SYM, SYM + "12\tduke_varp\n"))),
    ("sym: inserted in the middle, the old rows keep their order", added(case_rows("sym", SYM, "10\tgoblin_varp\n12\tduke_varp\n11\timp_varp\n")) == ["duke_varp"]),
    ("sym: SEEDED an old id under a new name falls back", case_rows("sym", SYM, SYM.replace("11\timp_varp", "11\tduke_varp")) is None
     and case_rows("sym", SYM, SYM + "11\tduke_varp\n") is None),
    ("drop, sym: a key twice falls back (the order check sees it too)", case_rows("sym", SYM, SYM + "10\tgoblin_varp\n") is None),
    ("sym: SEEDED an old name under a new id falls back", case_rows("sym", SYM, SYM + "12\timp_varp\n") is None),
    ("sym: SEEDED a line without a tab falls back", case_rows("sym", SYM, SYM + "12 duke_varp\n") is None),
    ("sym: SEEDED an id written 012, or no number, falls back", case_rows("sym", SYM, SYM + "012\tduke_varp\n") is None
     and case_rows("sym", SYM, SYM + "twelve\tduke_varp\n") is None),
    ("sym: a component id <interface>:<n> is read", added(case_rows("sym", "a:1\ta:one\n", "a:1\ta:one\na:2\ta:two\n")) == ["a:two"]),
    # Two new rows under one new key: the duplicate-key guard is the only check that sees them.
    ("npcs, sym, drop: SEEDED two new rows under one new key fall back",
     case_rows("npcs", NPCS_TOML, NPCS_TOML + "\n[[config]]\nnpc = 'duke'\nattack_anim = 1\n\n[[config]]\nnpc = 'duke'\nattack_anim = 2\n") is None
     and case_rows("sym", SYM, SYM + "12\tduke_varp\n13\tduke_varp\n") is None
     and case_rows("drop", DROP, DROP + "\nshared\tnew\nmain\t1\t1\t1\t0\t1\t2\nshared\tnew\nmain\t1\t1\t1\t0\t1\t2\n") is None),
    ("sym: SEEDED two new names on one new id fall back", case_rows("sym", SYM, SYM + "12\tduke_varp\n12\thydra_varp\n") is None),
    ("npcs: SEEDED another table holding an npc falls back", case_rows("npcs", NPCS_TOML, NPCS_TOML + "\n[[other]]\nnpc = 'duke'\n") is None),
]


def loader_kinds():
    """The line kinds NpcDropTables.load takes on this tree."""
    text = open(os.path.join(ROOT, "api/death/src/main/kotlin/org/rsmod/api/death/NpcDropTables.kt"), encoding="utf-8").read()
    return set(re.findall(r'^\s*"(\w+)" ->', text, re.M))


def class_names():
    out = set()
    for dp, dns, fns in os.walk(ROOT):
        dns[:] = [d for d in dns if d not in (".git", "build", ".gradle", ".data")]
        if "/src/integration/" in dp.replace(os.sep, "/") + "/":
            out |= {f[:-3] for f in fns if f.endswith("Test.kt")}
    return out


def fake_repo(base_files, changes, no_rows=False):
    """affected_tests.py on a made-up repository: base_files committed, then changes -> (first line, notes, picked classes).
    A file given as bytes is written as is. no_rows: with AFFECTED_NO_ROWS=1 (no table read by row: main's rule)."""
    with tempfile.TemporaryDirectory() as d:
        def git(*a):
            subprocess.run(["git", "-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false", "-c", "core.autocrlf=false", *a],
                           cwd=d, check=True, capture_output=True)

        def write(files):
            for path, text in files.items():
                os.makedirs(os.path.dirname(os.path.join(d, path)), exist_ok=True)
                if isinstance(text, bytes):
                    with open(os.path.join(d, path), "wb") as f:
                        f.write(text)
                    continue
                with open(os.path.join(d, path), "w", encoding="utf-8", newline="\n") as f:
                    f.write(text)

        write(base_files)
        git("init", "-q", "-b", "base")
        git("add", "-A")
        git("commit", "-q", "-m", "base")
        git("checkout", "-q", "-b", "work")
        write(changes)
        git("add", "-A")
        git("commit", "-q", "-m", "change")
        env = {k: v for k, v in os.environ.items() if k != "AFFECTED_NO_ROWS"}
        if no_rows:
            env["AFFECTED_NO_ROWS"] = "1"
        r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "affected_tests.py"), "base"], cwd=d, capture_output=True, text=True, env=env)
        rows = []
        p = os.path.join(d, ".data/ci/selection.tsv")
        if os.path.exists(p):
            rows = [x.rstrip("\n").split("\t") for x in open(p, encoding="utf-8")][1:]
        lines = r.stdout.splitlines()
        return (lines[0] if lines else r.stderr[-300:]), lines[1:], {c.split(".")[-1] for _m, c, _w in rows}


def kt_test(pkg, cls, body=""):
    return f"package {pkg}\n{body}\nclass {cls} {{\n    @Test\n    fun works() {{}}\n}}\n"


BOSSES = "content/bosses/src/"
SPEC_KT = BOSSES + "main/kotlin/org/rsmod/content/bosses/spec/BossSpec.kt"
SPEC_LIST = 'package org.rsmod.content.bosses.spec\npublic object BossSpecFiles {\n    public val all: List<String> = listOf(\n            "obor",\n{extra}        )\n    public val quest: List<String> =\n        listOf(\n            "flambeed",\n        )\n}\n'
REPO = {
    SPEC_KT: SPEC_LIST.replace("{extra}", ""),
    "content/bosses/specs/obor.toml": 'key = "obor"\n',
    "content/bosses/specs/giant.toml": 'key = "giant"\n',  # a draft spec, not in the list
    BOSSES + "main/kotlin/org/rsmod/content/bosses/Engine.kt": "package org.rsmod.content.bosses\nimport org.rsmod.content.bosses.spec.BossSpecFiles\nval x = BossSpecFiles.all\n",
    BOSSES + "integration/kotlin/OborFightTest.kt": kt_test("org.rsmod.content.bosses", "OborFightTest"),
    "content/bosses/build.gradle.kts": "dependencies {\n    implementation(projects.api.death)\n    integrationImplementation(projects.api.player)\n}\n",
    "content/other/far/src/main/kotlin/Far.kt": "package org.rsmod.content.far\nimport org.rsmod.content.bosses.Engine\n",
    "content/other/far/src/integration/kotlin/FarTest.kt": kt_test("org.rsmod.content.far", "FarTest", "import org.rsmod.content.far.Far\nimport org.rsmod.content.bosses.spec.BossSpecFiles"),
    "content/other/far/build.gradle.kts": "dependencies {\n    implementation(projects.content.bosses)\n}\n",
    ".data/symbols/varp.sym": "10\tgoblin_varp\n",
    "content/other/far/src/main/kotlin/Varps.kt": 'package org.rsmod.content.far\nval v = find("hydra_ring_pieces")\n',
    "content/other/far/src/integration/kotlin/VarpTest.kt": kt_test("org.rsmod.content.far", "VarpTest", "import org.rsmod.content.far.v"),
    # A whole-table test of .data/symbols/ (table_rows.tsv), named by nothing here.
    "api/cache/src/integration/kotlin/VarpBitCollisionTest.kt": kt_test("org.rsmod.api.cache", "VarpBitCollisionTest"),
}
GRADLE = REPO["content/bosses/build.gradle.kts"]

# Drop tables on a made-up repository: two real npc ids (the parser reads this tree's npc.sym), a file naming each npc
# and one naming an item, each with its test; a test that reads the file by its name; the whole-table test.
_REAL = sorted((i, n) for i, n in t.npc_names().items() if re.fullmatch(r"[a-z]+_[a-z_]+", n))[:3]
(N1, NAME1), (N2, NAME2), (N3, NAME3) = _REAL
DROP_PATH = "api/death/src/main/resources/org/rsmod/api/death/drop_tables.tsv"
DROPS = f"table\t{N1}\nmain\t995\t1\t5\t0\t1\t10\t# shiny_coins\n\ntable\t{N2}\nmain\t1\t1\t1\t0\t1\t2\n"
DROP_REPO = {
    **REPO,
    DROP_PATH: DROPS,
    "content/other/far/src/main/kotlin/Npcs.kt": f'package org.rsmod.content.far\nval a = find("{NAME1}")\nval b = find("{NAME2}")\nval c = find("{NAME3}")\n',
    "content/other/far/src/integration/kotlin/NpcsTest.kt": kt_test("org.rsmod.content.far", "NpcsTest", "import org.rsmod.content.far.a"),
    "content/other/far/src/main/kotlin/Coins.kt": 'package org.rsmod.content.far\nval coins = find("shiny_coins")\n',
    "content/other/far/src/integration/kotlin/CoinsTest.kt": kt_test("org.rsmod.content.far", "CoinsTest", "import org.rsmod.content.far.coins"),
    "content/other/far/src/integration/kotlin/ReadsDropsTest.kt": kt_test("org.rsmod.content.far", "ReadsDropsTest", 'val f = "drop_tables.tsv"'),
    "api/death/src/integration/kotlin/DropTablesLoadTest.kt": kt_test("org.rsmod.api.death", "DropTablesLoadTest"),
}


CHAIN_REPO = {
    **REPO,
    ".data/symbols/varp.sym": "10\tgoblin_varp\n11\tchain_varp\n",
    "content/other/chain/src/main/kotlin/Chain.kt": 'package org.rsmod.content.chain\nval cv = find("chain_varp")\n',
    "content/other/chain/build.gradle.kts": "dependencies {\n}\n",
    "content/other/top/src/main/kotlin/Top.kt": "package org.rsmod.content.top\nimport org.rsmod.content.chain.cv\nval tv = cv\n",
    "content/other/top/src/integration/kotlin/ChainTest.kt": kt_test("org.rsmod.content.top", "ChainTest", "import org.rsmod.content.top.tv"),
    "content/other/top/build.gradle.kts": "dependencies {\n    implementation(projects.content.other.chain)\n}\n",
}


def narrowed(r, path):
    return any(x.strip().startswith(f"narrowed rows {path}") for x in r[1])

REPO_CASES = [
    ("gradle: an added test-only dependency picks its own module only", lambda: (lambda r: "OborFightTest" in r[2] and "FarTest" not in r[2])(
        fake_repo(REPO, {"content/bosses/build.gradle.kts": GRADLE.replace("}\n", "    // why\n    integrationImplementation(projects.content.other.animLog)\n    integrationImplementation(libs.openrs2.cache)\n}\n")}))),
    ("gradle: SEEDED an added implementation dependency still reaches its users", lambda: "FarTest" in fake_repo(
        REPO, {"content/bosses/build.gradle.kts": GRADLE.replace("}\n", "    implementation(projects.content.other.animLog)\n}\n")})[2]),
    ("gradle: SEEDED a changed or removed test-only line still reaches its users", lambda: "FarTest" in fake_repo(
        REPO, {"content/bosses/build.gradle.kts": GRADLE.replace("api.player", "api.npc")})[2]),
    ("gradle: SEEDED a comment-only change still reaches its users", lambda: "FarTest" in fake_repo(
        REPO, {"content/bosses/build.gradle.kts": GRADLE.replace("}\n", "    // just words\n}\n")})[2]),
    ("bosslist: an appended key with its new spec file counts as that spec", lambda: (lambda r: "OborFightTest" in r[2] and "FarTest" not in r[2] and any("bosslist" in x for x in r[1]))(
        fake_repo(REPO, {SPEC_KT: SPEC_LIST.replace("{extra}", '            "duke",\n'), "content/bosses/specs/duke.toml": 'key = "duke"\n'}))),
    ("bosslist: SEEDED an appended key whose spec file isn't new still reaches the list's users", lambda: "FarTest" in fake_repo(
        REPO, {SPEC_KT: SPEC_LIST.replace("{extra}", '            "giant",\n')})[2]),
    ("bosslist: SEEDED the same key twice still reaches the list's users", lambda: "FarTest" in fake_repo(
        REPO, {SPEC_KT: SPEC_LIST.replace("{extra}", '            "obor",\n')})[2]),
    ("bosslist: SEEDED a key put in the middle, or into the quest list, still reaches the list's users", lambda: "FarTest" in fake_repo(
        REPO, {SPEC_KT: SPEC_LIST.replace("{extra}", "").replace('            "obor",\n', '            "duke",\n            "obor",\n'), "content/bosses/specs/duke.toml": "x\n"})[2]
        and "FarTest" in fake_repo(REPO, {SPEC_KT: SPEC_LIST.replace("{extra}", "").replace('"flambeed",\n', '"flambeed",\n            "duke",\n'), "content/bosses/specs/duke.toml": "x\n"})[2]),
    ("sym: a new name a changed file uses picks that file's tests, and the whole-table tests", lambda: (lambda r: {"VarpTest", "VarpBitCollisionTest"} <= r[2] and not r[0].startswith("mode=full"))(
        fake_repo(REPO, {".data/symbols/varp.sym": "10\tgoblin_varp\n11\thydra_ring_pieces\n"}))),
    ("sym: SEEDED a new name nobody uses falls back to the names rule (no test: everything)", lambda: fake_repo(
        REPO, {".data/symbols/varp.sym": "10\tgoblin_varp\n11\tnobody_uses_this\n"})[0].startswith("mode=full")),
    ("sym: SEEDED an old name nobody uses under a new id falls back (everything)", lambda: fake_repo(
        REPO, {".data/symbols/varp.sym": "12\tgoblin_varp\n"})[0].startswith("mode=full")),
    ("sym: SEEDED a removed name nobody uses falls back (everything)", lambda: fake_repo(
        {**REPO, ".data/symbols/varp.sym": "10\tgoblin_varp\n11\tbarrows_door_c\n"}, {".data/symbols/varp.sym": "10\tgoblin_varp\n"})[0].startswith("mode=full")),
    ("sym: SEEDED a new name only a file no test reaches uses falls back (everything)", lambda: fake_repo(
        {**REPO, "content/other/far/src/main/kotlin/Lonely.kt": 'package org.rsmod.content.lonely\nval v = find("lonely_varp")\n'},
        {".data/symbols/varp.sym": "10\tgoblin_varp\n11\tlonely_varp\n"})[0].startswith("mode=full")),
    ("sym: SEEDED a line-ending change (CRLF) is not read as no change", lambda: not narrowed(fake_repo(
        REPO, {".data/symbols/varp.sym": "10\tgoblin_varp\r\n"}), ".data/symbols/varp.sym")),
    ("gradle: SEEDED a test-only dependency beside a runtimeOnly line still reaches its users", lambda: "FarTest" in fake_repo(
        REPO, {"content/bosses/build.gradle.kts": GRADLE.replace("}\n", "    integrationImplementation(projects.api.npc)\n    runtimeOnly(projects.api.npc)\n}\n")})[2]),
    ("drop: a new table picks the tests of its npc's name, the whole-table test and the file's readers, nothing else", lambda: (
        lambda r: narrowed(r, DROP_PATH) and {"NpcsTest", "DropTablesLoadTest", "ReadsDropsTest"} <= r[2] and "CoinsTest" not in r[2])(
        fake_repo(DROP_REPO, {DROP_PATH: DROPS + f"\ntable\t{N3}\nmain\t2\t1\t1\t0\t1\t2\n"}))),
    ("drop: SEEDED a changed row gets main's rule (the names in it), plus the whole-table test", lambda: (
        lambda r: not narrowed(r, DROP_PATH) and {"CoinsTest", "DropTablesLoadTest"} <= r[2])(fake_repo(DROP_REPO, {DROP_PATH: DROPS.replace("\t1\t5\t0", "\t1\t6\t0")}))),
    ("drop: SEEDED a removed table gets main's rule, plus the whole-table test", lambda: (
        lambda r: not narrowed(r, DROP_PATH) and {"CoinsTest", "DropTablesLoadTest"} <= r[2])(fake_repo(DROP_REPO, {DROP_PATH: DROPS.split("\n\n")[1]}))),
    ("drop: SEEDED bad UTF-8 in a new row is not read by row", lambda: not narrowed(fake_repo(
        DROP_REPO, {DROP_PATH: DROPS.encode() + f"\ntable\t{N3}\nmain\t2\t1\t1\t0\t1\t2\t# \xff\n".encode("latin-1")}), DROP_PATH)),
    # A name whose nearest test is two files away (Chain.kt <- Top.kt <- ChainTest).
    ("sym: SEEDED a changed or removed name two files from its test gets main's rule (everything here)", lambda: fake_repo(
        CHAIN_REPO, {".data/symbols/varp.sym": "10\tgoblin_varp\n12\tchain_varp\n"})[0].startswith("mode=full")
        and fake_repo(CHAIN_REPO, {".data/symbols/varp.sym": "10\tgoblin_varp\n"})[0].startswith("mode=full")),
    ("sym: a new name two files from its test is followed that far", lambda: (lambda r: "ChainTest" in r[2] and not r[0].startswith("mode=full"))(
        fake_repo({**CHAIN_REPO, ".data/symbols/varp.sym": "10\tgoblin_varp\n"}, {".data/symbols/varp.sym": "10\tgoblin_varp\n11\tchain_varp\n"}))),
    ("sym: SEEDED a second name on an old id falls back and still picks the collision test", lambda: (
        lambda r: not narrowed(r, ".data/symbols/varp.sym") and {"VarpBitCollisionTest", "VarpTest"} <= r[2])(
        fake_repo(REPO, {".data/symbols/varp.sym": "10\tgoblin_varp\n10\thydra_ring_pieces\n"}))),
]

# The rule of this item: against main's rule (AFFECTED_NO_ROWS=1), the rows rule picks no fewer tests, except where every
# changed row of a table is new. Every table change of the cases above, both ways.
SUPERSET = [
    (REPO, {".data/symbols/varp.sym": "10\tgoblin_varp\n11\thydra_ring_pieces\n"}, True),
    (REPO, {".data/symbols/varp.sym": "12\tgoblin_varp\n"}, False),
    (REPO, {".data/symbols/varp.sym": "10\tgoblin_varp\n10\thydra_ring_pieces\n"}, False),
    (REPO, {".data/symbols/varp.sym": "10\tgoblin_varp\r\n"}, False),
    ({**REPO, ".data/symbols/varp.sym": "10\tgoblin_varp\n11\tbarrows_door_c\n"}, {".data/symbols/varp.sym": "10\tgoblin_varp\n"}, False),
    (CHAIN_REPO, {".data/symbols/varp.sym": "10\tgoblin_varp\n12\tchain_varp\n"}, False),
    (CHAIN_REPO, {".data/symbols/varp.sym": "10\tgoblin_varp\n"}, False),
    (DROP_REPO, {DROP_PATH: DROPS + f"\ntable\t{N3}\nmain\t2\t1\t1\t0\t1\t2\n"}, True),
    (DROP_REPO, {DROP_PATH: DROPS.replace("\t1\t5\t0", "\t1\t6\t0")}, False),
    (DROP_REPO, {DROP_PATH: DROPS.split("\n\n")[1]}, False),
    (DROP_REPO, {DROP_PATH: DROPS + f"\ntable\t{N1}\nmain\t2\t1\t1\t0\t1\t2\n"}, False),
]


def no_fewer_than_main():
    for base, change, only_new in SUPERSET:
        on, off = fake_repo(base, change), fake_repo(base, change, no_rows=True)
        if on[0].startswith("mode=full") or (not off[0].startswith("mode=full") and off[2] <= on[2]):
            continue
        if not only_new:
            return False
    return True


REPO_CASES.insert(0, ("rows: never fewer tests than main's rule except for new rows (every table change here, both ways)", no_fewer_than_main))


def main():
    bad = [name for name, ok in CASES if not ok]
    kinds = loader_kinds()
    if kinds != set(t.DROP_KINDS):
        bad.append(f"drop: the loader's kinds {sorted(kinds)} are not parse_drop's {sorted(t.DROP_KINDS)}")
    names = class_names()
    for where, kind, tests, _why in t.tables():
        if not where.endswith("/") and not os.path.exists(os.path.join(ROOT, where)):
            bad.append(f"table_rows.tsv: no file {where}")
        for c in tests:
            if c not in names:
                bad.append(f"table_rows.tsv: {where}: no test class {c}")
    for path, kind in (("api/death/src/main/resources/org/rsmod/api/death/drop_tables.tsv", "drop"),
                       ("api/death/src/main/resources/org/rsmod/api/death/clue_drops.tsv", "clue"),
                       ("api/cache-enricher/src/main/resources/org/rsmod/api/cache/enricher/npc/npcs.toml", "npcs"),
                       (".data/symbols/varp.sym", "sym")):
        text = open(os.path.join(ROOT, path), encoding="utf-8").read()
        if t.diff(kind, text, text) is None:
            bad.append(f"the real {path} doesn't read row by row: every change to it falls back")
    for name, run in REPO_CASES:
        try:
            if not run():
                bad.append(name)
        except Exception as e:  # noqa: BLE001
            bad.append(f"{name}: {e}")
    total = len(CASES) + len(REPO_CASES) + 2
    print(f"TABLE-ROWS-FIXTURES cases={total} bad={len(bad)}")
    for b in bad:
        print("  BAD " + b)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
