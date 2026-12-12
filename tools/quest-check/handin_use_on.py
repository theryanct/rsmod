#!/usr/bin/env python3
"""Quest hand-ins reachable by Talk-to but not by Use-item-on-npc (world, 2026-11-29).

Bug class (Thurgo, the Squire, Dwarf Cannon's Lawgof): a Talk-to conversation takes an item from
the player, but `onOpNpcU(npc, obj)` has no binding, so a player who uses the item on the npc gets
"Nothing interesting happens." (`NOTHING npcU` in the gameplay log). OSRS players do both.

Static analysis over content/*/src/main/kotlin (no gradle, no cache):
  1. Talk-to bindings: `onNpcOpLabel/onNpcApLabel/npcOp/bindOp(.., NPC, "Talk-to") { .. }`,
     `QuestTalk.register(npcTypes, NPC, QUEST, ..) { .. }`, `QuestTalk.default(npcTypes, NPC) { .. }`,
     `onOpNpc1(NPC) { .. }` (op 1 is Talk-to on quest npcs), and one level of local wrappers
     (`bindTalk(npc) { .. }` whose body binds Talk-to on `npc`). `for (x in Refs.list)` /
     `listOf(..)` / destructured `a to b` loop variables are expanded.
  2. Hand-in objs: in the handler lambda, the functions it calls, and their callees (the talk
     function plus one level of helpers): `invDel(_, OBJ ..)`, `invReplace(_, OBJ, ..)`, a local
     deleter `fun name(obj: ObjType)` that invDels its parameter, and the bodies of hook classes
     built there (dialogue actions). A `carries(OBJ)` gate counts only through the take it guards
     in the same handler: a bare "do you have it?" check is not a hand-in (Lawgof's railings).
     Inventory only (a worn item can't be used); "remove every X" (an invTotal count) is
     end-of-quest cleanup, not a hand-in.
  3. Coverage: any `onOpNpcU(NPC, OBJ)` under content/ (wrappers such as DigSite's `bindNpcU` and
     loop variables resolved the same way), or a type-default `onOpNpcU(NPC) { .. }`.
  Npc and obj refs resolve to cache internal names via `object X : NpcReferences()/ObjReferences()`
  (`val f = find("name")`, `listOf(find(..), ..)`), so a binding from another module counts.

Engine note: NpcUInteractions resolves the multinpc child of the clicked npc's vis type first,
then the vis type itself, so a binding on the type the Talk-to handler binds is reached either way.
Multinpc parent/child links are cache data this script can't see: a hand-in bound on the child
while Talk-to binds the base shows as missing; allowlist it with that reason (My Arm).

Allowlist: tools/quest-check/handin-use-on-allowlist.tsv, `quest<TAB>npc<TAB>obj<TAB>reason`
(cache internal names; `*` matches any quest or npc, e.g. coins paid in dialogue).

Usage: python3 -I tools/quest-check/handin_use_on.py [repo_root] [--all]
  prints `quest | owner | npc | obj | where` for every uncovered pair (with --all, every pair),
  stale allowlist rows, and `handin-use-on: P pairs, C covered, A allowlisted, M missing`.
  --plan=FILE writes the missing pairs with their Talk-to binding site as JSON lines (codegen).
Exit 1 when any pair is missing (not covered, not allowlisted).
"""
import os
import re
import sys

ARGS = [a for a in sys.argv[1:] if not a.startswith("--")]
SHOW_ALL = "--all" in sys.argv
PLAN = next((a.split("=", 1)[1] for a in sys.argv if a.startswith("--plan=")), None)
ROOT = os.path.abspath(ARGS[0] if ARGS else os.path.join(os.path.dirname(__file__), "..", ".."))
CONTENT = os.path.join(ROOT, "content")
API = os.path.join(ROOT, "api")
QUESTS = os.path.join(CONTENT, "quests", "src", "main", "kotlin", "org", "rsmod", "content", "quests")
TOOLS = os.path.join(ROOT, "tools", "quest-check")

REF = r"[A-Za-z][A-Za-z0-9_]*\.[a-z_][A-Za-z0-9_]*"
QUESTDEF = re.compile(r"val\s+([A-Z][A-Z0-9_]*)\s*(?::\s*QuestDef\s*)?=\s*QuestDef\(")
SPECS = os.path.join(ROOT, "content", "quests", "specs")
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import questdefs  # noqa: E402  (the shared QuestDef discovery: plain, typed and QuestSpecs-loaded)


