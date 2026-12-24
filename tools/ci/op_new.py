"""Menu options without a handler that a release adds (Ryan 12-22: "Yes you can"), for full_run_gate.py's check op_new.

Release run 51169767654 went red on its op coverage step: Thermy's crevice option "Peek" did nothing. That step reads the
running server. This is the cheap version before a ticket: the repo's own static scan (op_coverage.py --static) of
origin/main's merge base and of the release, and only what the release ADDS counts.

The scan can't see every way a handler is attached. Taught here: the boss specs' [arena] options, agility.tsv, and SWEEPS. A sweep
counts only while its code is still in the sources it judges. Anything else it can't see is RED: teach it here, with a test.

  op_new.py scan <sources> <cache> <out.json>    one scan, in a process of its own (the scan keeps global state)
"""
import hashlib
import json
import os
import re
import subprocess
import sys

TIMEOUT = 900
BASELINE, ALLOW = "op_coverage_baseline.tsv", "op_coverage_allow.tsv"
SPECS = os.path.join("content", "bosses", "specs")
ARENA = "content/bosses/src/main/kotlin/org/rsmod/content/bosses/toolkit/BossArena.kt"
AGILITY = "content/skills/agility/src/main/kotlin/org/rsmod/content/skills/agility/"
AGILITY_TSV = "content/skills/agility/src/main/resources/org/rsmod/content/skills/agility/agility.tsv"
# The code that turns agility.tsv into menu options, by fingerprint (first 16 of a sha256, comments and spacing left out).
# ANY edit to it is RED until somebody has read the edit, checked agility_locs and first_slot against it, and added the new one.
# [(file, first line of the part, first line after it (None = to the end), fingerprints read so far)]
AGILITY_CODE = [
    ("Agility.kt", "override fun ScriptContext.startup() {", "private suspend fun ProtectedAccess.obstacle(", {"9f464a653c156d0b"}),
    ("AgilityData.kt", "private val parsed: Parsed", None, {"e1be659be9b5af73"}),
    ("AgilityConfigs.kt", "object AgilityLocs :", "object AgilityQuestVarps :", {"b92b64ce1547d6c0"}),
]
AGILITY_ROWS = {"course": (None, 6), "obstacle": (3, 11), "shortcut": (1, 8)}  # {row kind: (column of its objects, columns it needs)}

# (source file, code that must be in it, kind, option labels, whose names: None = any type, else the pattern of a name in the file)
SWEEPS = [
    ("content/skills/prayer/src/main/kotlin/org/rsmod/content/skills/prayer/scripts/AltarPraying.kt",
     ("for (type in locTypes.values)", 'label.equals("Pray-at", ignoreCase = true)', "bind(type, index + 1)"),
     "loc", ("pray-at", "pray"), None),
    ("content/quests/src/main/kotlin/org/rsmod/content/quests/magearena/WildernessAccess.kt",
     ('for ((web, slashed) in WaLocs.webs) onLocOpLabel(locTypes, web, "Slash")',),
     "loc", ("slash",), r'find\("(\w+)"\) to find\("\w+"\)'),
    ("content/skills/crafting/src/main/kotlin/org/rsmod/content/skills/crafting/Tanning.kt",
     ("for ((npc, tier) in TanningNpcs.tiers)", "onOpNpc3(npc) { open(tier, npc) }"),
     "npc", ("trade", "tan-hides"), r'val \w+ = find\("(\w+)"\)'),
]


def code_only(text):
    """Kotlin without its comments: a commented-out sweep binds nothing."""
    return re.sub(r"(?m)(?:^|(?<=\s))//.*$", "", re.sub(r"/\*.*?\*/", "", text, flags=re.S))


def sweeps(root):
    """[(kind, labels, names or None)] of the sweeps whose code is in these sources."""
    out = []
    for path, marks, kind, labels, names in SWEEPS:
        try:
            with open(os.path.join(root, path), encoding="utf-8") as f:
                code = code_only(f.read())
        except FileNotFoundError:
            continue
        if all(m in code for m in marks):
            out.append((kind, labels, None if names is None else set(re.findall(names, code))))
    return out


