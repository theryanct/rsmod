#!/usr/bin/env python3
"""C1 op coverage: cache ops on placed locs and npcs in a built area with no handler.

v8 C1 / v7 section 4. Source of truth (default, CI): the live server's ::unboundops dump, written
headless by tools/ci/boot-test.sh (UNBOUNDOPS=1) in Batch boot: `--runtime .data/logs` reads
unbound-ops-c1.tsv (unbound loc/npc ops per map square, after binds of every kind, content groups,
multi children and OpInterceptors) and unbound-ops-squares.tsv (built area: A = a placed loc/npc
with a type-level script, B = content-group-only scripting too). C1 uses area A. A loc row whose
shown type has op19 0 in the enriched cache is not judged (the client shows it no menu); runtime mode
needs that cache (--cache / $RSMOD_CACHE / .data/cache/enriched), and fails (exit 2) without it.
  Row key: (kind, spawned base id, opN, label, map square); multi children without a handler of
  their own collapse into their base's key, and a type placed in a square new to the built area is
  a new key.
  - allow list `op_coverage_allow.tsv` (kind, base, opN, label, reason; any square): by-design ops,
    at most 20% of the report's rows; region notes / unbound-ops-notes.tsv rows are NOT coverage.
  - baseline `op_coverage_baseline.tsv` (kind, base, opN, label, square, name): the real gaps of
    the first report (--write-baseline), shrink-only (tools/ci/baseline_ratchet.py).
  The 6 historic plain escapes are replayed against both lists on every run (HISTORIC).
  Fails on any row in neither. --report never fails. NOT part of S1 (the gradle-free local check):
  it needs a boot. Ground obj ops are out of scope: the dump scans map/spawned locs and npcs only.

Static mode (`--static`, diagnostic only, not a gate) is the first-report scan below; it cannot see
binds made by sweeps over every type or data tables, so its gaps over-count.

Static mode, as first written: For every loc placed on the map, npc and obj spawned by a content
toml, inside a "built area" map square, each op1-op5 label the client shows must reach a handler
the way LocInteractions / NpcInteractions / ObjInteractions.opTrigger look one up:

  multiloc / multinpc child type -> child's content group -> base type -> base's content group,
  then the default scripts (PvN combat op2 "Attack", ObjTakePlugin op3 "Take") and the
  OpInterceptors fallbacks (doors, ladders, containers, trapdoors, tool scenery, gangplanks,
  loc_transports.tsv), whose auditCovers predicates are ported below.

A multiloc / multinpc is checked through every child's ops; a handler on any level covers an op.
Op and ap binds both count.

Data comes from the enriched cache (server-added locs, TypeEditor op edits, content groups):
`--cache DIR`, else $RSMOD_CACHE, else <repo>/.data/cache/enriched. A missing cache fails.

Handlers are read from main Kotlin (api/ + content/, not tests):
  - onOp/onAp{Loc,Npc,Obj}1-5 with a type or a content group (`Refs.x`, `alias.x`);
  - onLocOpLabel / onLocApLabel / onNpcOpLabel / onNpcApLabel: slot = first op whose label
    matches, ignoring case, in the enriched cache (as QuestHelpers.kt does at bind time);
  - QuestTalk register / default / overBarrier(Base) / forwardBase: "Talk-to" on the npc
    (forwardBase also binds the base at the vis child's Talk-to slot);
  - content/quests/specs/*.toml: [[talk]] npcs -> Talk-to, [[interact]] loc/npc + op = label.
  A bind whose target is a loop variable over `listOf(...)` / a local `val x = listOf(...)` is
  resolved through the list. Any other bind whose target or label is not static is UNRESOLVED:
  it never counts as coverage; a gap it may cover needs an allow-list row citing its file:line.

Built area: map squares (64x64, (mx << 8) | mz) holding at least one placed loc or npc whose type
has a handler. Two definitions are reported: A = type binds only, B = A plus content-group-only
scripting (doors, banks, ...). --area A|B picks the one the gaps are listed for (default B).

Out of scope (printed): inventory iops (obj 35-39), use-item-on (OpLocU/OpNpcU: not cache ops),
sub-ops (loc 100/102, npc 251/253: a sub-menu under an op slot whose top-level op is checked),
spawns made at runtime by Kotlin, instance maps, and the minigame interceptors (GotR, Sorceress's
Garden, treasure trails) whose covers depend on runtime state. Conditional ops (loc 101, npc 252)
are decoded: each alternate label is checked as its own op on that slot.

usage: python3 -I tools/quest-check/op_coverage.py [--runtime DIR] [--area A|B] [--tsv OUT]
       [--allow FILE] [--quiet] [--report]
       python3 -I tools/quest-check/op_coverage.py --static [--cache DIR] [--oracle unbound-ops.tsv]
"""

import collections
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "tools", "cache-check"))
import opwalk  # noqa: E402

CONFIG, MAPS = 2, 5
GROUPS = {"loc": 6, "npc": 9, "obj": 10}
NONE16 = (0xFFFF, -1)
NONE24 = (0xFFFFFF, -1)


# ---------------------------------------------------------------- cache types


def _ops_rec():
    return {"name": None, "ops": [None] * 5, "cond": collections.defaultdict(list), "subops": 0,
            "multi": [], "content": None, "i19": None, "active": True}


def decode_loc(raw):
    b = opwalk.Buf(raw)
    o = _ops_rec()
    while True:
        op = b.u8()
        if op == 0:
            return o
        if op == 2:
            o["name"] = b.string().decode("latin1")
        elif op == 3:  # server desc
            b.string()
        elif 30 <= op < 35:
            o["ops"][op - 30] = b.string().decode("latin1")
        elif op == 19:
            o["i19"] = b.u8()
        elif op in (77, 92):
            b.u16()
            b.u16()
            dflt = b.u16() if op == 92 else 0xFFFF
            o["multi"] = [b.u16() for _ in range(b.u8() + 1)] + [dflt]
        elif op in (97, 98):
            b.u16()
            b.u16()
            dflt = b.u24() if op == 98 else 0xFFFFFF
            o["multi"] = [b.u24() for _ in range(b.u8() + 1)] + [dflt]
        elif op == 100:
            b.u8(); b.u8(); b.string()
            o["subops"] += 1
        elif op == 101:
            slot = b.u8(); b.u16(); b.u16(); b.i32(); b.i32()
            o["cond"][slot].append(b.string().decode("latin1"))
        elif op == 102:
            b.u8(); b.u16(); b.u16(); b.u16(); b.i32(); b.i32(); b.string()
            o["subops"] += 1
        elif op == 200:
            o["content"] = b.u16()
        else:
            opwalk.loc_op(op, b)