def quest_names(text):
    """{QuestDef const: display name} in source order, from questdefs (which also reads the
    QuestSpecs.load form the old regex missed). A file questdefs cannot read keeps the old regex
    reading (the call's name= argument, else the const) so nothing it used to name changes."""
    try:
        defs, _ = questdefs.quest_defs(text, SPECS)
        return {d["const"]: d["name"] for d in defs}
    except (ValueError, OSError):
        out = {}
        for m in QUESTDEF.finditer(text):
            args, _, _ = call_at(text, m.end() - 1)
            kv = {a.split("=", 1)[0].strip(): a.split("=", 1)[1].strip() for a in args if "=" in a}
            out[m.group(1)] = kv.get("name", m.group(1)).strip('"')
        return out
REFOBJ = re.compile(r"object\s+([A-Za-z0-9_]+)\s*:\s*(Npc|Obj)References\(\)\s*\{")
FUN = re.compile(r"\bfun\s+(?:[A-Za-z0-9_.<>]+\.)?([a-zA-Z_][A-Za-z0-9_]*)\s*\(")
TALK_LABEL = re.compile(r'"Talk-to"')
NEXT_MEMBER = re.compile(r"\n\s*(?:(?:private|internal|public|override|const)\s+)*(?:val|var|fun|object|class)\s")


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def kt_files(base):
    for d, _, fs in os.walk(base):
        if os.sep + "build" + os.sep in d + os.sep or os.sep + "src" + os.sep + "test" in d:
            continue
        if os.sep + "integration" + os.sep in d + os.sep:
            continue
        for f in fs:
            if f.endswith(".kt"):
                yield os.path.join(d, f)


COMMENT = re.compile(r'"""[\s\S]*?"""|"(?:\\.|[^"\\\n])*"|//[^\n]*|/\*[\s\S]*?\*/')


def strip_comments(text):
    """Blanks // and /* */ comments (keeps offsets and string literals)."""

    def blank(m):
        t = m.group(0)
        if t.startswith('"'):
            return t
        return re.sub(r"[^\n]", " ", t)

    return COMMENT.sub(blank, text)


def match_close(text, i, open_c, close_c):
    """Index of the bracket closing the one at text[i] (string-literal aware)."""
    depth, n = 0, len(text)
    while i < n:
        c = text[i]
        if c == '"':
            if text.startswith('"""', i):
                j = text.find('"""', i + 3)
                i = n if j < 0 else j + 3
                continue
            i += 1
            while i < n and text[i] != '"' and text[i] != "\n":
                i += 2 if text[i] == "\\" else 1
            i += 1
            continue
        if c == open_c:
            depth += 1
        elif c == close_c:
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return n - 1


def split_args(args):
    out, depth, cur, quote = [], 0, "", False
    for c in args:
        if c == '"':
            quote = not quote
        if not quote:
            if c in "([{<":
                depth += 1
            elif c in ")]}>":
                depth -= 1
            elif c == "," and depth == 0:
                out.append(cur.strip())
                cur = ""
                continue
        cur += c
    if cur.strip():
        out.append(cur.strip())
    return out


def call_at(text, paren):
    """(args list, lambda body or None, end index) for the call whose '(' is at `paren`."""
    close = match_close(text, paren, "(", ")")
    args = split_args(text[paren + 1 : close])
    j = close + 1
    while j < len(text) and text[j] in " \t":
        j += 1
    if j < len(text) and text[j] == "{":
        end = match_close(text, j, "{", "}")
        return args, text[j + 1 : end], end
    return args, None, close


