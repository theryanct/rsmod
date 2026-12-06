#!/usr/bin/env python3
"""Test-shortcut gate (2026-12-06). A quest test may not give() an obj that the quest itself hands
out (an npc/loc/drop in the quest's own package puts it in the player's inventory): the test must
earn it through the real step, or the playthrough proves nothing about that step. Starting supplies
(objs the quest never hands out: ores, tools, food, coins bought elsewhere) stay fine.

Hand-outs are read statically from each quest package under content/quests/src/main: the obj
argument of invAdd / invAddOrDrop / invReplace (replacement) / local give(...) helpers, resolved
through the package's `val x = find("sym")` refs and BaseObjs. A test's quests are the
`org.rsmod.content.quests.<pkg>` packages it imports.

Ratchet: tools/quest-check/give_shortcuts_baseline.tsv lists grandfathered (test file, obj) pairs.
A pair not in the baseline FAILS; a baseline pair that no longer occurs FAILS too (remove it: the
baseline only shrinks).
Usage: python3 -I tools/quest-check/give_shortcuts.py [--write-baseline] [--report]
"""
import os
import re
import sys

ROOT = os.getcwd()
MAIN = "content/quests/src/main/kotlin/org/rsmod/content/quests"
TESTS = "content/quests/src/integration/kotlin"
BASE_OBJS = "api/config/src/main/kotlin/org/rsmod/api/config/refs/BaseObjs.kt"
BASELINE = "tools/quest-check/give_shortcuts_baseline.tsv"

FIND_RX = re.compile(r'\bval\s+(\w+)\s*(?::\s*\w+\s*)?=\s*find\("([^"]+)"')
REF = r"((?:[A-Za-z_]\w*\.)*[A-Za-z_]\w*)"
GIVE_RXS = [
    re.compile(r"\binvAdd(?:OrDrop)?\(\s*\w+\s*,\s*" + REF + r"\s*[,)]"),
    re.compile(r"\binvAdd(?:OrDrop)?\(\s*(?:inv|objRepo)\s*=\s*\w+\s*,\s*(?:obj|type)\s*=\s*" + REF),
    re.compile(r"\binvReplace\(\s*\w+\s*,\s*" + REF + r"\s*,\s*[^,()]+,\s*" + REF + r"\s*[,)]"),
    re.compile(r"\bgive\(\s*" + REF + r"\s*[,)]"),
    re.compile(r"\bobjRepo\.add\(\s*" + REF + r"\s*,"),  # npc drops (rat's tail, silver feather)
]
QUEST_SPAWNS = "content/quests/src/main/resources/org/rsmod/content/quests/objs.toml"
SPAWN_RX = re.compile(r"^obj\s*=\s*'([^']+)'", re.M)
IMPORT_RX =re.compile(r"^import\s+org\.rsmod\.content\.quests\.(\w+)\.([\w.]+)$", re.M)
PLAY_RX = re.compile(r"\bplaythrough\(\s*([\w.]+)")
SUPPLIES = "tools/quest-check/give_shortcuts_supplies.txt"
TEST_GIVE_RX = re.compile(r'\bgive\(\s*"([^"]+)"')
SKIP_LOCAL = {"it", "obj", "item", "type", "reward", "clue", "this", "objs", "o"}


def read(p):
    with open(p, encoding="utf-8", errors="replace") as f:
        return f.read()


def kt_files(d):
    for dp, _, fns in os.walk(d):
        for fn in fns:
            if fn.endswith(".kt"):
                yield os.path.join(dp, fn)


def base_refs():
    p = os.path.join(ROOT, BASE_OBJS)
    return dict(FIND_RX.findall(read(p))) if os.path.exists(p) else {}