def as_list(v):
    return [] if v is None else v if isinstance(v, list) else [v]


def arena_parts(root):
    """Which parts of an [arena] these sources attach: BossArena.kt must have the function AND call it for each spec."""
    try:
        with open(os.path.join(root, ARENA), encoding="utf-8") as f:
            code = code_only(f.read())
    except FileNotFoundError:
        return set()
    return {p for p in ("Entry", "Peek", "Exit", "Heal", "Notices")
            if re.search(rf"(?m)^\s*bind{p}\(spec\)\s*$", code) and f"fun ScriptContext.bind{p}(spec: BossSpec)" in code}


def arena_options(arena, parts):
    """(kind, name, label) of every option BossArena.kt binds from one spec's [arena]; without an area it binds none."""
    out = []
    if not arena.get("area"):
        return out
    for part in ("entry", "exit", "heal"):
        t = arena.get(part)
        if not isinstance(t, dict) or (part != "heal" and t.get("kind") != "loc_op"):
            continue
        if part == "exit" and not isinstance(t.get("land"), list):
            continue
        labels = as_list(t.get("op")) if part.capitalize() in parts else []
        labels += as_list(t.get("peek")) if part == "entry" and "Peek" in parts else []
        out += [("loc", n, o) for n in as_list(t.get("target")) for o in labels]
    entry = arena.get("entry")
    if isinstance(entry, dict) and "Peek" in parts:  # peek_npc is bound whatever the entry's kind
        out += [("npc", n, o) for n in as_list(entry.get("peek_npc")) for o in as_list(entry.get("peek_npc_op"))]
    # notices (#1530 item 8): bindNotices binds `op` on `loc` for a notice that has exactly one of say and scoreboard (any
    # other shape fails the boot, so it binds nothing here either). One label, one loc: no lists.
    out += [("loc", n, o) for n, o in arena_notices(arena, parts)]
    return out


def arena_notices(arena, parts):
    """(loc, op) of each notice of one spec's [arena] that counts as bound: the boot's shape (exactly one of say and
    scoreboard), and a `say` with words in it (an empty line says nothing: the option still does nothing visible).
    The scan also wants the loc placed at the arena (notice_placed): a spec line must not cover that loc type far away."""
    out = []
    if not arena.get("area") or "Notices" not in parts:
        return out
    notices = arena.get("notices")
    for t in notices if isinstance(notices, list) else []:
        if not (isinstance(t, dict) and isinstance(t.get("loc"), str) and isinstance(t.get("op"), str)):
            continue
        say, board = t.get("say"), t.get("scoreboard")
        if isinstance(say, str) == isinstance(board, str):
            continue
        if isinstance(say, str) and not say.strip():
            continue
        out.append((t["loc"], t["op"]))
    return out


NEAR = 3  # tiles around the area a notice's loc may stand on (a sign at the door, the loc's own size)


def notice_placed(area, placed, tid, children_of):
    """Whether loc type [tid] (itself or as a child of a placed multiloc) stands inside [area] = [[x1, z1], [x2, z2],
    level], or within NEAR tiles of it, on its level. [placed]: (kind, id, x, z, level, ...) of the cache's map."""
    try:
        (x1, z1), (x2, z2), level = area
        x1, x2, z1, z2, level = min(x1, x2), max(x1, x2), min(z1, z2), max(z1, z2), int(level)
    except (TypeError, ValueError):
        return False
    for p in placed:
        if (p[0] == "loc" and p[4] == level and x1 - NEAR <= p[2] <= x2 + NEAR and z1 - NEAR <= p[3] <= z2 + NEAR
                and (p[1] == tid or tid in children_of(p[1]))):
            return True
    return False


def fingerprint(text, start, end):
    """Of the code from [start] up to [end]; None when either isn't there exactly once."""
    code = " ".join(code_only(text).split())
    if code.count(start) != 1 or (end is not None and code.count(end) != 1):
        return None
    part = code[code.index(start):None if end is None else code.index(end)]
    return hashlib.sha256(part.encode("utf-8")).hexdigest()[:16] if part else None