class Refs:
    """`Object.field` -> set of cache internal names, per kind (npc/obj)."""

    def __init__(self):
        self.by_dir = {}  # (dir, kind, "Obj.field") -> names
        self.glob = {}  # (kind, "Obj.field") -> names
        self.aliases = {}  # typealias objs = BaseObjs

    def scan(self, path, text):
        d = os.path.dirname(path)
        for m in re.finditer(r"\btypealias\s+(\w+)\s*=\s*(\w+)\s*$", text, re.M):
            self.aliases[m.group(1)] = m.group(2)
        for m in REFOBJ.finditer(text):
            kind = "npc" if m.group(2) == "Npc" else "obj"
            body = text[m.end() : match_close(text, m.end() - 1, "{", "}")]
            local, lists = {}, {}
            for f in re.finditer(r"\bval\s+([a-z_][A-Za-z0-9_]*)\s*(?::[^=]+)?=\s*", body):
                nxt = NEXT_MEMBER.search(body, f.end())
                expr = body[f.end() : nxt.start() if nxt else len(body)]
                names = set(re.findall(r'find\("([^"$]+)"', expr))
                if names:
                    local[f.group(1)] = names
                elif re.match(r"(?:listOf|setOf|arrayOf)\(", expr):
                    lists[f.group(1)] = re.findall(r"\b([a-z_][A-Za-z0-9_]*)\b", expr[expr.index("(") :])
                # `a to b` pairs: per-position names for `for ((raw, enchanted) in Refs.meats)`.
                one = r'(?:find\("([^"$]+)"\)|([a-z_][A-Za-z0-9_]*))'
                for pm in re.finditer(one + r"\s+to\s+" + one, expr):
                    for i, (lit, bare) in enumerate(((pm.group(1), pm.group(2)), (pm.group(3), pm.group(4)))):
                        got = {lit} if lit else local.get(bare, set())
                        key = f"{m.group(1)}.{f.group(1)}#{i}"
                        self.by_dir.setdefault((d, kind, key), set()).update(got)
                        self.glob.setdefault((kind, key), set()).update(got)
            for name, members in lists.items():  # `val all = listOf(pie, portrait)` (same object)
                got = set().union(*[local.get(x, set()) for x in members]) if members else set()
                if got:
                    local[name] = got
            for name, names in local.items():
                key = m.group(1) + "." + name
                self.by_dir.setdefault((d, kind, key), set()).update(names)
                self.glob.setdefault((kind, key), set()).update(names)

    def resolve(self, kind, ref, path):
        d = os.path.dirname(path)
        head, _, field = ref.partition(".")
        if head in self.aliases:  # `objs.coins` -> BaseObjs.coins
            ref = self.aliases[head] + "." + field
        return self.by_dir.get((d, kind, ref)) or self.glob.get((kind, ref)) or set()


def line_of(text, pos):
    return text.count("\n", 0, pos) + 1


def enclosing_fun(funs, pos):
    best = None
    for f in funs:
        if f["start"] <= pos <= f["end"] and (best is None or f["start"] > best["start"]):
            best = f
    return best


def parse_funs(text):
    funs = []
    for m in FUN.finditer(text):
        paren = m.end() - 1
        close = match_close(text, paren, "(", ")")
        params = []
        for p in split_args(text[paren + 1 : close]):
            pm = re.match(r"(?:vararg\s+)?([a-zA-Z_][A-Za-z0-9_]*)\s*:\s*(.+?)(?:\s*=.*)?$", p, re.S)
            if pm:
                params.append((pm.group(1), pm.group(2).strip()))
        j = close + 1
        # skip return type
        rest = text[j : j + 400]
        bm = re.match(r"\s*(?::\s*[^={\n]+)?\s*([={])", rest)
        if not bm:
            continue
        k = j + bm.end() - 1
        if text[k] == "{":
            end = match_close(text, k, "{", "}")
            body = text[k + 1 : end]
        else:
            nxt = re.search(r"\n\s*\n|\n\s*(?:private |internal |public |override )*fun\s", text[k:])
            end = k + (nxt.start() if nxt else len(text) - k)
            body = text[k + 1 : end]
        funs.append({"name": m.group(1), "params": params, "start": m.start(), "end": end, "body": body, "bstart": k + 1})
    return funs


def resolve_var(text, pos, var, kind, refs, path, depth=0):
    """Names for a bare identifier at `pos`: a loop variable over refs, or `val var = REF`."""
    if re.fullmatch(REF, var):
        return refs.resolve(kind, var, path)
    window_start = max(0, pos - 3000)
    best = set()
    for m in re.finditer(r"\bfor\s*\(", text[window_start:pos]):
        p = window_start + m.end() - 1
        head = text[p + 1 : match_close(text, p, "(", ")")]
        hm = re.match(r"\s*(?:\(([^)]*)\)|([A-Za-z_][A-Za-z0-9_]*))\s+in\s+(.+)$", head, re.S)
        if not hm:
            continue
        names = [x.strip() for x in (hm.group(1) or hm.group(2)).split(",")]
        if var not in names:
            continue
        got = set()
        if hm.group(1):  # destructured: the var's position in `a to b` pairs, when known
            for r in re.findall(REF, hm.group(3)):
                got |= refs.resolve(kind, f"{r}#{names.index(var)}", path)
        if got:
            best = got
            continue
        for r in re.findall(REF, hm.group(3)):
            got |= refs.resolve(kind, r, path)
        best = got  # the nearest loop binding `var` wins, even when it can't be resolved
    if best:
        return best
    for m in re.finditer(r"\bval\s+" + re.escape(var) + r"\s*(?::[^=]+)?=\s*(" + REF + r")\b", text[window_start:pos]):
        best = refs.resolve(kind, m.group(1), path)
    return best