def decode_npc(raw):
    b = opwalk.Buf(raw)
    o = _ops_rec()
    while True:
        op = b.u8()
        if op == 0:
            return o
        if op == 2:
            o["name"] = b.string().decode("latin1")
        elif 30 <= op < 35:
            o["ops"][op - 30] = b.string().decode("latin1")
        elif op in (106, 118):
            b.u16()
            b.u16()
            dflt = b.u16() if op == 118 else 0xFFFF
            o["multi"] = [b.u16() for _ in range(b.u8() + 1)] + [dflt]
        elif op == 107:
            o["active"] = False
        elif op == 251:
            b.u8(); b.u8(); b.string()
            o["subops"] += 1
        elif op == 252:
            slot = b.u8(); b.u16(); b.u16(); b.i32(); b.i32()
            o["cond"][slot].append(b.string().decode("latin1"))
        elif op == 253:
            b.u8(); b.u16(); b.u16(); b.u16(); b.i32(); b.i32(); b.string()
            o["subops"] += 1
        elif op in (200, 201, 202, 205, 206, 207, 208, 209, 212):
            b.u8()
        elif op == 203:
            for _ in range(b.u8() + 1):
                b.i32(); b.u8()
        elif op in (204, 211, 214, 215, 216):
            b.u16()
        elif op == 210:
            pass
        elif op == 213:
            o["content"] = b.u16()
        else:
            opwalk.npc_op(op, b)


def decode_obj(raw):
    b = opwalk.Buf(raw)
    o = _ops_rec()
    o["ops"] = [None, None, "Take", None, None]  # client default ground ops
    while True:
        op = b.u8()
        if op == 0:
            return o
        if op == 2:
            o["name"] = b.string().decode("latin1")
        elif 30 <= op < 35:
            o["ops"][op - 30] = b.string().decode("latin1")
        elif op == 200:
            for _ in range(b.u8()):
                b.u16()
        elif op in (201, 202, 203):
            b.i32()
        elif op in (204, 205, 207, 210, 211):
            b.u16()
        elif op == 206:
            pass
        elif op in (208, 212):
            b.u8()
        elif op == 209:
            o["content"] = b.u16()
        else:
            opwalk.obj_op(op, b)


DECODERS = {"loc": decode_loc, "npc": decode_npc, "obj": decode_obj}


def load_types(cache):
    idx = cache.index(CONFIG)
    out, errors = {}, collections.Counter()
    for kind, gid in GROUPS.items():
        recs = cache.group_files(CONFIG, gid, idx[gid])
        types = {}
        for fid, raw in recs.items():
            try:
                types[fid] = DECODERS[kind](raw)
            except Exception:  # noqa: BLE001
                errors[kind] += 1
        out[kind] = types
    return out, errors


def visible(label):
    return bool(label) and label.strip().lower() not in ("hidden", "null")


def named(t):
    return bool(t["name"]) and t["name"].lower() != "null"


def children(types, t):
    """Multi children that exist (the base itself is the vis type when there are none)."""
    kids = []
    for k in t["multi"]:
        if k in NONE16 or k in NONE24 or k not in types or k in kids:
            continue
        kids.append(k)
    return kids


def shown_ops(t):
    """(slot 1-5, label, conditional?) the client can show for one type."""
    out = []
    # Static mode also hides a nameless type; runtime() hides only op19 == 0 (it can't prove the nameless case, 12-26).
    if not named(t) or not t["active"] or t["i19"] == 0:
        return out
    for i, label in enumerate(t["ops"]):
        if visible(label):
            out.append((i + 1, label, False))
    for slot, labels in t["cond"].items():
        for label in labels:
            if visible(label) and 0 <= slot < 5:
                out.append((slot + 1, label, True))
    return out


# ---------------------------------------------------------------- placements


def _smart(buf, p):
    if buf[p] < 128:
        return buf[p], p + 1
    return int.from_bytes(buf[p:p + 2], "big") - 32768, p + 2


def map_locs(buf):
    """[(loc id, level, lx, lz, shape, rot)] of one square's loc file."""
    out, p, loc_id = [], 0, -1
    while True:
        total, (v, p) = 0, _smart(buf, p)
        while v == 32767:
            total += 32767
            v, p = _smart(buf, p)
        d = total + v
        if d == 0:
            return out
        loc_id += d
        pos = 0
        while True:
            dp, p = _smart(buf, p)
            if dp == 0:
                break
            pos += dp - 1
            attr = buf[p]
            p += 1
            out.append((loc_id, (pos >> 12) & 3, (pos >> 6) & 63, pos & 63, attr >> 2, attr & 3))


def load_map(cache):
    placed = []  # (kind, id, x, z, level, shape)
    squares = 0
    idx = cache.index(MAPS)
    for gid, fids in idx.items():
        if 1 not in fids:
            continue
        try:
            files = cache.group_files(MAPS, gid, fids)
        except Exception:  # noqa: BLE001
            continue
        buf = files.get(1)
        if not buf:
            continue
        mx, mz = gid >> 8, gid & 0xFF
        try:
            locs = map_locs(buf)
        except Exception:  # noqa: BLE001
            continue
        squares += 1
        for lid, lv, lx, lz, shape, _rot in locs:
            placed.append(("loc", lid, (mx << 6) + lx, (mz << 6) + lz, lv, shape))
    return placed, squares


SPAWN_RE = re.compile(r"\[\[spawn\]\]\s*\n(.*?)(?=\n\s*\[|\Z)", re.S)
KEY_RE = re.compile(r"^\s*(npc|obj)\s*=\s*['\"]([^'\"]+)['\"]", re.M)
COORD_RE = re.compile(r"^\s*coords\s*=\s*['\"](\d+)_(\d+)_(\d+)_(\d+)_(\d+)['\"]", re.M)


def load_spawns(syms):
    placed, unknown = [], collections.Counter()
    for base, dirs, files in os.walk(os.path.join(ROOT, "content")):
        dirs[:] = sorted(d for d in dirs if d not in ("build", "test", "integration"))
        for f in sorted(files):
            if not f.endswith(".toml"):
                continue
            text = open(os.path.join(base, f), encoding="utf-8", errors="replace").read()
            if "[[spawn]]" not in text:
                continue
            for m in SPAWN_RE.finditer(text):
                body = m.group(1)
                k, c = KEY_RE.search(body), COORD_RE.search(body)
                if not k or not c:
                    continue
                kind, name = k.group(1), k.group(2)
                tid = syms[kind].get(name)
                if tid is None:
                    unknown[kind] += 1
                    continue
                lv, mx, mz, lx, lz = (int(x) for x in c.groups())
                placed.append((kind, tid, (mx << 6) + lx, (mz << 6) + lz, lv, -1))
    return placed, unknown


# ---------------------------------------------------------------- handlers (static)


def load_sym(path):
    out = {}
    for line in open(path, encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) >= 2 and p[0].isdigit():
            out[p[1]] = int(p[0])
    return out