def handouts():
    """pkg -> {sym: 'File.kt:line'}"""
    base = base_refs()
    out = {}
    sp = os.path.join(ROOT, QUEST_SPAWNS)
    spawns = set(SPAWN_RX.findall(read(sp))) if os.path.exists(sp) else set()
    main = os.path.join(ROOT, MAIN)
    for pkg in sorted(os.listdir(main)):
        d = os.path.join(main, pkg)
        if not os.path.isdir(d):
            continue
        texts = [(p, read(p)) for p in kt_files(d)]
        local = {}
        for _, t in texts:
            local.update(FIND_RX.findall(t))
        got = {}
        for p, t in texts:
            for rx in GIVE_RXS:
                for m in rx.finditer(t):
                    ref = m.groups()[-1]
                    field = ref.split(".")[-1]
                    if "." not in ref and field in SKIP_LOCAL:
                        continue
                    sym = local.get(field) or base.get(field)
                    if sym is None:
                        continue  # not an obj ref (a local var / param): can't resolve statically
                    line = t.count("\n", 0, m.start()) + 1
                    got.setdefault(sym, f"{os.path.basename(p)}:{line}")
        # Quest ground items (QuestObjSpawns objs.toml) the package refers to: a PickUp step.
        for sym in spawns:
            if sym in local.values():
                got.setdefault(sym, "objs.toml spawn")
        out[pkg] = got
    return out


def scan():
    hand = handouts()
    supplies = set()
    sp = os.path.join(ROOT, SUPPLIES)
    if os.path.exists(sp):
        supplies = {l.split("#")[0].strip() for l in read(sp).splitlines()} - {""}
    rows = {}  # (test, obj) -> (count, where)
    tests = 0
    for p in sorted(kt_files(os.path.join(ROOT, TESTS))):
        if not p.endswith("PlaythroughTest.kt"):
            continue  # focused tests (cell gate, passages) may set state up; playthroughs must earn it
        t = read(p)
        gives = TEST_GIVE_RX.findall(t)
        if not gives:
            continue
        tests += 1
        # The quest(s) under test: the QuestDef passed to playthrough(...), resolved via imports.
        # Prerequisite quests' hand-outs (a Restless Ghost amulet in a later quest) are setup.
        quests = {q.split(".")[-1] for q in PLAY_RX.findall(t)}
        pkgs = sorted({pkg for pkg, path in IMPORT_RX.findall(t) if path.split(".")[-1] in quests} & set(hand))
        name = os.path.basename(p)
        for obj in gives:
            if obj in supplies:
                continue
            for pkg in pkgs:
                if obj in hand[pkg]:
                    key = (name, obj)
                    c, w = rows.get(key, (0, f"{pkg}/{hand[pkg][obj]}"))
                    rows[key] = (c + 1, w)
                    break
    return tests, rows


def main(argv):
    tests, rows = scan()
    calls = sum(c for c, _ in rows.values())
    files = len({k[0] for k in rows})
    if "--write-baseline" in argv:
        with open(os.path.join(ROOT, BASELINE), "w", encoding="utf-8", newline="\n") as f:
            f.write("# test_file\tobj\thanded_out_at (shrink-only; tools/quest-check/give_shortcuts.py)\n")
            for (n, o), (_, w) in sorted(rows.items()):
                f.write(f"{n}\t{o}\t{w}\n")
    base = set()
    bp = os.path.join(ROOT, BASELINE)
    if os.path.exists(bp):
        for line in read(bp).splitlines():
            if line and not line.startswith("#"):
                n, o = line.split("\t")[:2]
                base.add((n, o))
    new = sorted(set(rows) - base)
    gone = sorted(base - set(rows))
    print(f"GIVE-SHORTCUTS tests_with_give={tests} offending_files={files} pairs={len(rows)} "
          f"calls={calls} baseline={len(base)} new={len(new)} fixed_not_removed={len(gone)}")
    if "--report" in argv:
        for (n, o), (c, w) in sorted(rows.items()):
            print(f"  {n}\t{o}\tx{c}\t{w}")
    for n, o in new:
        print(f"  NEW {n}: give(\"{o}\") but the quest hands it out at {rows[(n, o)][1]}; earn it via the real step")
    for n, o in gone:
        print(f"  FIXED {n}: {o} no longer given; remove the row from {BASELINE}")
    return 1 if (new or gone) else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