def main():
    refs = Refs()
    texts = {}
    for base in (CONTENT, API):
        for p in kt_files(base):
            t = strip_comments(read(p))
            texts[p] = t
            refs.scan(p, t)
    content_files = [p for p in texts if p.startswith(CONTENT)]
    funs_of = {p: parse_funs(texts[p]) for p in content_files}

    # --- Coverage: onOpNpcU bindings anywhere under content/ (plus one level of wrappers).
    covered = set()  # (npc, obj)
    type_default = set()  # npc
    unresolved = []

    def add_binding(path, text, pos, npc_arg, obj_arg, caller=None):
        if caller is not None:
            ctext, cpos = caller
        npcs = resolve_var(text, pos, npc_arg, "npc", refs, path)
        if obj_arg is None:
            type_default.update(npcs)
            return bool(npcs)
        objs = resolve_var(text, pos, obj_arg, "obj", refs, path)
        for n in npcs:
            for o in objs:
                covered.add((n, o))
        return bool(npcs and objs)

    for p in content_files:
        t = texts[p]
        funs = funs_of[p]
        for m in re.finditer(r"\bonOpNpcU\(", t):
            if re.search(r"fun\s+(?:ScriptContext\.)?$", t[max(0, m.start() - 30) : m.start()]):
                continue
            args, _, _ = call_at(t, m.end() - 1)
            if not args or args[0].startswith("content") or "Content" in args[0]:
                continue
            npc_arg, obj_arg = args[0], (args[1] if len(args) > 1 else None)
            if add_binding(p, t, m.start(), npc_arg, obj_arg):
                continue
            # Wrapper: the args are parameters of the enclosing function; resolve its call sites.
            fn = enclosing_fun(funs, m.start())
            pnames = [x[0] for x in fn["params"]] if fn else []
            if fn and npc_arg in pnames:
                ni = pnames.index(npc_arg)
                oi = pnames.index(obj_arg) if obj_arg in pnames else None
                for c in re.finditer(r"\b" + re.escape(fn["name"]) + r"\(", t):
                    if c.start() == fn["start"] + t[fn["start"] :].find(fn["name"]):
                        continue
                    if re.search(r"fun\s+(?:[A-Za-z0-9_.]+\.)?$", t[max(0, c.start() - 40) : c.start()]):
                        continue
                    cargs, _, _ = call_at(t, c.end() - 1)
                    if len(cargs) <= ni:
                        continue
                    oarg = obj_arg if oi is None else (cargs[oi] if len(cargs) > oi else None)
                    add_binding(p, t, c.start(), cargs[ni], oarg)
            else:
                unresolved.append(f"{os.path.relpath(p, ROOT)}:{line_of(t, m.start())} onOpNpcU({', '.join(args)})")

    # QUEST BLOCK 4: HandIns.useOnTalk(NPC, OBJ, OBJ.. | listOf(..)) { talk } covers each pair.
    # (Its own onOpNpcU is a framework wrapper whose call sites live in other files.)
    for p in content_files:
        t = texts[p]
        for m in re.finditer(r"\buseOnTalk\(", t):
            if re.search(r"fun\s+(?:ScriptContext\.)?$", t[max(0, m.start() - 30) : m.start()]):
                continue
            args, _, _ = call_at(t, m.end() - 1)
            if len(args) < 2:
                continue
            # Named args (`npc = X`, `objs = listOf(..)`): strip the name (world review nit 1).
            args = [re.sub(r"^\w+\s*=\s*", "", a.strip()) for a in args]
            objs = []
            for a in args[1:]:
                a = a.strip()
                lm = re.match(r"listOf\((.*)\)$", a, re.S)
                objs += [x.strip() for x in lm.group(1).split(",")] if lm else [a]
            for o in objs:
                if o and not o.startswith("{"):
                    add_binding(p, t, m.start(), args[0], o)

    # --- Quest packages: talk handlers and their hand-ins.
    owners = {}
    op = os.path.join(TOOLS, "quest_owners.tsv")
    if os.path.exists(op):
        for line in read(op).splitlines():
            parts = line.split("\t")
            if len(parts) >= 2 and not line.startswith("#"):
                owners[parts[0].strip().lower()] = parts[1].strip()

    pairs = {}  # (quest, npc, obj) -> where
    sites = {}  # (quest, npc, obj) -> the Talk-to binding (for --plan)
    for pkg in sorted(os.listdir(QUESTS)):
        pdir = os.path.join(QUESTS, pkg)
        if not os.path.isdir(pdir) or pkg == "framework":
            continue
        files = [p for p in content_files if os.path.dirname(p) == pdir]
        if not files:
            continue
        quests = {}
        for p in files:
            quests.update(quest_names(texts[p]))
        primary = next(iter(quests.values()), pkg)
        allfuns = {}
        for p in files:
            for f in funs_of[p]:
                allfuns.setdefault(f["name"], []).append((p, f))

        # Local deleters: fun name(.., obj: ObjType ..) whose body invDels that parameter.
        deleters = {}
        for name, lst in allfuns.items():
            for _, f in lst:
                for i, (pn, ptype) in enumerate(f["params"]):
                    if ptype.startswith("ObjType") and re.search(
                        r"\binv(?:Del|Replace)\(\s*[\w.]+\s*,\s*" + re.escape(pn) + r"\b", f["body"]
                    ):
                        deleters.setdefault(name, set()).add(i)

        def handins(body, path):
            got = {}
            # From the inventory only (a worn item can't be used on an npc); `Refs.x` or a local
            # `val x = Refs.y` / loop variable. Indexed list refs (`remains[0]`) are skipped.
            # "Remove every X" (a count from invTotal) is end-of-quest cleanup, not a hand-in
            # (Underground Pass's King Lathas, Murder Mystery's threads).
            for m in re.finditer(r"\binv(?:Del|Replace)\(\s*(?:inv|[a-z]+\.inv)\s*,\s*([A-Za-z_][\w.]*)(?![\w.]|\s*\[)", body):
                a, _, _ = call_at(body, m.start() + body[m.start() :].index("("))
                count = a[2] if len(a) > 2 else ""
                if "invTotal" in count or (
                    re.fullmatch(r"[a-z]\w*", count)
                    and re.search(r"\bval\s+" + count + r"\s*=\s*invTotal\(", body[max(0, m.start() - 300) : m.start()])
                ):
                    continue
                for o in resolve_var(body, m.start(), m.group(1), "obj", refs, path):
                    got[o] = "take"
            for name, idxs in deleters.items():
                for m in re.finditer(r"\b" + re.escape(name) + r"\(", body):
                    a, _, _ = call_at(body, m.end() - 1)
                    for i in idxs:
                        if i < len(a) and re.fullmatch(REF, a[i]):
                            for o in refs.resolve("obj", a[i], path):
                                got[o] = "take"
            return got

        # Hook classes (`class XHooks(..) : QuestDialogueHooks`): an instance built in a handler
        # runs its dialogue actions, so its body counts as a helper.
        classes = {}
        for p in files:
            t = texts[p]
            for m in re.finditer(r"\bclass\s+([A-Z][A-Za-z0-9_]*)[^{\n]*(?:\n[^{\n]*){0,6}?\{", t):
                if "PluginScript" in t[m.start() : m.end()]:
                    continue
                classes[m.group(1)] = t[m.end() : match_close(t, m.end() - 1, "{", "}")]

        def closure(body, depth=2):
            seen, frontier, bodies = set(), [body], [body]
            for _ in range(depth):
                nxt = []
                for b in frontier:
                    for c in re.finditer(r"\b([A-Za-z][A-Za-z0-9_]*)\s*\(", b):
                        n = c.group(1)
                        if n in seen:
                            continue
                        if n in classes:
                            seen.add(n)
                            bodies.append(classes[n])
                            nxt.append(classes[n])
                        elif n in allfuns:
                            seen.add(n)
                            for _, f in allfuns[n]:
                                bodies.append(f["body"])
                                nxt.append(f["body"])
                frontier = nxt
            return bodies

        # Talk wrappers: local funs whose body binds Talk-to on one of their NpcType params.
        wrappers = {}
        for name, lst in allfuns.items():
            for _, f in lst:
                if not TALK_LABEL.search(f["body"]):
                    continue
                for i, (pn, ptype) in enumerate(f["params"]):
                    if ptype.startswith("NpcType") and re.search(r"\(\s*(?:npcTypes\s*,\s*)?" + re.escape(pn) + r"\s*,\s*\"Talk-to\"", f["body"]):
                        wrappers[name] = i

        def talk_sites(p):
            t = texts[p]
            for m in re.finditer(r"\b([a-zA-Z][A-Za-z0-9_]*)\(", t):
                name = m.group(1)
                if re.search(r"fun\s+(?:[A-Za-z0-9_.<>]+\.)?$", t[max(0, m.start() - 40) : m.start()]):
                    continue
                if name in ("register", "default"):
                    args, body, end = call_at(t, m.end() - 1)
                    if body is None or len(args) < 2 or "npcTypes" not in args[0]:
                        continue
                    q = quests.get(args[2].split(".")[-1], primary) if name == "register" and len(args) > 2 else primary
                    yield args[1], body, m.start(), q, ("questtalk", end)
                elif name == "onOpNpc1":  # op 1 is Talk-to on quest npcs (Monkey Madness I)
                    args, body, end = call_at(t, m.end() - 1)
                    if body is not None and len(args) == 1:
                        yield args[0], body, m.start(), primary, ("op1", end)
                elif name in wrappers:
                    args, body, end = call_at(t, m.end() - 1)
                    if body is not None and len(args) > wrappers[name]:
                        yield args[wrappers[name]], body, m.start(), primary, ("wrapper:" + name, end)
                else:
                    args, body, end = call_at(t, m.end() - 1) if name in (
                        "onNpcOpLabel", "onNpcApLabel", "npcOp", "bindOp", "bindNpcOp", "npcOpLabel"
                    ) else (None, None, None)
                    if not args or body is None or '"Talk-to"' not in args:
                        continue
                    idx = args.index('"Talk-to"')
                    npc_arg = args[idx - 1] if idx > 0 else None
                    if npc_arg:
                        yield npc_arg, body, m.start(), primary, ("op", end)

        for p in files:
            t = texts[p]
            for npc_arg, body, pos, quest, (kind, end) in talk_sites(p):
                npcs = resolve_var(t, pos, npc_arg, "npc", refs, p)
                if not npcs:
                    continue
                got = {}
                for b in closure(body):
                    for o, how in handins(b, p).items():
                        if got.get(o) != "take":
                            got[o] = how
                where = f"{pkg}/{os.path.basename(p)}:{line_of(t, pos)}"
                site = {"file": os.path.relpath(p, ROOT), "pos": pos, "end": end, "kind": kind,
                        "npc_arg": npc_arg, "body": body.strip()}
                for n in npcs:
                    for o in got:
                        pairs.setdefault((quest, n, o), where)
                        sites.setdefault((quest, n, o), site)

    allow = {}
    ap = os.path.join(TOOLS, "handin-use-on-allowlist.tsv")
    if os.path.exists(ap):
        for line in read(ap).splitlines():
            parts = line.split("\t")
            if len(parts) >= 4 and not line.startswith("#"):
                allow[(parts[0].strip(), parts[1].strip(), parts[2].strip())] = parts[3].strip()

    def allowed(q, n, o):
        for key in ((q, n, o), ("*", n, o), (q, "*", o), ("*", "*", o)):
            if key in allow:
                return key
        return None

    used, n_cov, n_allow, missing = set(), 0, 0, []
    for (q, n, o), where in sorted(pairs.items()):
        owner = owners.get(q.lower(), "world")
        if (n, o) in covered or n in type_default:
            n_cov += 1
            status = "covered"
        elif allowed(q, n, o):
            used.add(allowed(q, n, o))
            n_allow += 1
            status = "allowlisted: " + allow[allowed(q, n, o)]
        else:
            missing.append((q, owner, n, o, where))
            status = "MISSING"
        if SHOW_ALL:
            print(f"{q} | {owner} | {n} | {o} | {where} | {status}")
    if not SHOW_ALL:
        for row in missing:
            print("MISSING " + " | ".join(row))
    for key in sorted(set(allow) - used):
        if "*" not in key:
            print("stale allowlist row (pair gone or now covered): " + "\t".join(key))
    if SHOW_ALL:
        for u in unresolved:
            print("unresolved binding (ignored): " + u)
    if PLAN:
        import json

        with open(PLAN, "w", encoding="utf-8") as f:
            for q, owner, n, o, where in missing:
                f.write(json.dumps(dict(quest=q, owner=owner, npc=n, obj=o, **sites[(q, n, o)])) + "\n")
    print(f"handin-use-on: {len(pairs)} pairs, {n_cov} covered, {n_allow} allowlisted, {len(missing)} missing")
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