def kotlin_sources():
    out = {}
    for top in ("api", "content"):
        for dp, dirs, fs in os.walk(os.path.join(ROOT, top)):
            dirs[:] = sorted(d for d in dirs if d not in ("build", ".gradle", "test", "integration", "testFixtures"))
            for f in sorted(fs):
                if f.endswith(".kt"):
                    path = os.path.join(dp, f)
                    out[os.path.relpath(path, ROOT).replace("\\", "/")] = open(
                        path, encoding="utf-8", errors="ignore").read()
    return out


REF_OBJ_RE = re.compile(r"\b(?:object|class)\s+(\w+)\s*:\s*(Loc|Npc|Obj|Content)References\(\)\s*\{")
FIND_RE = re.compile(r"\bval\s+(\w+)\s*(?::\s*\w+\s*)?=\s*find\(\s*\"([^\"]+)\"")
ALIAS_RE = re.compile(r"\btypealias\s+(\w+)\s*=\s*(\w+)")


def block_end(s, start):
    """Index after the brace block opening at s[start] == '{'."""
    depth = 0
    for i in range(start, len(s)):
        c = s[i]
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return i + 1
    return len(s)


ANY_OBJ_RE = re.compile(r"\b(?:object|class)\s+(\w+)[^{;=]*?\{")
LIST_VAL_RE = re.compile(
    r"\bval\s+(\w+)\s*(?::\s*[\w<>, ]+)?=\s*(?:listOf|setOf|arrayOf|mutableListOf|hashSetOf|listOfNotNull)\(")


def ref_map(texts):
    """refs (Obj, field) -> (kind, sym); aliases; lists (Obj, field) -> (kind or None, raw body)."""
    refs, aliases, lists = {}, {}, {}
    for s in texts.values():
        for m in ALIAS_RE.finditer(s):
            aliases[m.group(1)] = m.group(2)
        kinds = {}
        for m in REF_OBJ_RE.finditer(s):
            body = s[m.end() - 1:block_end(s, m.end() - 1)]
            kind = m.group(2).lower()
            kinds[m.group(1)] = kind
            for v in FIND_RE.finditer(body):
                refs[(m.group(1), v.group(1))] = (kind, v.group(2))
        for m in ANY_OBJ_RE.finditer(s):
            body = s[m.end() - 1:block_end(s, m.end() - 1)]
            for v in LIST_VAL_RE.finditer(body):
                inner = paren_body(body, v.end() - 1)
                if inner is not None:
                    lists.setdefault((m.group(1), v.group(1)), (kinds.get(m.group(1)), inner))
    return refs, aliases, lists


class Resolver:
    def __init__(self, texts, syms):
        self.refs, self.aliases, self.lists = ref_map(texts)
        self.syms = syms

    def ref(self, expr):
        """'Obj.field' -> (kind, id) where kind is loc/npc/obj/content, else None."""
        m = re.fullmatch(r"\s*(\w+)\.(\w+)\s*", expr)
        if not m:
            return None
        owner = self.aliases.get(m.group(1), m.group(1))
        hit = self.refs.get((owner, m.group(2)))
        if hit is None:
            return None
        kind, name = hit
        tid = self.syms[kind].get(name)
        return None if tid is None else (kind, tid)


LIST_CALL_RE = re.compile(r"\b(?:listOf|setOf|arrayOf|mutableListOf|hashSetOf|mutableSetOf|listOfNotNull)\(")


def paren_body(s, open_idx):
    depth = 0
    for i in range(open_idx, len(s)):
        if s[i] == "(":
            depth += 1
        elif s[i] == ")":
            depth -= 1
            if depth == 0:
                return s[open_idx + 1:i]
    return None


def list_items(s, expr, resolver):
    """Resolve a list expression: inline listOf(...), a same-file `val NAME = listOf(...)`, or an
    object's `val field = listOf(...)` (items `find("x")`, same-object fields or `Obj.field`)."""
    expr = expr.strip()
    om = re.fullmatch(r"(\w+)\.(\w+)", expr)
    if om:
        owner = resolver.aliases.get(om.group(1), om.group(1))
        hit = resolver.lists.get((owner, om.group(2)))
        if hit is None:
            return None
        kind, body = hit
        out = []
        for it in [x.strip() for x in re.sub(r"//[^\n]*", "", body).split(",") if x.strip()]:
            fm = re.fullmatch(r"find\(\s*\"([^\"]+)\".*", it, re.S)
            if fm and kind and kind in resolver.syms:
                tid = resolver.syms[kind].get(fm.group(1))
                r = None if tid is None else (kind, tid)
            elif re.fullmatch(r"\w+", it):
                r = resolver.ref(f"{owner}.{it}")
            else:
                r = resolver.ref(it)
            if r is None:
                return None
            out.append(r)
        return out or None
    m = LIST_CALL_RE.match(expr)
    if m:
        body = paren_body(expr, m.end() - 1)
    else:
        nm = re.fullmatch(r"(\w+)(?:\.\w+\(\))?", expr)
        if not nm:
            return None
        d = re.search(r"\bva[lr]\s+" + nm.group(1) + r"\b[^=\n]*=\s*", s)
        if not d:
            return None
        rest = s[d.end():]
        lm = LIST_CALL_RE.match(rest)
        if not lm:
            return None
        body = paren_body(rest, lm.end() - 1)
    if body is None:
        return None
    items = [x for x in re.split(r",", re.sub(r"//[^\n]*", "", body)) if x.strip()]
    out = []
    for it in items:
        r = resolver.ref(it)
        if r is None:
            return None
        out.append(r)
    return out or None


def resolve_target(s, at, expr, resolver):
    """Targets [(kind, id)] for a bind argument, or None if not static."""
    r = resolver.ref(expr)
    if r is not None:
        return [r]
    var = expr.strip()
    if not re.fullmatch(r"\w+", var):
        return None
    head = s[max(0, at - 4000):at]
    cands = []
    for m in re.finditer(r"\bfor\s*\(\s*" + var + r"\s+in\s+", head):
        body = paren_body(head, m.start() + head[m.start():].index("("))
        if body is not None:
            cands.append((m.start(), body.split(" in ", 1)[1]))
    for m in re.finditer(r"([\w.]+(?:\([^()]*(?:\([^()]*\)[^()]*)*\))?)\s*\.forEach\s*\{\s*" + var + r"\s*->", head):
        cands.append((m.start(), m.group(1)))
    if var == "it":
        for m in re.finditer(r"([\w.]+(?:\([^()]*(?:\([^()]*\)[^()]*)*\))?)\s*\.forEach\s*\{(?!\s*\w+\s*->)", head):
            cands.append((m.start(), m.group(1)))
    if not cands:
        return None
    _, src = max(cands)
    return list_items(s, src, resolver)