def agility_locs(root):
    """(objects of agility.tsv that Agility.kt binds, what this check can't read). Unread code or rows: nothing counts as bound."""
    try:
        with open(os.path.join(root, AGILITY_TSV), encoding="utf-8") as f:
            lines = f.read().split("\n")
    except FileNotFoundError:
        return [], []
    unread, out = [], set()
    for name, start, end, known in AGILITY_CODE:
        try:
            with open(os.path.join(root, AGILITY + name), encoding="utf-8") as f:
                got = fingerprint(f.read(), start, end)
        except FileNotFoundError:
            got = None
        if got not in known:
            unread.append(f"{name}: the code that binds agility.tsv changed ({got}); read it, then teach op_new.py")
    for x in lines:
        x = x.rstrip()
        if not x or x.startswith("#"):
            continue
        c = x.split("\t")
        col, least = AGILITY_ROWS.get(c[0], (None, None))
        if least is None or len(c) < least:
            unread.append(f"agility.tsv: can't read the row '{x[:60]}'")
        elif col is not None:
            out.update(c[col].split(","))
    return ([], unread) if unread else (sorted(out), [])


def first_slot(ops):
    """The one option Agility.kt binds: the first that isn't Examine."""
    return next((i + 1 for i, op in enumerate(ops[:5]) if op is not None and op.lower() != "examine"), None)


def bind_agility(root, b, types, syms, unread):
    names, cant = agility_locs(root)
    unread += cant
    for name in names:
        tid = syms["loc"].get(name)
        slot = first_slot(types["loc"][tid]["ops"]) if tid in types["loc"] else None
        if slot:
            b.add("loc", ("loc", tid), slot, "agility.tsv")
        else:
            unread.append(f"agility.tsv: loc {name} has no option to bind")


def bare(name):
    return re.sub(r" \(\d+\)$", "", name)


def swept(kind, name, label, found, child_names=()):
    names = {bare(name), *child_names}
    return any(kind == k and label.strip().lower() in labels and (only is None or names & only) for k, labels, only in found)


def square(at):
    x, z = (int(v) for v in at.split(",")[:2])
    return str(((x >> 6) << 8) | (z >> 6))


def new_gaps(base, head, known_base, known_head):
    """The rows [head] has and [base] has not, and known real gaps that now stand in more places. The repo's own gap list
    ({key: map squares}) says which old rows the running server really misses; what it lists passes the release run."""
    out = []
    for key, row in sorted(head.items()):
        old, k = base.get(key), (row["kind"], row["id"], row["op"].rstrip("?"), row["label"])
        if old is None:
            if square(row["at"]) not in known_head.get(k, ()):
                out.append(row)
        elif row["n"] > old["n"] and k in known_head and len(known_head[k]) <= len(known_base.get(k, ())):
            out.append({**row, "more": row["n"] - old["n"]})
    return out


