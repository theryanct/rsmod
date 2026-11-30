#!/usr/bin/env python3
"""COMPLETION VARS: quest vars that must hold their post-quest value however the quest was finished.

Ryan 2026-11-29: Elena (cache npc elena2, a multinpc on plaguecity_elena_at_home) was invisible
after `::questcomplete Plague City`, so Biohazard couldn't start; `::questcomplete Below Ice
Mountain` gave no Flex emote. Both vars are set by a mid-quest step that a command completion
skips. QuestDef(completionVars = ...) lists such vars; grantQuest (every completion path) and the
QuestCompletionVarsScript login fix-up raise them.

A quest var is a CASE when the quest's code writes it (setVar / VarPlayerIntMapSetter.set /
setVarbit / vars[x] = ... on its find() ref) and it isn't the quest's own progress var, and
either:
  multi   a cache multinpc / multiloc keys on it, its children differ visibly (an npc appears or
          vanishes, ops change: Travel, Enter, Attack, a postquest variant), and the var or one of
          those children is referenced by content outside the quest (a later quest, an area, a
          skill: someone depends on its post-quest value); or
  unlock  its name is unlock-shaped (emote_*, *unlock*, *permission*, *_access).
Each case must be declared in the quest's completionVars, or listed in
tools/quest-check/completion_vars_allow.tsv (quest_dir, var, owner, reason) with why it doesn't
need a post-quest value; other owners' undone cases sit there with reason "PENDING: ...". That
file should only shrink. Exit 1 on any unexplained case. Limitation: a write is found only when
the ref is followed by a value argument (`set(player, X.v, 1)`, `setVar(X.v, 1)`, `vars[X.v] =`);
single-argument helpers such as `setBit(X.v)` are not seen.

Usage: python3 -I tools/quest-check/completion_vars.py [--table] [--cache DIR] [--symbols DIR]
  --table  print every case (declared / allowlisted / unexplained) instead of only violations.
Writes .data/quest-check/completion_vars.tsv. Last line:
  completion-vars: D declared, A allowlisted (P pending), E unexplained
"""
import argparse, os, re, sys
from collections import defaultdict

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "tools", "npc-anims"))
from jagcache import Cache  # noqa: E402

QUESTS = os.path.join(ROOT, "content", "quests", "src", "main", "kotlin", "org", "rsmod", "content", "quests")
TOOLS = os.path.join(ROOT, "tools", "quest-check")
SKIP_DIRS = {"framework", "questcheck", "npcs"}
UNLOCK = re.compile(r"^emote_|_emote$|unlock|permission|_access\b|_access_")