OP_BIND_RE = re.compile(r"\bon(Op|Ap)(Loc|Npc|Obj)([1-5])\(\s*([^,(){}]+?)\s*[,)]")
LABEL_BIND_RE = re.compile(
    r"\bon(Loc|Npc)(Op|Ap)Label\(\s*[^,()]+,\s*([^,(){}]+?)\s*,\s*(\"((?:[^\"\\]|\\.)*)\"|[^,(){}]+?)\s*[,)]")
TALK_RE = re.compile(r"(?<![.\w])(register|default|overBarrier)\(\s*npcTypes\s*,\s*([^,(){}]+?)\s*,")
TALK_BASE_RE = re.compile(r"(?<![.\w])(forwardBase|overBarrierBase)\(\s*npcTypes\s*,\s*([^,(){}]+?)\s*,\s*([^,(){}]+?)\s*[,)]")
DEFAULT_RE = re.compile(r"\bon(Default|Unimplemented)(Op|Ap)(Loc|Npc|Obj)([1-5])\b")

# Files whose binds take their targets from data resolved elsewhere here (specs, QuestTalk).
FRAMEWORK = {
    "content/quests/src/main/kotlin/org/rsmod/content/quests/framework/QuestHelpers.kt",
    "content/quests/src/main/kotlin/org/rsmod/content/quests/framework/QuestTalk.kt",
    "content/quests/src/main/kotlin/org/rsmod/content/quests/framework/spec/QuestSpecRunner.kt",
}


def slot_of(types, kind, tid, label):
    t = types[kind].get(tid)
    if t is None:
        return None
    for i, op in enumerate(t["ops"]):
        if op is not None and op.lower() == label.lower():
            return i + 1
    return None


class Binds:
    def __init__(self):
        # (entity kind, "type"|"content", id) -> {slot: [site]}
        self.by = collections.defaultdict(lambda: collections.defaultdict(list))
        self.unresolved = []  # (site, form, arg)
        self.label_miss = []  # (site, kind, id, label)
        self.defaults = []  # (site, how, op/ap, kind, slot)

    def add(self, kind, target, slot, site):
        tk, tid = target
        level = "content" if tk == "content" else "type"
        if tk not in ("content", kind):
            return
        self.by[(kind, level, tid)][slot].append(site)

    def has(self, kind, level, tid, slot):
        return tid is not None and slot in self.by.get((kind, level, tid), {})

    def any_type(self, kind, tid, level="type"):
        return bool(self.by.get((kind, level, tid)))


def is_decl(s, at):
    """A function declaration (`fun ScriptContext.onOpLoc1(`), not a call."""
    return re.search(r"\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?$", s[max(0, at - 60):at]) is not None


def line_of(s, at):
    return s.count("\n", 0, at) + 1


def scan_kotlin(texts, resolver, types):
    b = Binds()
    for rel, s in texts.items():
        if "on" not in s:
            continue
        fw = rel in FRAMEWORK
        for m in OP_BIND_RE.finditer(s):
            kind, slot, arg = m.group(2).lower(), int(m.group(3)), m.group(4)
            site = f"{rel}:{line_of(s, m.start())}"
            if is_decl(s, m.start()) or (arg.strip() in ("type", "content") and "fun ScriptContext.on" in s[max(0, m.start() - 300):m.start()]):
                continue  # a helper's declaration or an api extension's own body
            tg = resolve_target(s, m.start(), arg, resolver)
            if tg is None:
                if not fw:
                    b.unresolved.append((site, f"on{m.group(1)}{m.group(2)}{slot}", arg.strip()))
                continue
            for t in tg:
                b.add(kind, t, slot, site)
        for m in LABEL_BIND_RE.finditer(s):
            if is_decl(s, m.start()):
                continue
            kind, arg, label = m.group(1).lower(), m.group(3), m.group(5)
            site = f"{rel}:{line_of(s, m.start())}"
            if label is None:
                if not fw:
                    b.unresolved.append((site, f"on{m.group(1)}{m.group(2)}Label", f"{arg.strip()} / {m.group(4).strip()}"))
                continue
            label = label.encode().decode("unicode_escape") if "\\" in label else label
            tg = resolve_target(s, m.start(), arg, resolver)
            if tg is None:
                if not fw:
                    b.unresolved.append((site, f"on{m.group(1)}{m.group(2)}Label", f"{arg.strip()} \"{label}\""))
                continue
            for tk, tid in tg:
                if tk != kind:
                    continue
                sl = slot_of(types, kind, tid, label)
                if sl is None:
                    b.label_miss.append((site, kind, tid, label))
                else:
                    b.add(kind, (tk, tid), sl, site)
        if "npcTypes" in s:
            for m in TALK_RE.finditer(s):
                site = f"{rel}:{line_of(s, m.start())}"
                tg = resolve_target(s, m.start(), m.group(2), resolver)
                if tg is None:
                    if not fw:
                        b.unresolved.append((site, f"QuestTalk.{m.group(1)}", m.group(2).strip()))
                    continue
                for tk, tid in tg:
                    if tk == "npc":
                        sl = slot_of(types, "npc", tid, "Talk-to")
                        if sl:
                            b.add("npc", (tk, tid), sl, site)
                        else:
                            b.label_miss.append((site, "npc", tid, "Talk-to"))
            for m in TALK_BASE_RE.finditer(s):
                site = f"{rel}:{line_of(s, m.start())}"
                base = resolve_target(s, m.start(), m.group(2), resolver)
                vis = resolve_target(s, m.start(), m.group(3), resolver)
                if base is None or vis is None:
                    if not fw:
                        b.unresolved.append((site, f"QuestTalk.{m.group(1)}", f"{m.group(2).strip()}, {m.group(3).strip()}"))
                    continue
                for vk, vid in vis:
                    sl = slot_of(types, "npc", vid, "Talk-to")
                    if not sl:
                        b.label_miss.append((site, "npc", vid, "Talk-to"))
                        continue
                    b.add("npc", (vk, vid), sl, site)
                    for bt in base:
                        b.add("npc", bt, sl, site)
        for m in DEFAULT_RE.finditer(s):
            if "fun ScriptContext." in s[max(0, m.start() - 40):m.start()]:
                continue
            site = f"{rel}:{line_of(s, m.start())}"
            how, kind, slot = m.group(1), m.group(3).lower(), int(m.group(4))
            if how == "Unimplemented":
                # onUnimplementedOpNpcN(type): a stub the interaction code counts as handled.
                arg = re.match(r"\s*\(\s*([^,(){}]+?)\s*[,)]", s[m.end():])
                tg = resolve_target(s, m.start(), arg.group(1), resolver) if arg else None
                b.defaults.append((site, how, m.group(2), kind, slot, tg))
            else:
                b.defaults.append((site, how, m.group(2), kind, slot, None))
    return b