def scan(root, cache, out):
    """In a process of its own: run the repo's scan with the arena options added; write rows and options it couldn't place."""
    tool = os.path.join(root, "tools", "quest-check")
    sys.dont_write_bytecode = True
    sys.path.insert(0, tool)
    import tomllib
    import op_coverage as oc
    unread, inner, seen, maps = [], oc.scan_specs, [], []
    inner_map = getattr(oc, "load_map", None)
    if inner_map is not None:
        def keep_map(cache):  # the scan reads the map before the specs: keep its placements for the notices
            got = inner_map(cache)
            maps.append(got[0])
            return got
        oc.load_map = keep_map

    def with_arenas(b, resolver, types, syms):
        n = inner(b, resolver, types, syms)
        seen.append(syms)
        folder, parts = os.path.join(root, SPECS), arena_parts(root)
        for f in sorted(os.listdir(folder)) if os.path.isdir(folder) else []:
            if not f.endswith(".toml") or f == "schema.toml":
                continue
            with open(os.path.join(folder, f), "rb") as fh:
                arena = tomllib.load(fh).get("arena", {})
            notices = set(arena_notices(arena, parts))
            for kind, name, label in arena_options(arena, parts):
                tid = syms[kind].get(name)
                slot = oc.slot_of(types, kind, tid, label) if tid is not None else None
                if slot and (name, label) in notices and not (len(maps) == 1 and notice_placed(
                        arena.get("area"), maps[0], tid, lambda i: oc.children(types["loc"], types["loc"][i])
                        if i in types["loc"] else [])):
                    unread.append(f"{f}: notice loc {name} '{label}' is not placed in its arena (or {NEAR} tiles round it)")
                elif slot:
                    b.add(kind, (kind, tid), slot, f)
                else:
                    unread.append(f"{f}: {kind} {name} has no option '{label}'")
        bind_agility(root, b, types, syms, unread)
        return n

    oc.scan_specs = with_arenas
    tsv = out + ".tsv"
    if oc.main(["--static", "--report", "--quiet", "--cache", cache, "--tsv", tsv]) != 0 or len(seen) != 1:
        raise SystemExit("the repo's scan did not finish")
    names = {k: {i: n for n, i in seen[0][k].items()} for k in ("loc", "npc")}
    found, rows = sweeps(root), {}
    with open(tsv, encoding="utf-8") as f:
        for line in f.read().splitlines()[1:]:
            kind, name, op, label, n, at, via = (line.split("\t") + [""])[:7]
            if kind not in ("loc", "npc"):
                continue  # the release run judges placed objects and npcs only
            kids = re.search(r"child\(ren\) ([\d,]+)(\.\.\.)?", via)
            kid_names = [names[kind].get(int(i), i) for i in kids.group(1).split(",") if i] if kids else []
            if swept(kind, name, label, found, kid_names):
                continue
            tid = re.search(r"\((\d+)\)$", name).group(1)
            rows["\t".join((kind, tid, op, label))] = {"name": bare(name), "id": tid, "kind": kind, "op": op,
                                                       "label": label, "n": int(n), "at": at}
    with open(out, "w", encoding="utf-8", newline="\n") as f:
        json.dump({"rows": rows, "unread": unread}, f)


def listed(root, name):
    """{(kind, id, op, label): the fifth columns} of one of the repo's two lists."""
    out = {}
    with open(os.path.join(root, "tools", "quest-check", name), encoding="utf-8") as f:
        for x in f:
            c = x.rstrip("\n").split("\t")
            if len(c) >= 5 and not x.startswith("#"):
                out.setdefault(tuple(c[:4]), set()).add(c[4])
    return out


def judge(base, head, known_base, known_head, allow):
    """(ok, message) from two scans."""
    if not base["rows"] or not head["rows"]:
        return False, "did not run: a scan found no rows at all"
    bad = [r for r in new_gaps(base["rows"], head["rows"], known_base, known_head)
           if (r["kind"], r["id"], r["op"].rstrip("?"), r["label"]) not in allow]
    unread = sorted(set(head["unread"]) - set(base["unread"]))
    if not bad and not unread:
        return True, (f"no new menu option without a handler ({len(head['rows'])} old ones; "
                      f"base scan {len(base['rows'])})")
    text = unread + [f"{r['kind']} {r['name']} ({r['id']}) {r['op']} '{r['label']}' at {r['at']}"
            + (f", in {r['more']} more places" if "more" in r else "") for r in bad]
    return False, f"{len(text)} new menu option(s) without a handler: " + "; ".join(text[:12]) + \
        (f"; and {len(text) - 12} more" if len(text) > 12 else "")


def run(base_src, head_src, cache, work, call):
    """Both scans, then the verdict. [call] is the hook's own _run (it kills the whole tree on a timeout)."""
    got = []
    for name, src in (("base", base_src), ("head", head_src)):
        out = os.path.join(work, f"op-new-{name}.json")
        r = call([sys.executable, "-I", os.path.abspath(__file__), "scan", src, cache, out], cwd=work, timeout=TIMEOUT)
        if r.returncode or not os.path.isfile(out):
            return False, f"did not run on the {name}: " + (r.stderr or r.stdout).strip()[-250:]
        with open(out, encoding="utf-8") as f:
            got.append(json.load(f))
    return judge(*got, listed(base_src, BASELINE), listed(head_src, BASELINE), listed(head_src, ALLOW))


if __name__ == "__main__":
    if len(sys.argv) != 5 or sys.argv[1] != "scan":
        print(__doc__)
        sys.exit(2)
    scan(*sys.argv[2:])