def read_sym(path):
    out = {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            p = line.rstrip("\n").split("\t")
            if len(p) >= 2 and p[0].isdigit(): out[int(p[0])] = p[1]
    return out


class R:
    def __init__(s, b): s.b, s.i = b, 0
    def u8(s): v = s.b[s.i]; s.i += 1; return v
    def u16(s): v = (s.b[s.i] << 8) | s.b[s.i + 1]; s.i += 2; return v
    def u24(s): v = (s.b[s.i] << 16) | (s.b[s.i + 1] << 8) | s.b[s.i + 2]; s.i += 3; return v
    def s24(s): v = s.u24(); return v - (1 << 24) if v & 0x800000 else v
    def i32(s): v = int.from_bytes(s.b[s.i:s.i + 4], "big", signed=True); s.i += 4; return v
    def st(s): e = s.b.index(0, s.i); v = s.b[s.i:e].decode("latin1"); s.i = e + 1; return v
    def more(s): return s.i < len(s.b)


def _params(r):
    for _ in range(r.u8()):
        t = r.u8(); r.u24()
        if t == 1: r.st()
        elif t == 2: r.i += 8
        else: r.i32()


def _subop(r): r.u8(); r.u8(); r.st()
def _condop(r): r.u8(); r.u16(); r.u16(); r.i32(); r.i32(); r.st()
def _condsubop(r): r.u8(); r.u16(); r.u16(); r.u16(); r.i32(); r.i32(); r.st()
def _n16(v): return None if v == 0xFFFF else v


def _multi16(r, with_default):
    vbit, vrp = _n16(r.u16()), _n16(r.u16())
    if with_default: r.u16()
    return vbit, vrp, [_n16(r.u16()) for _ in range(r.u8() + 1)]


def decode_npc(b):
    """(ops, multi) per api/cache NpcTypeDecoder; multi = (varbit, varp, children) or None."""
    r = R(b); ops = [None] * 5; multi = None
    while r.more():
        c = r.u8()
        if c == 0: break
        if c in (1, 60): [r.u16() for _ in range(r.u8())]
        elif c in (61, 62): [r.i32() for _ in range(r.u8())]
        elif c in (2, 3): r.st()
        elif c == 12: r.u8()
        elif c in (13, 14, 15, 16, 18): r.u16()
        elif c in (17, 115, 117): [r.u16() for _ in range(4)]
        elif 30 <= c < 35: ops[c - 30] = r.st()
        elif c in (40, 41): [r.u16() for _ in range(2 * r.u8())]
        elif c in (93, 99, 107, 109, 111, 122, 123, 129, 130, 145, 147): pass
        elif c in (74, 75, 76, 77, 78, 79, 95, 97, 98, 103, 114, 116, 124, 126, 146): r.u16()
        elif c in (100, 101): r.u8()
        elif c == 251: _subop(r)
        elif c == 252: _condop(r)
        elif c == 253: _condsubop(r)
        elif c == 102:
            bits = r.u8()
            for k in range(bits.bit_length()):
                if bits & (1 << k):
                    r.i += 4 if r.b[r.i] & 0x80 else 2
                    r.i += 1 if r.b[r.i] < 128 else 2
        elif c in (106, 118): multi = _multi16(r, c == 118)
        elif c == 249: _params(r)
        else: raise ValueError(f"npc opcode {c}")
    return ops, multi


def decode_loc(b):
    """(ops, multi) per api/cache LocTypeDecoder."""
    r = R(b); ops = [None] * 5; multi = None
    while r.more():
        c = r.u8()
        if c == 0: break
        if c == 1: [(r.u16(), r.u8()) for _ in range(r.u8())]
        elif c == 5: [r.u16() for _ in range(r.u8())]
        elif c == 6: [(r.i32(), r.u8()) for _ in range(r.u8())]
        elif c == 7: [r.i32() for _ in range(r.u8())]
        elif c in (2, 3): r.st()
        elif c in (14, 15, 19, 28, 29, 39, 69, 75, 81, 91, 95, 96): r.u8()
        elif c in (17, 18, 21, 22, 23, 27, 62, 64, 73, 74, 89, 90, 94): pass
        elif c in (24, 61, 65, 66, 67, 68, 70, 71, 72, 82, 200): r.u16()
        elif 30 <= c < 35: ops[c - 30] = r.st()
        elif c in (40, 41): [r.u16() for _ in range(2 * r.u8())]
        elif c == 93: r.u8(); r.u16(); r.u8(); r.u16()
        elif c == 100: _subop(r)
        elif c == 101: _condop(r)
        elif c == 102: _condsubop(r)
        elif c == 78: r.u16(); r.u8(); r.u8()
        elif c == 79: r.u16(); r.u16(); r.u8(); r.u8(); [r.u16() for _ in range(r.u8())]
        elif c in (77, 92): multi = _multi16(r, c == 92)
        elif c in (97, 98):
            vbit, vrp = _n16(r.u16()), _n16(r.u16())
            if c == 98: r.s24()
            kids = [r.s24() for _ in range(r.u8() + 1)]
            multi = (vbit, vrp, [None if k == -1 else k for k in kids])
        elif c == 249: _params(r)
        else: raise ValueError(f"loc opcode {c}")
    return ops, multi


def multi_vars(cache_dir, sym_dir):
    """var name -> list of (kind, parent, visible, child names) over every multinpc / multiloc."""
    vb, vp = read_sym(os.path.join(sym_dir, "varbit.sym")), read_sym(os.path.join(sym_dir, "varp.sym"))
    c = Cache(cache_dir)
    out = defaultdict(list)
    for kind, group, dec, sym in (("npc", 9, decode_npc, "npc.sym"), ("loc", 6, decode_loc, "loc.sym")):
        names = read_sym(os.path.join(sym_dir, sym))
        types = {}
        for tid, d in c.group_files(2, group).items():
            try: types[tid] = dec(d)
            except Exception as e: print(f"{kind} {tid}: {e}", file=sys.stderr)
        for tid, (_, multi) in types.items():
            if not multi: continue
            vbit, vrp, kids = multi

            def look(k):
                if k is None: return ("NONE", ())
                ops = tuple(o for o in types.get(k, ([None] * 5, None))[0] if o and o.lower() != "hidden")
                return (names.get(k, str(k)), ops)
            looks = [look(k) for k in kids]
            first = looks[0]
            visible = any(l != first and ("NONE" in (l[0], first[0]) or l[1] != first[1]
                                          or l[0].endswith("postquest")) for l in looks[1:])
            children = {l[0] for l in looks if l[0] != "NONE"}
            var = vb.get(vbit) if vbit is not None else vp.get(vrp) if vrp is not None else None
            if var: out[var].append((kind, names.get(tid, str(tid)), visible, children))
    return out


def quest_sources():
    for q in sorted(os.listdir(QUESTS)):
        d = os.path.join(QUESTS, q)
        if not os.path.isdir(d) or q in SKIP_DIRS: continue
        text = ""
        for dp, _, fs in os.walk(d):
            for f in sorted(fs):
                if f.endswith(".kt"):
                    with open(os.path.join(dp, f), encoding="utf-8") as fh: text += fh.read() + "\n"
        yield q, text


VAL = re.compile(r"\bval\s+(\w+)\s*(?::[^=\n]*)?=")
CUT = re.compile(r"\n\s*(?:fun|object|class|private|internal|public|override)\b")
WRITE = re.compile(r"(?:\w*[sS]et\w*\(\s*(?:player\s*,|this\s*,|p\s*,)?|vars\[)\s*([\w.]+(?:\[[^\]]*\])?)\s*(?:\]\s*=|,)")
DECL = re.compile(r"CompletionVar\(\s*\{\s*(?:\w+\.)*(\w+)\s*\}")
STATE = re.compile(r"\b(?:varp|varbit)\s*=\s*\{\s*(?:\w+\.)*(\w+)\s*\}")
QNAME = re.compile(r"QuestDef\(\s*(?:\n\s*)*name\s*=\s*\"([^\"]+)\"")


def idents(text):
    """find() ref name per val identifier (a val holding a list maps to all its names)."""
    ident = defaultdict(set)
    parts = VAL.split(text)
    for i in range(1, len(parts), 2):
        seg = parts[i + 1]
        cut = CUT.search(seg)
        if cut: seg = seg[:cut.start()]
        for n in re.findall(r'find\("(\w+)"', seg): ident[parts[i]].add(n)
    return ident


def literal_index():
    """"name" literal -> set of content source paths (main sources only)."""
    idx = defaultdict(set)
    for base in ("content", "api"):
        for dp, dn, fs in os.walk(os.path.join(ROOT, base)):
            dn[:] = [x for x in dn if x not in ("build", "test", "integration", ".gradle")]
            for f in fs:
                if not f.endswith(".kt"): continue
                p = os.path.join(dp, f)
                with open(p, encoding="utf-8") as fh:
                    for m in re.finditer(r'"([a-z0-9_]+)"', fh.read()): idx[m.group(1)].add(p)
    return idx


def load_owners():
    owners = {}
    path = os.path.join(TOOLS, "quest_owners.tsv")
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                if line.startswith("#") or not line.strip(): continue
                p = line.rstrip("\n").split("\t")
                if len(p) >= 2: owners[p[0]] = p[1]
    return owners


def load_allow():
    allow = {}
    path = os.path.join(TOOLS, "completion_vars_allow.tsv")
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                if line.startswith("#") or not line.strip(): continue
                p = line.rstrip("\n").split("\t")
                if len(p) >= 4: allow[(p[0], p[1])] = (p[2], p[3])
    return allow


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--table", action="store_true")
    ap.add_argument("--cache", default=os.path.join(ROOT, ".data", "cache", "vanilla"))
    ap.add_argument("--symbols", default=os.path.join(ROOT, ".data", "symbols"))
    a = ap.parse_args()
    multis = multi_vars(a.cache, a.symbols)
    lits = literal_index()
    owners, allow = load_owners(), load_allow()
    rows = []
    for q, text in quest_sources():
        own = os.path.join(QUESTS, q) + os.sep
        ident = idents(text)
        state = {n for i in STATE.findall(text) for n in ident.get(i, ())}
        declared = {n for i in DECL.findall(text) for n in ident.get(i, ())}
        m = QNAME.search(text)
        qname = m.group(1) if m else q
        owner = owners.get(qname, "world")
        written = set()
        for w in WRITE.finditer(text):
            base = re.sub(r"\[.*", "", w.group(1)).split(".")[-1]
            written |= ident.get(base, set())
        written |= set(re.findall(r'setVar(?:bit|p)?\(\s*"(\w+)"', text))
        for var in sorted(written - state):
            why = None
            if UNLOCK.search(var):
                why = "unlock"
            elif any(vis for _, _, vis, _ in multis.get(var, ())):
                names = {var} | {p for _, p, _, _ in multis[var]} | {c for *_, cs in multis[var] for c in cs}
                ext = sorted({os.path.relpath(p, ROOT).replace(os.sep, "/") for n in names
                              for p in lits.get(n, ()) if not p.startswith(own)})
                if ext: why = "multi (" + ", ".join(ext[:3]) + ")"
            if not why: continue
            if var in declared: status, note = "declared", ""
            elif (q, var) in allow:
                o, note = allow[(q, var)]
                status = "pending" if note.startswith("PENDING") else "allowlisted"
            else: status, note = "UNEXPLAINED", ""
            rows.append((q, qname, owner, var, why, status, note))
    out_dir = os.path.join(ROOT, ".data", "quest-check")
    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, "completion_vars.tsv"), "w", encoding="utf-8") as f:
        f.write("quest_dir\tquest\towner\tvar\tcase\tstatus\tnote\n")
        for r in rows: f.write("\t".join(r) + "\n")
    bad = [r for r in rows if r[5] == "UNEXPLAINED"]
    for r in rows if a.table else bad:
        print("\t".join(r))
    for r in bad:
        print(f"{r[0]}: {r[3]} ({r[4]}) is set during play but not in {r[1]}'s completionVars "
              f"(owner {r[2]}): declare it, or allowlist it with a reason", file=sys.stderr)
    n = lambda s: sum(1 for r in rows if r[5] == s)
    print(f"completion-vars: {n('declared')} declared, {n('allowlisted') + n('pending')} allowlisted "
          f"({n('pending')} pending), {len(bad)} unexplained")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