def scan_specs(b, resolver, types, syms):
    d = os.path.join(ROOT, "content", "quests", "specs")
    if not os.path.isdir(d):
        return 0
    n = 0
    for f in sorted(os.listdir(d)):
        if not f.endswith(".toml"):
            continue
        text = open(os.path.join(d, f), encoding="utf-8").read()
        rel = f"content/quests/specs/{f}"
        for sec in re.finditer(r"^\[\[(talk|interact)\]\]\s*\n(.*?)(?=^\[)", text + "\n[", re.S | re.M):
            site = f"{rel}:{line_of(text, sec.start())}"
            body = sec.group(2)
            if sec.group(1) == "talk":
                nm = re.search(r"^npcs\s*=\s*\[(.*?)\]", body, re.M | re.S)
                for name in re.findall(r"\"([^\"]+)\"", nm.group(1) if nm else ""):
                    tid = syms["npc"].get(name)
                    sl = slot_of(types, "npc", tid, "Talk-to") if tid is not None else None
                    if sl:
                        b.add("npc", ("npc", tid), sl, site)
                        n += 1
                    elif tid is not None:
                        b.label_miss.append((site, "npc", tid, "Talk-to"))
            else:
                op = re.search(r"^op\s*=\s*\"([^\"]+)\"", body, re.M)
                if not op:
                    continue
                for kind in ("loc", "npc"):
                    tm = re.search(r"^" + kind + r"\s*=\s*\"([^\"]+)\"", body, re.M)
                    if not tm:
                        continue
                    tid = syms[kind].get(tm.group(1))
                    sl = slot_of(types, kind, tid, op.group(1)) if tid is not None else None
                    if sl:
                        b.add(kind, (kind, tid), sl, site)
                        n += 1
                    elif tid is not None:
                        b.label_miss.append((site, kind, tid, op.group(1)))
    return n


# ---------------------------------------------------------------- interceptors (auditCovers ports)

GL = "content/generic/generic-locs/src/main"


def _kt(texts, path):
    return texts.get(f"{GL}/kotlin/org/rsmod/content/generic/locs/{path}", "")


def _words(src, name):
    m = re.search(name + r"\s*=\s*(?:setOf|listOf)\((.*?)\)", src, re.S)
    return re.findall(r"\"([^\"]+)\"", m.group(1)) if m else []


class Interceptors:
    def __init__(self, texts, types, inv_loc_sym, placed):
        self.types = types["loc"]
        self.internal = inv_loc_sym
        cont = _kt(texts, "containers/ContainerFallback.kt")
        self.container_words = set(_words(cont, "CONTAINER_WORDS"))
        self.special_words = _words(cont, "SPECIAL_WORDS")
        self.climb_words = _words(_kt(texts, "ladders/LadderFallback.kt"), "CLIMBABLE_WORDS")
        trap = _kt(texts, "manholes/TrapdoorFallback.kt")
        self.trap_words = _words(trap, "TRAPDOOR_WORDS")
        take = texts.get(f"{GL}/kotlin/org/rsmod/content/generic/locs/take/TakeFallback.kt", "")
        self.take_names = set(re.findall(r"\"([^\"]+)\"\s+to\s+\w+", take))
        self.transports = collections.defaultdict(list)
        res = os.path.join(ROOT, GL, "resources/org/rsmod/content/generic/locs/transports")
        for fn in ("loc_transports.tsv", "loc_transports_hand.tsv", "loc_transports_gated.tsv"):
            p = os.path.join(res, fn)
            if not os.path.exists(p):
                continue
            for line in open(p, encoding="utf-8"):
                if not line.strip() or line.startswith("#"):
                    continue
                c = line.rstrip("\n").split("\t")
                if len(c) < 9 or not c[0].isdigit():
                    continue
                try:
                    ox, oz, ol = int(c[2]), int(c[3]), int(c[4])
                    int(c[5]); int(c[6]); int(c[7])
                except ValueError:
                    continue
                self.transports[f"{c[0]}:{self._normal(c[1])}"].append((ox, oz, ol))
        self.trap_opens, self.trap_closes = self._trap_pairs()
        self.gangplanks = {(x, z, lv) for k, i, x, z, lv, _ in placed
                           if k == "loc" and (self.types.get(i) or {}).get("name", "") and
                           self.types[i]["name"].lower() == "gangplank"}
        self.counts = collections.Counter()

    @staticmethod
    def _normal(label):
        l = label.strip().lower().replace(" ", "-")
        if l in ("climb-up", "walk-up", "go-up", "ascend", "climb-up-stairs"):
            return "~up"
        if l in ("climb-down", "walk-down", "go-down", "descend", "climb-down-stairs"):
            return "~down"
        return l

    def _trap_pairs(self):
        by_name = {n: i for i, n in self.internal.items()}
        opens, closes = {}, {}

        def is_open(l):
            return l is not None and l.strip().lower() == "open"

        def open_form(p, closed):
            return (p is not None and p is not closed and p["name"] == closed["name"]
                    and not any(is_open(o) for o in p["ops"]) and any(o and o.strip() for o in p["ops"]))

        for tid, t in self.types.items():
            n = (t["name"] or "").lower()
            if not any(w in n for w in self.trap_words) or not any(is_open(o) for o in t["ops"]):
                continue
            name = self.internal.get(tid)
            if not name:
                continue
            partner = None
            for cand in (name.replace("closed", "open"), name.replace("close", "open"), name + "_open", name + "open"):
                pid = by_name.get(cand)
                if pid is not None and pid != tid and open_form(self.types.get(pid), t):
                    partner = pid
                    break
            if partner is None:
                for d in (1, -1, 2, -2):
                    if open_form(self.types.get(tid + d), t):
                        partner = tid + d
                        break
            if partner is None:
                continue
            opens.setdefault(tid, partner)
            closes.setdefault(partner, tid)
        return opens, closes

    def _near(self, tid, label, x, z, lv):
        if label is None or label.strip().lower() in ("open", "close"):
            return False
        for ox, oz, ol in self.transports.get(f"{tid}:{self._normal(label)}", ()):
            if ol == lv and max(abs(ox - x), abs(oz - z)) <= 6:
                return True
        return False

    def covers(self, tid, t, label, x, z, lv, shape):
        """Name of the interceptor that claims this loc op, or None."""
        l = label.strip().lower()
        n = (t["name"] or "").lower()
        if self._near(tid, label, x, z, lv):
            return "transport"
        if shape in (0, 9) and not t["multi"] and l in ("open", "close"):
            return "door"
        if any(w in n for w in self.climb_words) and l.replace(" ", "-") in (
                "climb-up", "walk-up", "go-up", "climb-down", "walk-down", "go-down", "climb",
                "top-floor", "bottom-floor"):
            return "ladder"
        if shape not in (0, 9) and l in ("open", "close", "shut", "search") and self._container(tid, t):
            return "container"
        if (l == "open" and tid in self.trap_opens) or (l in ("close", "shut") and tid in self.trap_closes):
            return "trapdoor"
        if l == "take" and re.sub(r"<[^>]+>", "", t["name"] or "").strip().lower() in self.take_names:
            return "tool scenery"
        if n == "gangplank" and l == "cross":
            for dl in (1, -1):
                if any((x + dx, z + dz, lv + dl) in self.gangplanks for dx in range(-2, 3) for dz in range(-2, 3)):
                    return "gangplank"
        return None

    def _container(self, tid, t):
        n = (t["name"] or "").lower()
        if not n.strip() or n == "null":
            return False
        internal = (self.internal.get(tid) or "").lower()
        if any(w in internal or w in n for w in self.special_words):
            return False
        words = re.split(r"[ ']", n)
        return any(w == cw or w == cw + "s" for cw in self.container_words for w in words)


# ---------------------------------------------------------------- coverage


def handled(binds, types, kind, base_id, vis_id, slot):
    """Handler level that catches op [slot] on a [base_id] instance showing [vis_id], or None."""
    chain = []
    if vis_id != base_id:
        chain += [("type", vis_id), ("content", types[kind][vis_id]["content"])]
    chain += [("type", base_id), ("content", types[kind][base_id]["content"])]
    for level, tid in chain:
        if binds.has(kind, level, tid, slot):
            return f"{level}:{tid}"
    return None


def sq_of(x, z):
    return ((x >> 6) << 8) | (z >> 6)


# Key: (kind, spawned base id, opN, label, map square). Multi children with no handler of their own
# collapse into their base's key (same slot and label); a child showing a new label is a new key.
# The square is part of the key, so an existing type placed in a square new to the built area is a
# new row (new content placing a type with no Talk-to fails).

# C1BootFixture (content/other/commands): its unbound loc in Lumbridge square 12850, spawned only
# with -Drsmod.c1fixture=true; boot-test.sh asserts the dump lists it, the gate ignores it.
BOOT_FIXTURE = {("loc", "8870", "op1", "Level", "12850")}

# The 6 historic plain C1 escapes (rsmod-ESCAPES.tsv / v8 yield), replayed as the dump row each bug
# made: each must NOT be covered by the baseline or allow list, or C1 could never have caught it.
HISTORIC = [
    ("ESC-39", "Ides of Milk pen gate Release", ("loc", "60763", "op1", "Release", str(sq_of(3262, 3294)))),
    ("ESC-49", "Draynor sewer trapdoor Open", ("loc", "6434", "op1", "Open", str(sq_of(3118, 3244)))),
    ("ESC-75", "Observatory telescope View", ("loc", "25591", "op1", "View", str(sq_of(2440, 3159)))),
    ("ESC-82", "Dreven Trade", ("npc", "2674", "op5", "Trade", str(sq_of(3183, 3356)))),
    ("ESC-84", "Shop item packs Open", None),  # an inventory iop: out of C1's scope
    ("ESC-131", "Hairdresser op4 Haircut", ("npc", "1305", "op4", "Haircut", str(sq_of(2945, 3380)))),
]


def read_keyed(path, ncols):
    """Rows of a C1 list: the first ncols columns are the key, the next column the reason."""
    out = {}
    if not os.path.exists(path):
        return out
    for line in open(path, encoding="utf-8"):
        if not line.strip() or line.startswith("#"):
            continue
        c = line.rstrip("\n").split("\t")
        if len(c) >= ncols and c[0] in ("loc", "npc"):
            out[tuple(c[:ncols])] = c[ncols] if len(c) > ncols else ""
    return out


def cache_dir_of(args):
    d = args.get("--cache") or os.environ.get("RSMOD_CACHE") or os.path.join(ROOT, ".data", "cache", "enriched")
    return os.path.expanduser(d)


def runtime_locs(args):
    """The enriched cache's loc types for runtime mode ({id: decoded type}), or None when there is no cache."""
    d = cache_dir_of(args)
    if not os.path.exists(os.path.join(d, "main_file_cache.dat2")):
        return None
    return load_types(opwalk.Cache(d))[0]["loc"]


def runtime(args, flags):
    d = args["--runtime"]
    rows_p, sq_p = os.path.join(d, "unbound-ops-c1.tsv"), os.path.join(d, "unbound-ops-squares.tsv")
    if not (os.path.exists(rows_p) and os.path.exists(sq_p)):
        print(f"op_coverage: FAIL no runtime dump in {d} (unbound-ops-c1.tsv + unbound-ops-squares.tsv;"
              " boot with UNBOUNDOPS=1 tools/ci/boot-test.sh)")
        return 2
    area = {}
    for line in open(sq_p, encoding="utf-8"):
        c = line.rstrip("\n").split("\t")
        if len(c) == 2 and c[0].isdigit():
            area[int(c[0])] = c[1]
    use = args["--area"] or "A"
    built = {sq for sq, a in area.items() if a == "A" or use == "B"}
    # The dump lists every non-blank label, also on a loc type whose op19 is 0: the client builds no menu for it (release
    # run 52019246715: loc 32235 "Jump to"). Only that counts here, per shown variant (the row's id, never its base: an
    # unnamed multiloc base can have shown children, ESC-75). A multiloc's placed base may be what the client asks, so a
    # base with op19 1 keeps its op19-0 child judged, and so does a base the cache doesn't have. shown_ops (static) also
    # hides a nameless type; runtime does not, as nothing shows the client hides a nameless loc whose op19 is 1 or unset.
    locs = runtime_locs(args)
    if locs is None:
        print(f"op_coverage: FAIL no enriched cache at {cache_dir_of(args)} (--cache or RSMOD_CACHE): runtime mode reads"
              " each loc's op19 from it")
        return 2
    gaps, all_rows, hidden = {}, 0, 0
    for line in open(rows_p, encoding="utf-8"):
        c = line.rstrip("\n").split("\t")
        if len(c) < 8 or c[0] not in ("loc", "npc") or not c[5].isdigit():
            continue
        all_rows += 1
        base = c[9] if len(c) > 9 and c[9] else c[1]
        key = (c[0], base, c[3], c[4], c[5])
        if key in BOOT_FIXTURE or int(c[5]) not in built:
            continue
        shown = locs.get(int(c[1])) if c[0] == "loc" and c[1].isdigit() else None
        placed = shown if base == c[1] else (locs.get(int(base)) if base.isdigit() else None)
        if shown is not None and shown["i19"] == 0 and placed is not None and placed["i19"] != 1:
            hidden += 1
            continue
        g = gaps.setdefault(key, {"name": c[2], "count": 0, "shown": set(), "sample": c[7],
                                  "note": c[8] if len(c) > 8 else ""})
        g["count"] += int(c[6])
        g["shown"].add(c[1])
    if all_rows == 0 or not any(a == "A" for a in area.values()):
        # A real boot always lists gaps and built squares: an empty dump means the scan did not run.
        print(f"op_coverage: FAIL empty runtime dump in {d} ({all_rows} rows, "
              f"{sum(1 for a in area.values() if a == 'A')} A squares)")
        return 2
    allow_p = args["--allow"] or os.path.join(HERE, "op_coverage_allow.tsv")
    allow = read_keyed(allow_p, 4)  # kind, base, opN, label (any square) -> reason
    base_p = args["--baseline"] or os.path.join(HERE, "op_coverage_baseline.tsv")
    baseline = read_keyed(base_p, 5)  # kind, base, opN, label, square

    def state(key):
        return "allow" if key[:4] in allow else "baseline" if key in baseline else "NEW"

    new, lines = [], []
    for key, g in sorted(gaps.items(), key=lambda kv: (-kv[1]["count"], kv[0])):
        st = state(key)
        shown = ",".join(sorted(g["shown"] - {key[1]}))
        line = "\t".join(list(key) + [g["name"], str(g["count"]), g["sample"], st, shown, g["note"]])
        lines.append(line)
        if st == "NEW":
            new.append(line)
    if args["--tsv"]:
        with open(args["--tsv"], "w", encoding="utf-8", newline="\n") as fh:
            fh.write("kind\tbase\top\tlabel\tsquare\tname\tinstances\tsample\tstate\tshown_children\tnote\n")
            fh.write("".join(l + "\n" for l in lines))
    if args["--write-baseline"]:
        with open(args["--write-baseline"], "w", encoding="utf-8", newline="\n") as fh:
            fh.write("# C1 op coverage baseline (v8): real gaps of the first runtime report, shrink-only\n"
                     "# (tools/ci/baseline_ratchet.py). kind\tbase\top\tlabel\tsquare\tname. Generated by\n"
                     "# op_coverage.py --write-baseline from the Batch boot unbound-ops dump.\n")
            for key, g in sorted(gaps.items()):
                if key[:4] not in allow:
                    fh.write("\t".join(list(key) + [g["name"]]) + "\n")
    if "--quiet" not in flags:
        for l in lines:
            print(l)
    stale_base = [k for k in baseline if k not in gaps]
    stale_allow = [k for k in allow if not any(g[:4] == k for g in gaps)]
    a_n = sum(1 for a in area.values() if a == "A")
    print("--")
    print("out of scope: ground obj ops (the dump scans locs and npcs only); inventory iops; use-item-on"
          " (OpLocU/OpNpcU); sub-ops; instance maps. Needs a boot: not part of S1.")
    print(f"built area A {a_n} squares, B {len(area)} squares (C1 uses {use}; the static scan finds fewer A"
          f" squares: sweeps that bind by label over every type make the runtime A wider); dump rows {all_rows}")
    allow_rows = sum(1 for k in gaps if k[:4] in allow)
    print(f"op_coverage: {len(gaps)} gaps in area {use} (types {len({k[:2] for k in gaps})},"
          f" instances {sum(g['count'] for g in gaps.values())}); allow {allow_rows}, baseline"
          f" {sum(1 for k in gaps if k in baseline)}, NEW {len(new)}; stale baseline rows {len(stale_base)},"
          f" stale allow rows {len(stale_allow)}")
    print(f"C1 hidden loc rows {hidden}: shown type's op19 is 0 and its base's isn't 1, the client shows no menu (not judged)")
    if allow_rows > 0.2 * max(1, len(gaps)):
        print(f"op_coverage: FAIL allow-listed rows {allow_rows} are over 20% of {len(gaps)} gaps")
        new.append("allow cap")
    for esc, what, key in HISTORIC:
        if key is None:
            print(f"historic {esc} {what}: out of scope (inventory iop), C1 cannot catch it")
        else:
            st = state(key)
            if int(key[4]) not in built:
                verdict = "MASKED: square not in the built area"
            else:
                verdict = "would FAIL (caught)" if st == "NEW" else "MASKED by " + st
            print(f"historic {esc} {what}: {verdict} {key}")
            if verdict != "would FAIL (caught)":
                new.append(f"historic {esc} masked")
    if "--report" in flags:
        return 0
    for l in new[:60]:
        print("NEW\t" + l)
    return 1 if new else 0


def built_areas(placed, types, binds):
    """Built area -> (A, B) map squares. A: a placed loc/npc whose type (or a multi child) has a type-level handler;
    B: A, plus squares where one has a content-group handler only. Each placement is judged on its own (12-25, long
    run 51763787443): the loop used to skip a square once it was in B, so a square whose FIRST scripted placement was
    content-group only (square 9016: loc 1282 at 2287,3634) never became A however many type-bound placements came
    after it (the Kraken's cave entrance at 2277,3611), and Lieve McCracken's Talk-to there was never judged. The
    running server's C1 has no such shortcut."""
    def scripted(kind, tid, with_content):
        ids = [tid] + children(types[kind], types[kind][tid])
        for i in ids:
            if binds.any_type(kind, i):
                return True
            if with_content and binds.any_type(kind, types[kind][i]["content"], "content"):
                return True
        return False

    sq_a, sq_b = set(), set()
    for kind, tid, x, z, lv, shape in placed:
        if kind == "obj" or tid not in types[kind]:
            continue
        sq = ((x >> 6) << 8) | (z >> 6)
        if sq in sq_a:
            continue  # A is decided: nothing more to learn here
        if scripted(kind, tid, False):
            sq_a.add(sq)
            sq_b.add(sq)
        elif sq not in sq_b and scripted(kind, tid, True):
            sq_b.add(sq)
    return sq_a, sq_b


def main(argv):
    args = {"--cache": None, "--area": None, "--tsv": None, "--allow": None, "--oracle": None,
            "--runtime": None, "--baseline": None, "--write-baseline": None}
    flags = set()
    it = iter(argv)
    for a in it:
        if a in args:
            args[a] = next(it)
        else:
            flags.add(a)
    if "--static" not in flags:
        if not args["--runtime"]:
            args["--runtime"] = os.path.join(ROOT, ".data", "logs")
        return runtime(args, flags)
    args["--area"] = args["--area"] or "A"
    cache_dir = args["--cache"] or os.environ.get("RSMOD_CACHE") or os.path.join(ROOT, ".data", "cache", "enriched")
    cache_dir = os.path.expanduser(cache_dir)
    if not os.path.exists(os.path.join(cache_dir, "main_file_cache.dat2")):
        print(f"op_coverage: FAIL no enriched cache at {cache_dir} (--cache or RSMOD_CACHE)")
        return 2
    cache = opwalk.Cache(cache_dir)
    types, dec_err = load_types(cache)
    syms = {k: load_sym(os.path.join(ROOT, ".data", "symbols", f"{k}.sym")) for k in ("loc", "npc", "obj", "content")}
    inv_loc = {v: k for k, v in syms["loc"].items()}

    placed_map, map_squares = load_map(cache)
    placed_spawn, unknown_spawn = load_spawns(syms)
    placed = placed_map + placed_spawn
    if not placed_map:
        print("op_coverage: FAIL the cache map decoded no loc placements")
        return 2

    texts = kotlin_sources()
    resolver = Resolver(texts, syms)
    binds = scan_kotlin(texts, resolver, types)
    spec_binds = scan_specs(binds, resolver, types, syms)
    icpt = Interceptors(texts, types, inv_loc, placed)

    sq_a, sq_b = built_areas(placed, types, binds)

    # Gaps per (kind, base id, vis id, slot, label).
    gaps = {"A": collections.defaultdict(list), "B": collections.defaultdict(list)}
    covered = collections.Counter()
    for kind, tid, x, z, lv, shape in placed:
        t = types[kind].get(tid)
        if t is None:
            continue
        sq = ((x >> 6) << 8) | (z >> 6)
        in_a, in_b = sq in sq_a, sq in sq_b
        if not in_b:
            continue
        kids = children(types[kind], t)
        shows = [(k, types[kind][k]) for k in kids] if kids else [(tid, t)]
        for vid, vt in shows:
            for slot, label, cond in shown_ops(vt):
                how = handled(binds, types, kind, tid, vid, slot)
                if how is None and kind == "npc" and slot == 2 and label.lower() == "attack":
                    how = "default:combat"
                if how is None and kind == "obj" and slot == 3 and label.lower() == "take":
                    how = "default:take"
                if how is None and kind == "npc":
                    for site, kd, ap, k2, sl, tg in binds.defaults:
                        if kd == "Unimplemented" and k2 == "npc" and sl == slot and tg and ("npc", tid) in tg:
                            how = "unimplemented"
                if how is None and kind == "loc":
                    who = icpt.covers(vid, vt, label, x, z, lv, shape)
                    if who:
                        how = "interceptor:" + who
                if how is not None:
                    covered[how.split(":")[0] if not how.startswith("interceptor") else how] += 1
                    continue
                key = (kind, tid, slot, label, cond)
                row = (x, z, lv, vid)
                gaps["B"][key].append(row)
                if in_a:
                    gaps["A"][key].append(row)

    area = args["--area"]
    rows = gaps[area]

    def name(kind, i):
        return syms_inv[kind].get(i, str(i))

    syms_inv = {k: {v: n for n, v in syms[k].items()} for k in syms}
    lines, oracle_keys = [], []
    for (kind, tid, slot, label, cond), where in sorted(rows.items(), key=lambda kv: (-len(kv[1]), kv[0])):
        vids = sorted({w[3] for w in where} - {tid})
        vis = f" via {len(vids)} child(ren) {','.join(map(str, vids[:6]))}{'...' if len(vids) > 6 else ''}" if vids else ""
        x, z, lv, _ = where[0]
        lines.append(f"{kind}\t{name(kind, tid)} ({tid})\top{slot}{'?' if cond else ''}\t{label}\t{len({w[:3] for w in where})}\t{x},{z},{lv}\t{vis.strip()}")
        oracle_keys.append(((kind, tid, slot), [(kind, v, slot) for v in (vids or [tid])]))

    allow = {}
    allow_path = args["--allow"] or os.path.join(HERE, "op_coverage_allow.tsv")
    if os.path.exists(allow_path):
        for line in open(allow_path, encoding="utf-8"):
            if line.strip() and not line.startswith("#"):
                c = line.rstrip("\n").split("\t")
                if len(c) >= 4:
                    allow[(c[0], c[1], c[2])] = c[3]

    if args["--tsv"]:
        with open(args["--tsv"], "w", encoding="utf-8", newline="\n") as fh:
            fh.write("kind\ttype\top\tlabel\tinstances\tsample\tchildren\n")
            fh.write("\n".join(lines) + "\n")
        with open(args["--tsv"] + ".unresolved", "w", encoding="utf-8", newline="\n") as fh:
            for site, form, arg in sorted(binds.unresolved):
                fh.write(f"{site}\t{form}\t{arg}\n")
    if "--quiet" not in flags:
        for line in lines:
            print(line)

    def distinct(g):
        return len(g), len({(k[0], k[1]) for k in g}), sum(len({w[:3] for w in v}) for v in g.values())

    ga, gb = distinct(gaps["A"]), distinct(gaps["B"])
    defaults = collections.Counter(f"{d[1]}{d[2]}{d[3].capitalize()}{d[4]}" for d in binds.defaults)
    print("--")
    print(f"cache {cache_dir}: types loc {len(types['loc'])} npc {len(types['npc'])} obj {len(types['obj'])}"
          f" (decode errors {dict(dec_err) or 0}); map squares {map_squares}; placed locs {len(placed_map)},"
          f" toml spawns {len(placed_spawn)} (unknown names {dict(unknown_spawn) or 0})")
    print(f"binds: {sum(len(v) for v in binds.by.values())} keys; spec binds {spec_binds};"
          f" label misses {len(binds.label_miss)}; default/unimplemented binds {dict(defaults)}")
    print(f"covered op-instances: {dict(covered)}")
    print("out of scope: inventory iops (obj 35-39); use-item-on (OpLocU/OpNpcU); sub-ops (loc 100/102,"
          " npc 251/253); runtime Kotlin spawns; instance maps; GotR/Sorceress's Garden/trails interceptors."
          " Conditional ops (loc 101, npc 252) are checked; their rows carry op<N>?.")
    print(f"built area A (type binds): {len(sq_a)} squares -> {ga[0]} gaps ({ga[1]} types, {ga[2]} instances)")
    print(f"built area B (+content-group-only): {len(sq_b)} squares -> {gb[0]} gaps ({gb[1]} types, {gb[2]} instances)")
    print(f"op_coverage: {len(rows)} gaps (area {area}), UNRESOLVED {len(binds.unresolved)} bind sites,"
          f" allow-listed {sum(1 for l in lines if tuple(l.split(chr(9))[:3]) in allow)}")
    if args["--oracle"]:
        # Runtime ::unboundops (live EventBus): which static gaps it also calls unbound.
        unb = set()
        for line in open(args["--oracle"], encoding="utf-8"):
            c = line.rstrip("\n").split("\t")
            if len(c) > 3 and c[1].isdigit() and c[3].startswith("op"):
                unb.add((c[0], int(c[1]), int(c[3][2:])))
        both = sum(1 for _, ks in oracle_keys if any(k in unb for k in ks))
        print(f"oracle {args['--oracle']}: {len(unb)} runtime-unbound ops; static gaps also unbound at"
              f" runtime: {both} of {len(oracle_keys)} (the rest: runtime-bound, mostly sweeps/data binds)")
    if "--report" in flags:
        return 0
    return 1 if any(tuple(l.split("\t")[:3]) not in allow for l in lines) else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
