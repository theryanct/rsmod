#!/usr/bin/env python3
"""Flags quest npcs whose Talk-to says nothing (or only a placeholder) at a reachable quest state.

Ryan (Plague City, elenaquest 11): Milli Rehnison said only "..." and gave no hint, so she looked
like a silent npc; the real next step was another npc. This static scan walks every world-owned
quest's Talk-to conversations (QuestTalk.register / QuestTalk.default / onNpcOpLabel "Talk-to";
not onOpNpcN, whose op may be Pick-up) and, for each quest state the quest's own code can reach
(values written by setState / setQuestState / advance, plus 0 and complete), simulates which
branch runs:

  window       no registration of this quest wants the player at that state and the npc has no
               QuestTalk.default anywhere: the shared Talk-to does nothing at all
  no-branch    a `when` / `if` chain with no branch for that state (no `else`)
  empty        the branch taken is `{}` / `Unit` / a bare `return` (no box)
  placeholder  the only line shown is chatNpc(.., "...") / "Hmm." / "Hello."
  section      a runQuestSection / runQuestBranch section that the quest's .dialogue lacks
               (QuestDialogue.section throws: the npc goes silent)

Conditions it can't evaluate (carries(x), another varp, ...) are tried both ways, so a gap that
only opens when the player lacks an item is still found ("when !carries(x)"). States 1..complete-1
are `progress` (mid-quest: the player may well be sent there); 0 and >= complete are `cosmetic`.

Known cases sit in silent_progress_npcs_baseline.tsv (quest, npc, states, why, class); no line
numbers, so edits don't churn it. Exit 1 only on a NEW case (a state no baseline row with the same
quest, npc, why and class covers); a baseline row
no longer found is a warning (shrink it with --write-baseline). This is looser than
inline_rewards.py (stale rows don't fail) on purpose: the scan is heuristic.

Usage: silent_progress_npcs.py [--table] [--write-baseline] [--all-owners] [root]
  --table           print every case (also into .data/quest-check/silent_progress_npcs.tsv)
  --write-baseline  rewrite the baseline from the current cases
  --all-owners      scan ui / skilling quests too (report only; never in the baseline)
"""
import os
import re
import sys

ARGS = [a for a in sys.argv[1:] if not a.startswith("--")]
TABLE = "--table" in sys.argv
WRITE = "--write-baseline" in sys.argv
ALL_OWNERS = "--all-owners" in sys.argv
ROOT = os.path.abspath(ARGS[0] if ARGS else os.path.join(os.path.dirname(__file__), "..", ".."))
TOOLS = os.path.join(ROOT, "tools", "quest-check")
KT = os.path.join(ROOT, "content", "quests", "src", "main", "kotlin", "org", "rsmod", "content", "quests")
RES = os.path.join(ROOT, "content", "quests", "src", "main", "resources", "org", "rsmod", "content", "quests")
OUT = os.path.join(ROOT, ".data", "quest-check")
BASELINE = os.path.join(TOOLS, "silent_progress_npcs_baseline.tsv")

sys.path.insert(0, TOOLS)
from quest_check import dialogue_sections  # noqa: E402
from transient_state import strip_code  # noqa: E402

PLACEHOLDERS = {"...", "Hmm.", "Hmm...", "Hello.", "Hmm?", "..?"}
# Calls that change state or items but show nothing.
NEUTRAL = {
    "setState", "setQuestState", "advance", "invDel", "invAdd", "invAddOrDrop", "give", "takeAll",
    "telejump", "statAdvance", "carries", "wearing", "invTotal", "player", "println", "check",
    "require", "error", "set", "get", "add", "remove", "contains", "put", "clear", "let", "also",
    "apply", "run", "with", "mapOf", "setOf", "listOf", "emptyMap", "SimpleQuestHooks", "Pair",
    "to", "invReplace", "invClear", "setVarp", "setVarbit", "vars", "varbit", "varp", "coerceAtLeast",
    "coerceAtMost", "maxOf", "minOf", "random", "toInt", "toString", "isQuestComplete", "questState",
    "anim", "spotanim", "faceNpc", "faceLoc", "delay", "playSound", "soundSynth", "midiJingle",
    "freeSpace", "isNotEmpty", "isEmpty", "any", "all", "none", "filter", "map",
    "first", "firstOrNull", "count", "sum", "plus", "minus", "and", "or", "shl", "shr", "inv",
    "contentEquals", "equals", "hashCode", "lazy", "repeat", "require", "requireNotNull",
}
OUTPUT = re.compile(
    r"\b(?:runQuestSection|runQuestBranch|startDialogue|chatNpc|chatPlayer|chatNpcNoTurn|mes|"
    r"objbox|doubleobjbox|messageBox|mesbox|talkAs|questTalk|talkDefault|completeQuest|"
    r"choice\d|menu|opPlayer2|ifOpenMain|openJournal|scroll|npcSay|say)\s*\("
)
CALL = re.compile(r"(?<![\w.])([a-z]\w*)\s*\(")
TALKISH = re.compile(r"\b(?:runQuestSection|startDialogue|talk[A-Z]\w*)\s*\(")
QUALIFIED = re.compile(r"\b[A-Z]\w*\.([a-z]\w*)\s*\(")


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def load_tsv(path):
    if not os.path.isfile(path):
        return []
    return [r.split("\t") for r in read(path).splitlines() if r.strip() and not r.startswith("#")]


def match_close(code, i):
    """Index of the bracket closing code[i] (one of ({[)."""
    pairs = {"(": ")", "{": "}", "[": "]"}
    stack = [pairs[code[i]]]
    j = i + 1
    while j < len(code) and stack:
        c = code[j]
        if c in pairs:
            stack.append(pairs[c])
        elif c in ")}]":
            stack.pop()
        j += 1
    return j - 1


def split_top(code, a, b, seps=(",",)):
    """Splits code[a:b] at top-level separators; returns (start, end) spans."""
    out, depth, start = [], 0, a
    for j in range(a, b):
        c = code[j]
        if c in "({[":
            depth += 1
        elif c in ")}]":
            depth -= 1
        elif depth == 0 and c in seps:
            out.append((start, j))
            start = j + 1
    out.append((start, b))
    return out


CONT = re.compile(r"^\s*(?:\.|\?\.|\?:|&&|\|\||\+|-(?!>)|\*|/|else\b(?!\s*->)|\)|\]|:|=(?!=)|as\b|is\b|in\b|!in\b|until\b|\.\.)")


def statements(code, a, b):
    """Top-level statement spans of the block body code[a:b]."""
    out, depth, start, j = [], 0, a, a
    while j < b:
        c = code[j]
        if c in "({[":
            depth += 1
        elif c in ")}]":
            depth -= 1
        elif depth == 0 and c in "\n;":
            seg = code[start:j]
            rest = code[j + 1:b]
            prev = seg.rstrip()
            joins = prev.endswith(("=", "(", ",", "&&", "||", "->", ".", "+", "?:")) or (
                c == "\n" and CONT.match(rest.split("\n", 1)[0] if rest.strip() else "")
            )
            if seg.strip() == "" or not joins:
                if seg.strip():
                    out.append((start, j))
                start = j + 1
        j += 1
    if code[start:b].strip():
        out.append((start, b))
    return out


def split_op(t, op):
    """Splits t at top-level `||` / `&&`."""
    out, depth, start, j = [], 0, 0, 0
    while j < len(t):
        c = t[j]
        if c in "({[":
            depth += 1
        elif c in ")}]":
            depth -= 1
        elif depth == 0 and t.startswith(op, j):
            out.append(t[start:j])
            start = j + 2
            j += 2
            continue
        j += 1
    out.append(t[start:])
    return out


def skip_ws(code, i):
    while i < len(code) and code[i] in " \t\r\n":
        i += 1
    return i


class Need(Exception):
    def __init__(self, atom):
        self.atom = atom


class Pkg:
    """One quest package: consts, state getters, functions, the quest(s) it defines."""

    def __init__(self, pkg, files):
        self.pkg = pkg
        self.files = files  # path -> (text, code)
        self.consts, self.strconsts, self.quests, self.getters, self.funs = {}, {}, {}, {}, {}
        self.state_maps, self.real_maps = {}, {}  # quest -> {raw tok: logical tok}, {logical tok: stored tok}
        self.refs = {}  # "Obj.name" -> internal npc name
        for path, (text, code) in files.items():
            for m in re.finditer(r"(?:const\s+)?val\s+([A-Za-z_]\w*)\s*(?::\s*Int)?\s*=\s*(-?\d+)[ \t]*$", code, re.M):
                self.consts.setdefault(m.group(1), int(m.group(2)))
            for m in re.finditer(r"const\s+val\s+([A-Za-z_]\w*)\s*(?::\s*String)?\s*=\s*\n?\s*\"((?:[^\"\\\n]|\\.)*)\"", text):
                self.strconsts.setdefault(m.group(1), m.group(2).replace('\\"', '"'))
            for m in re.finditer(r"val\s+([A-Z][A-Z0-9_]*)\s*=\s*QuestDef\(", code):
                close = match_close(code, code.index("(", m.end() - 1))
                body = text[m.end():close]
                name = re.search(r"name\s*=\s*\"([^\"]+)\"", body)
                comp = re.search(r"complete\s*=\s*([\w.-]+)", body)
                var = re.search(r"\b(varp|varbit)\s*=\s*\{\s*(\w+)\.(\w+)", body)
                self.quests[m.group(1)] = {"name": name.group(1) if name else m.group(1), "complete": comp.group(1) if comp else None,
                                           "var": var.groups() if var else None}
            for m in re.finditer(r"object\s+(\w+)\s*:\s*NpcReferences\(\)\s*\{", code):
                close = match_close(code, m.end() - 1)
                for r in re.finditer(r"val\s+(\w+)\s*=\s*find\(\"([^\"]+)\"", text[m.end():close]):
                    self.refs[f"{m.group(1)}.{r.group(2 - 1)}"] = r.group(2)
            # Functions: name -> (path, body start, body end, is_expr, params)
            for m in re.finditer(r"\bfun\s+(?:<[^>]*>\s*)?(?:[A-Z]\w*\.)?([a-zA-Z]\w*)\s*\(", code):
                po = m.end() - 1
                pc = match_close(code, po)
                k = skip_ws(code, pc + 1)
                if code.startswith(":", k):
                    t = re.match(r":\s*[\w.<>?, ]+?(?=\s*[={\n])", code[k:])
                    k = skip_ws(code, k + (t.end() if t else 1))
                if k < len(code) and code[k] == "{":
                    e = match_close(code, k)
                    self.funs.setdefault(m.group(1), (path, k + 1, e, False, code[po + 1:pc]))
                elif k < len(code) and code[k] == "=":
                    k2 = skip_ws(code, k + 1)
                    e = expr_end(code, k2)
                    self.funs.setdefault(m.group(1), (path, k2, e, True, code[po + 1:pc]))
        # State getters: `val ProtectedAccess.state: Int get() = player.questState(Q)` and friends.
        for path, (text, code) in files.items():
            for m in re.finditer(
                r"(?:val|fun)\s+(?:[A-Z]\w*\.)?(\w+)\s*(?:\(\s*\))?\s*(?::\s*Int)?\s*(?:get\(\)\s*)?=\s*"
                r"(?:player\.|it\.|p\.)?questState\(\s*(?:[A-Z]\w*\.)*([A-Z][A-Z0-9_]*)\s*\)",
                code,
            ):
                self.getters[m.group(1)] = m.group(2)
                # A translating getter (`.let { if (it == A) B else it }`): wants see B, not A.
                lt = re.match(r"\s*\.let\s*\{\s*if\s*\(\s*it\s*==\s*([\w.]+)\s*\)\s*([\w.]+)\s*else\s*it\s*\}", code[m.end():])
                if lt:
                    self.state_maps.setdefault(m.group(2), {})[lt.group(1)] = lt.group(2)
        # Translated quests (skilling's real()/logical()): the getter is `logical(player.questState(Q), ..)`
        # and `fun real(stage: Int): Int = when (stage) { A -> x ... }` gives stored = real(logical).
        for path, (text, code) in files.items():
            g = re.search(r"(?:val|fun)\s+(?:[A-Z]\w*\.)?(\w+)\s*(?:\(\s*\))?\s*(?::\s*Int)?\s*(?:get\(\)\s*)?=\s*"
                          r"(?:\w+\.)?logical\(\s*(?:player\.|it\.|p\.)?questState\(\s*(?:[A-Z]\w*\.)*([A-Z][A-Z0-9_]*)\s*\)", code)
            r = re.search(r"fun\s+real\s*\(\s*\w+\s*:\s*Int\s*\)\s*:\s*Int\s*=\s*when\s*\(\s*\w+\s*\)\s*\{", code)
            if g:
                self.getters[g.group(1)] = g.group(2)
            if g and r:
                body = code[r.end(): match_close(code, r.end() - 1)]
                real = {}
                for arm in re.finditer(r"([\w.]+(?:\s*,\s*[\w.]+)*)\s*->\s*([\w.]+)", body):
                    for k in arm.group(1).split(","):
                        real[k.strip()] = arm.group(2)
                self.real_maps[g.group(2)] = real
        self.primary = next(iter(self.quests), None)

    def value(self, tok, quest):
        tok = tok.strip()
        if re.fullmatch(r"-?\d+", tok):
            return int(tok)
        if tok.endswith(".complete"):
            q = self.quests.get(tok[: -len(".complete")])
            return self.value(q["complete"], None) if q and q["complete"] else None
        tok = tok.split(".")[-1]
        return self.consts.get(tok)

    def complete(self, q):
        c = self.quests[q]["complete"]
        return self.value(c, q) if c else None


def expr_end(code, i):
    """End of an expression starting at i (stops at a top-level newline / , / ) / })."""
    depth, j = 0, i
    while j < len(code):
        c = code[j]
        if c in "({[":
            depth += 1
        elif c in ")}]":
            if depth == 0:
                return j
            depth -= 1
        elif depth == 0 and c in ",;":
            return j
        elif depth == 0 and c == "\n":
            rest = code[j + 1:].split("\n", 1)[0]
            if not CONT.match(rest) and not code[i:j].rstrip().endswith(("=", "(", ",", "&&", "||", "->", ".", "+", "?:")):
                return j
        j += 1
    return j


class Sim:
    """Evaluates one handler for one state under an assignment of the unknown conditions."""

    def __init__(self, pkg, quest, state, assign, sections, local_state):
        self.p, self.q, self.s, self.assign, self.sections = pkg, quest, state, assign, sections
        self.locals = dict(local_state)  # local val name -> True for state aliases
        self.depth = 0
        self.asked = set()  # unknown conditions consulted so far

    # ---- conditions -------------------------------------------------------------------------
    def is_state(self, e):
        e = e.strip()
        if e in self.locals:
            return True
        m = re.fullmatch(r"(?:player\.|it\.)?questState\(\s*(?:[A-Z]\w*\.)*([A-Z][A-Z0-9_]*)\s*\)", e)
        if m:
            return m.group(1) == self.q
        m = re.fullmatch(r"(\w+)(?:\(\s*\))?", e)
        return bool(m and self.p.getters.get(m.group(1)) == self.q)

    def atom(self, text):
        t = re.sub(r"\s+", " ", text.strip())
        neg = False
        while t.startswith("!") and not t.startswith("!="):
            neg, t = not neg, t[1:].strip()
        if t in ("true", "false"):
            return (t == "true") != neg
        self.asked.add(t)
        if t not in self.assign:
            raise Need(t)
        return self.assign[t] != neg

    def rng(self, text):
        t = text.strip()
        m = re.fullmatch(r"(.+?)\s*(\.\.<?|until)\s*(.+)", t)
        if m:
            lo, hi = self.p.value(m.group(1), self.q), self.p.value(m.group(3), self.q)
            if lo is None or hi is None:
                return None
            return range(lo, hi + (1 if m.group(2) == ".." else 0))
        m = re.fullmatch(r"(?:setOf|listOf|intArrayOf|arrayOf)\((.*)\)", t, re.S)
        if m:
            vals = [self.p.value(x, self.q) for x in m.group(1).split(",") if x.strip()]
            return None if None in vals else set(vals)
        v = self.p.value(t, self.q)
        return None if v is None else {v}

    def cond(self, text):
        t = text.strip()
        while t.startswith("(") and match_close(t, 0) == len(t) - 1:
            t = t[1:-1].strip()
        for op in ("||", "&&"):
            chunks = split_op(t, op)
            if len(chunks) > 1:
                for c in chunks:
                    v = self.cond(c)
                    if op == "||" and v:
                        return True
                    if op == "&&" and not v:
                        return False
                return op == "&&"
        if t.startswith("!") and not t.startswith("!=") and t[1:].strip().startswith("("):
            inner = t[1:].strip()
            if match_close(inner, 0) == len(inner) - 1:
                return not self.cond(inner)
        # `!player.isQuestComplete(Q)` / `!hasX()`: a bare negation of one term (no operator in it).
        if t.startswith("!") and not t.startswith("!=") and not re.search(r"==|!=|>=|<=|[<>]|\s(?:!?in)\s", t):
            return not self.cond(t[1:])
        m = re.fullmatch(r"(.+?)\s*(==|!=|>=|<=|>|<)\s*(.+)", t, re.S)
        if m and self.is_state(m.group(1)):
            v = self.p.value(m.group(3), self.q)
            if v is not None:
                return {"==": self.s == v, "!=": self.s != v, ">=": self.s >= v, "<=": self.s <= v, ">": self.s > v, "<": self.s < v}[m.group(2)]
        if m and self.is_state(m.group(3)):
            v = self.p.value(m.group(1), self.q)
            if v is not None:
                flip = {"==": "==", "!=": "!=", ">=": "<=", "<=": ">=", ">": "<", "<": ">"}[m.group(2)]
                return {"==": self.s == v, "!=": self.s != v, ">=": self.s >= v, "<=": self.s <= v, ">": self.s > v, "<": self.s < v}[flip]
        m = re.fullmatch(r"(.+?)\s+(!?in)\s+(.+)", t, re.S)
        if m and self.is_state(m.group(1)):
            r = self.rng(m.group(3))
            if r is not None:
                return (self.s in r) == (m.group(2) == "in")
        m = re.fullmatch(r"(?:player\.)?isQuestComplete\(\s*([A-Z]\w*)\s*\)", t)
        if m and m.group(1) == self.q:
            c = self.p.complete(self.q)
            if c is not None:
                return self.s >= c
        m = re.fullmatch(r"(\w+)\(\s*\)", t)
        if m and m.group(1) in self.p.funs and self.depth < 6:
            path, a, b, is_expr, params = self.p.funs[m.group(1)]
            code = self.p.files[path][1]
            body = code[a:b].strip()
            if is_expr:
                self.depth += 1
                try:
                    return self.cond(body)
                finally:
                    self.depth -= 1
            r = re.fullmatch(r"return\s+(.+)", body, re.S)
            if r:
                self.depth += 1
                try:
                    return self.cond(r.group(1))
                finally:
                    self.depth -= 1
        return self.atom(t)

    # ---- bodies -----------------------------------------------------------------------------
    # A run returns ("out", why) or ("silent", why) or ("ret", why) (a bare return: silent).
    def block(self, path, a, b):
        code = self.p.files[path][1]
        held = None
        for sa, sb in statements(code, a, b):
            r = self.stmt(path, sa, sb)
            if r is not None and r[0] == "placeholder":
                held = held or r  # a later hint (Milli's mes) still counts as output
                continue
            if r is not None:
                return r
        return held  # fell off the end (None: nothing shown)

    def lit_section(self, path, a, b):
        """Missing literal sections in runQuest* calls within code[a:b]."""
        text, code = self.p.files[path]
        for m in re.finditer(r"runQuest(?:Section|Branch)\s*\(", code[a:b]):
            po = a + m.end() - 1
            pc = match_close(code, po)
            args = split_top(code, po + 1, pc)
            if len(args) < 3:
                continue
            raw = text[args[2][0]:args[2][1]].strip()
            sm = re.fullmatch(r'"((?:[^"\\$]|\\.)*)"', raw)
            title = sm.group(1).replace('\\"', '"') if sm else self.p.strconsts.get(raw) if re.fullmatch(r"[A-Z_][A-Z0-9_]*", raw) else None
            if title is not None and self.sections and title not in self.sections:
                return title
        return None

    def produces(self, path, a, b):
        """Does code[a:b] (a plain statement) show something? -> (kind, why) or None."""
        text, code = self.p.files[path]
        seg = code[a:b]
        miss = self.lit_section(path, a, b)
        if miss is not None:
            return ("silent", f"section: \"{miss}\" not in the .dialogue")
        ph = re.fullmatch(r"\s*(?:startDialogue\([^{]*\)\s*\{\s*)?chatNpc\(\s*\w+\s*,\s*\"([^\"]*)\"\s*\)\s*\}?\s*", text[a:b])
        if ph and ph.group(1) in PLACEHOLDERS:
            return ("placeholder", f"placeholder: chatNpc \"{ph.group(1)}\" only")
        if OUTPUT.search(seg):
            return ("out", "")
        for m in CALL.finditer(seg):
            name = m.group(1)
            if name in ("if", "when", "for", "while", "return", "listOf"):
                continue
            if name in NEUTRAL and name not in self.p.funs:
                continue
            if name in self.p.funs:
                if self.depth < 6:
                    r = self.call(name)
                    if r is not None and r[0] != "ret":
                        return r
                continue
            return ("out", "")  # unknown external call: assume it shows something
        for m in QUALIFIED.finditer(seg):
            if m.group(1) not in NEUTRAL:
                return ("out", "")  # another object's helper (GhostsAhoyRobes.x): assume it shows
        return None

    def talky(self, text):
        """Does a condition call something that may itself show a dialogue?"""
        for m in CALL.finditer(text):
            if m.group(1) not in NEUTRAL and m.group(1) not in ("hasFlag", "flag", "bit", "hasBit", "wears"):
                return True
        return any(m.group(1) not in NEUTRAL for m in QUALIFIED.finditer(text))

    def call(self, name):
        path, a, b, is_expr, _ = self.p.funs[name]
        self.depth += 1
        try:
            if is_expr:
                return self.expr(path, a, b)
            return self.block(path, a, b)
        finally:
            self.depth -= 1

    def expr(self, path, a, b, empty=("silent", "empty branch")):
        """An expression used as a statement / branch body ([empty]: what an empty block means)."""
        code = self.p.files[path][1]
        a = skip_ws(code, a)
        seg = code[a:b].strip()
        if seg == "" or seg in ("Unit", "{}"):
            return empty
        if code[a] == "{" and match_close(code, a) >= b - 1 - (len(code[a:b]) - len(code[a:b].rstrip())):
            e = match_close(code, a)
            r = self.block(path, a + 1, e)
            return r if r is not None else empty
        return self.stmt(path, a, b)

    def stmt(self, path, a, b):
        code = self.p.files[path][1]
        a = skip_ws(code, a)
        seg = code[a:b]
        s = seg.strip()
        if s == "return" or s.startswith("return@") and " " not in s:
            return ("ret", "bare return")
        m = re.match(r"return\s+(.+)", s, re.S)
        if m:
            r = self.produces(path, a, b)
            return r if r is not None else ("ret", "bare return")
        m = re.match(r"(?:val|var)\s+(\w+)(?:\s*:\s*Int)?\s*=\s*(.+)", s, re.S)
        if m and self.is_state(m.group(2).strip()):
            self.locals[m.group(1)] = True
            return None
        m = re.match(r"(?:val|var)\s+(\w+)(?:\s*:\s*\w+)?\s*=\s*(.+)", s, re.S)
        if m:
            vstart = a + seg.index(m.group(2))
            if re.match(r"(?:when|if)\b", m.group(2)):
                return None  # a computed value (often a section title): treat as neutral
            r = self.produces(path, vstart, b)
            return r if r is not None and r[0] == "out" else None  # a computed value, not a talk
        if s.startswith("when"):
            return self.when(path, a, b)
        if re.match(r"if\s*\(", s):
            return self.if_(path, a, b)
        if s.startswith(("for", "while", "repeat")):
            r = self.produces(path, a, b)
            return r if r is not None and r[0] == "out" else None
        if s.startswith("try"):
            o = code.index("{", a)
            return self.block(path, o + 1, match_close(code, o))
        r = self.produces(path, a, b)
        return r

    def if_(self, path, a, b):
        code = self.p.files[path][1]
        o = code.index("(", a)
        c = match_close(code, o)
        k = skip_ws(code, c + 1)
        # then-part
        if code[k] == "{":
            te = match_close(code, k) + 1
        else:
            te = expr_end(code, k)
            nxt = re.search(r"\belse\b", code[k:b])
            if nxt and k + nxt.start() < te:
                te = k + nxt.start()
        rest = skip_ws(code, te)
        has_else = code.startswith("else", rest) and rest < b
        if self.cond(code[o + 1:c]):
            # an if used as a statement: an empty / state-only body just carries on
            r = self.expr(path, k, te, empty=None)
            if r is not None and r[0] == "ret" and self.talky(code[o + 1:c]):
                return ("out", "")  # `if (petitionTalk(..)) return`: the call did the talking
            return r
        if has_else:
            return self.expr(path, rest + 4, b, empty=None)
        return None  # if without else, condition false: nothing yet

    def when(self, path, a, b):
        code = self.p.files[path][1]
        m = re.match(r"when\s*(\()?", code[a:b])
        subj = None
        k = a + m.end()
        if m.group(1):
            pc = match_close(code, k - 1)
            subj = code[k:pc].strip()
            sm = re.match(r"val\s+(\w+)\s*=\s*(.+)", subj, re.S)
            if sm:
                subj = sm.group(2).strip()
            k = pc + 1
        o = code.index("{", k)
        e = match_close(code, o)
        state_subj = subj is not None and self.is_state(subj)
        has_else = False
        for ba, bb in statements(code, o + 1, e):
            arrow = None
            depth = 0
            for j in range(ba, bb):
                ch = code[j]
                if ch in "({[":
                    depth += 1
                elif ch in ")}]":
                    depth -= 1
                elif depth == 0 and code.startswith("->", j):
                    arrow = j
                    break
            if arrow is None:
                continue
            head = code[ba:arrow].strip()
            if head == "else":
                has_else = True
                return self.branch_body(path, arrow + 2, bb, "else")
            if subj is None:
                hit = self.cond(head)
            else:
                hit = False
                for ca, cb in split_top(code, ba, arrow):
                    c = code[ca:cb].strip()
                    im = re.match(r"(!?in)\s+(.+)", c, re.S)
                    if state_subj and im:
                        r = self.rng(im.group(2))
                        if r is None:
                            hit = hit or self.atom(f"{subj} {c}")
                        else:
                            hit = hit or ((self.s in r) == (im.group(1) == "in"))
                    elif state_subj and self.p.value(c, self.q) is not None:
                        hit = hit or self.s == self.p.value(c, self.q)
                    else:
                        hit = hit or self.atom(f"{subj} == {c}")
                    if hit:
                        break
            if hit:
                return self.branch_body(path, arrow + 2, bb, head)
        if not has_else:
            if subj is not None and not state_subj:
                return ("out", "")  # `when (name)` over a loop's own values: can't tell, assume covered
            return ("nobranch", "no-branch: when has no branch for this state")
        return None

    def branch_body(self, path, a, b, head):
        r = self.expr(path, a, b)
        if r is None:
            return ("silent", "empty branch")
        return r


def handlers(pkg):
    """(kind, npc expr, quest, wants text or None, path, body start, body end) per Talk-to."""
    out = []
    for path, (text, code) in pkg.files.items():
        for m in re.finditer(r"\b(register|default|onNpcOpLabel|onOpNpc[1-5])\s*\(", code):
            kind = m.group(1)
            po = m.end() - 1
            pc = match_close(code, po)
            args = [code[a:b].strip() for a, b in split_top(code, po + 1, pc)]
            k = skip_ws(code, pc + 1)
            if k >= len(code) or code[k] != "{":
                continue
            be = match_close(code, k)
            if kind == "onNpcOpLabel":
                if len(args) < 3 or text[split_top(code, po + 1, pc)[2][0]:split_top(code, po + 1, pc)[2][1]].strip() != '"Talk-to"':
                    continue
                out.append((kind, args[1], None, None, path, k + 1, be))
            elif kind.startswith("onOpNpc"):
                # Only a talk (the op may be Pick-up / Attack): the body starts a conversation.
                if TALKISH.search(code[k + 1:be]):
                    out.append((kind, args[0], None, None, path, k + 1, be))
            elif kind == "register":
                if len(args) < 4 or not args[0].startswith("npcTypes"):
                    continue
                wants = re.match(r"wants\s*=\s*\{(.*)\}\s*$", args[3], re.S)
                out.append((kind, args[1], args[2], wants.group(1) if wants else None, path, k + 1, be))
            else:
                if len(args) < 2 or not args[0].startswith("npcTypes"):
                    continue
                q = args[2] if len(args) > 2 and not args[2].startswith("wants") else None
                q = re.sub(r"^quest\s*=\s*", "", q) if q else None
                wants = next((re.match(r"wants\s*=\s*\{(.*)\}\s*$", x, re.S) for x in args[2:] if x.startswith("wants")), None)
                out.append((kind, args[1], q, wants.group(1) if wants else None, path, k + 1, be))
    return out


def reachable(pkg, q):
    vals = {0}
    c = pkg.complete(q)
    if c is None:
        return None
    vals.add(c)
    for _, (text, code) in pkg.files.items():
        for m in re.finditer(r"\b(?:setState|setQuestState|advance|set[A-Z]\w*State)\s*\(([^()\n]*(?:\([^()\n]*\)[^()\n]*)*)\)", code):
            args = [x.strip() for x in m.group(1).split(",")]
            if not args or not args[-1]:
                continue
            if m.group(0).startswith("setQuestState") and len(args) >= 2 and args[0].split(".")[-1] != q:
                continue
            v = pkg.value(args[-1], q)
            if v is not None and 0 <= v <= c:
                vals.add(v)
    return sorted(logical_states(pkg, q, vals))


def logical_states(pkg, q, raw):
    """What the quest's own `state` getter returns for each stored value (wants run on that)."""
    sm = {pkg.value(a, q): pkg.value(b, q) for a, b in pkg.state_maps.get(q, {}).items()}
    out = set()
    for v in raw:
        out.add(sm.get(v, v) if sm.get(v, v) is not None else v)
    real = pkg.real_maps.get(q)
    if real:
        back = {}
        for lg, st in real.items():
            lv, sv = pkg.value(lg, q), pkg.value(st, q)
            if lv is not None and sv is not None:
                back.setdefault(sv, set()).add(lv)
        out = set().union(*[back.get(v, {v}) for v in out]) if out else out
        # Logical stages written directly (setState(LOGICAL) stores real(LOGICAL)) are reachable too.
        out |= {pkg.value(lg, q) for lg in real if pkg.value(lg, q) is not None}
    return out


def explore(fn):
    """Runs fn(assign) over every assignment of the unknown conditions it asks about."""
    results, stack, runs = [], [{}], 0
    while stack and runs < 512:
        assign = stack.pop()
        runs += 1
        try:
            results.append((fn(assign), dict(assign)))
        except Need as n:
            for v in (False, True):
                a2 = dict(assign)
                a2[n.atom] = v
                stack.append(a2)
    return results


MULTIVARS = None


def cache_hidden(pkg, q, name, state):
    """True when the cache's multinpc table on quest q's own var hides npc `name` at `state`
    (tools/quest-check/quest_multivars.tsv): its Talk-to can't be clicked there, so no gap."""
    global MULTIVARS
    if MULTIVARS is None:
        MULTIVARS = {}
        path = os.path.join(ROOT, "tools/quest-check/quest_multivars.tsv")
        if os.path.exists(path):
            for line in open(path, encoding="utf-8"):
                if line.startswith("#"):
                    continue
                p = line.rstrip("\n").split("\t")
                if len(p) >= 6 and p[1] == "npc":
                    MULTIVARS.setdefault(p[0], []).append((int(p[3]), int(p[4]) if p[4] else None, p[5]))
    v = pkg.quests[q].get("var")
    if not v:
        return False
    kind, obj, field = v
    fm = re.search(r"object\s+" + obj + r"\b.*?val\s+" + field + r"\s*=\s*find\(\"([^\"]+)\"", "\n".join(t for t, _ in pkg.files.values()), re.S)
    rows = MULTIVARS.get(kind + ":" + (fm.group(1) if fm else field), [])
    mine = [r for r in rows if r[2] == name]
    if not mine:
        return False  # not a child of this quest's var: shown by a spawn or another var
    return not any(lo <= state and (hi is None or state <= hi) for lo, hi, _ in mine)


def npc_name(pkg, expr):
    e = expr.strip()
    if e in pkg.refs:
        return pkg.refs[e]
    return e


def loop_npcs(pkg, path, var):
    """The internal names behind a loop variable: `for (var in Obj.list)` in this file, with
    `val list = listOf(find("a"), find("b"))` in the package. [] when it can't be read."""
    m = re.findall(r"for\s*\(\s*" + re.escape(var) + r"\s+in\s+(\w+)\.(\w+)\s*\)", pkg.files[path][1])
    if len(set(m)) != 1:
        return []
    obj, field = m[0]
    for text, code in pkg.files.values():
        o = re.search(r"object\s+" + obj + r"\s*:\s*NpcReferences\(\)\s*\{", code)
        if not o:
            continue
        a, b = o.end(), match_close(code, o.end() - 1)
        f = re.search(r"val\s+" + field + r"\s*=\s*listOf\(", code[a:b])
        if f:
            lo = a + f.end()
            items = [text[x:y].strip() for x, y in split_top(code, lo, match_close(code, lo - 1))]
            names = [re.fullmatch(r"find\(\"([^\"]+)\"\)", i) for i in items if i]
            return [n.group(1) for n in names] if names and all(names) else []
    return []


def scan(pkg, owner_of, defaulted, others):
    cases = []
    sections = {}
    # Sub-packages too: a subquest keeps its .dialogue beside its own script (recipefordisaster/awowogei).
    for d, _, _ in os.walk(os.path.join(RES, pkg.pkg)):
        sections.update(dialogue_sections(d))
    hs = handlers(pkg)
    by_npc = {}
    for h in hs:
        by_npc.setdefault(h[1], []).append(h)
    for q in pkg.quests:
        qname = pkg.quests[q]["name"]
        owner = owner_of(qname)
        if owner != "world" and not ALL_OWNERS:
            continue
        states = reachable(pkg, q)
        if not states:
            continue
        comp = pkg.complete(q)
        for npc, hl in by_npc.items():
            mine = [h for h in hl if h[2] in (q, None) or (h[2] and h[2].split(".")[-1] == q)]
            # direct bindings without a quest arg belong to the package's quests
            if not mine:
                continue
            uses_state = False
            name = npc_name(pkg, npc)
            has_default = any(h[0] == "default" for h in hl) or name in defaulted
            if not has_default and re.fullmatch(r"[a-z]\w*", npc):
                looped = [loop_npcs(pkg, h[4], npc) for h in hl]
                has_default = all(ns and all(n in defaulted for n in ns) for ns in looped)
            for s in states:
                if cache_hidden(pkg, q, name, s):
                    continue
                def run(assign, s=s):
                    outcome = None
                    for kind, _, hq, wants, path, a, b in mine:
                        sim = Sim(pkg, q, s, assign, sections, {})
                        if kind == "register" and wants is not None and not sim.cond(wants):
                            continue
                        opaque = bool(sim.asked)  # wants hinges on a non-state test (wantsCurator())
                        r = sim.block(path, a, b)
                        if r is None:
                            r = ("silent", "empty branch")
                        if opaque and r[0] == "nobranch":
                            # the body's `when` most likely mirrors that test: can't tell, assume covered
                            r = ("out", "")
                        if kind == "default":
                            if outcome is None:
                                outcome = r
                            continue
                        return r
                    if outcome is not None:
                        return outcome
                    if has_default:
                        return ("out", "")
                    return ("silent", "window: no registration wants this state and no default")
                for (kind, why), assign in explore(run):
                    if kind == "out":
                        continue
                    if why.startswith("bare"):
                        why = "empty: bare return, no box"
                    elif why.startswith("empty"):
                        why = "empty: branch shows nothing"
                    falses = sorted(k for k, v in assign.items() if not v and "state" not in k.lower())
                    cond = ("when " + " && ".join("!" + f for f in falses[:2])) if falses and not why.startswith("window") else ""
                    cases.append((qname, owner, name, s, comp, why, cond))
    return cases


def ranges(states):
    out, start, prev = [], None, None
    for s in sorted(states):
        if start is None:
            start = prev = s
        elif s == prev + 1:
            prev = s
        else:
            out.append((start, prev))
            start = prev = s
    if start is not None:
        out.append((start, prev))
    return ",".join(str(a) if a == b else f"{a}-{b}" for a, b in out)


def expand(text):
    out = set()
    for part in text.split(","):
        if "-" in part.strip("-"):
            a, b = part.split("-", 1)
            out.update(range(int(a), int(b) + 1))
        elif part:
            out.add(int(part))
    return out


def main():
    owners = {r[0].strip().lower(): r[1].strip() for r in load_tsv(os.path.join(TOOLS, "quest_owners.tsv")) if len(r) >= 2}

    def owner_of(name):
        return owners.get(name.lower(), "world")

    pkgs = []
    for pkg in sorted(os.listdir(KT)):
        d = os.path.join(KT, pkg)
        if not os.path.isdir(d) or pkg in ("framework", "npcs", "questcheck"):
            continue
        files = {}
        for dp, _, fs in os.walk(d):
            for f in sorted(fs):
                if f.endswith(".kt"):
                    p = os.path.join(dp, f)
                    t = read(p)
                    files[p] = (t, strip_code(t))
        pkgs.append(Pkg(pkg, files))
    # npcs that have a QuestTalk.default anywhere (by internal name or expression)
    defaulted, others = set(), {}
    # The shared npc talk (content/quests/.../npcs) isn't a quest, but its defaults count (the
    # Wise Old Man's Draynor conversation answers when no quest wants him).
    shared = {}
    for dp, _, fs in os.walk(os.path.join(KT, "npcs")):
        for f in sorted(fs):
            if f.endswith(".kt"):
                p = os.path.join(dp, f)
                t = read(p)
                shared[p] = (t, strip_code(t))
    if shared:
        sp = Pkg("npcs", shared)
        for h in handlers(sp):
            if h[0] == "default":
                defaulted.add(npc_name(sp, h[1]))
    for p in pkgs:
        for h in handlers(p):
            n = npc_name(p, h[1])
            if h[0] == "default":
                defaulted.add(n)
            others.setdefault(n, set()).add(p.pkg)
    # Data-driven QuestTalk.default: team-rewards vendors whose shop op is Talk-to (rewards.tsv).
    rewards = os.path.join(ROOT, "content/minigames/team-rewards/src/main/resources/org/rsmod/content/minigames/teamrewards/rewards.tsv")
    if os.path.exists(rewards):
        for line in read(rewards).splitlines():
            cols = line.split("	")
            if len(cols) >= 4 and cols[0] == "shop" and cols[3].strip().lower() == "talk-to":
                defaulted.add(cols[2].strip())
    # Also data-driven: GenericShopsScript gives a dialogue vendor (a bartender) on op 1 a
    # QuestTalk.default (shops.tsv: vendor, npc, op, title).
    shops = os.path.join(ROOT, "content/generic/generic-shops/src/main/resources/org/rsmod/content/generic/shops/shops.tsv")
    if os.path.exists(shops):
        for line in read(shops).splitlines():
            cols = line.split("\t")
            if len(cols) >= 3 and cols[0] == "vendor" and cols[2].strip() == "1":
                defaulted.add(cols[1].strip())
    grouped = {}
    unscanned = []
    for p in pkgs:
        if not p.quests:
            continue
        if not p.getters and not any("questState(" in c for _, c in p.files.values()):
            unscanned.append(p.pkg)
        for qname, owner, npc, s, comp, why, cond in scan(p, owner_of, defaulted, others):
            cls = "progress" if 0 < s < comp else "cosmetic"
            key = (qname, npc, why, cond, cls)
            also = ",".join(sorted(others.get(npc, set()) - {p.pkg}))
            grouped.setdefault(key, (owner, set(), also))[1].add(s)
    rows = []
    for (qname, npc, why, cond, cls), (owner, states, also) in sorted(grouped.items()):
        rows.append((qname, npc, ranges(states), why + (f" ({cond})" if cond else ""), cls, owner, also))
    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, "silent_progress_npcs.tsv"), "w", encoding="utf-8", newline="\n") as f:
        f.write("quest\tnpc\tstates\twhy\tclass\towner\talso_registered_by\n")
        for r in rows:
            f.write("\t".join(r) + "\n")
    base_rows = [r for r in rows if r[5] == "world"]
    key = lambda r: tuple(r[:5])  # noqa: E731
    if WRITE:
        with open(BASELINE, "w", encoding="utf-8", newline="\n") as f:
            f.write("# silent_progress_npcs.py baseline: known silent Talk-to cases (world). quest, npc, states, why, class.\n")
            f.write("# Shrinks as cases are fixed (--write-baseline); a case outside these rows fails batch-boot.\n")
            for r in base_rows:
                f.write("\t".join(r[:5]) + "\n")
    base = {tuple(r[:5]) for r in load_tsv(BASELINE) if len(r) >= 5}
    # A case is known when a baseline row with the same quest, npc, why and class covers all of
    # its states (a partly fixed range is not new).
    known = {}
    for r in base:
        known.setdefault((r[0], r[1], r[3], r[4]), set()).update(expand(r[2]))
    new = [r for r in base_rows if not expand(r[2]) <= known.get((r[0], r[1], r[3], r[4]), set())]
    stale = base - {key(r) for r in base_rows}
    if TABLE:
        for r in rows:
            print("\t".join(r))
    for r in sorted(stale):
        print("silent_progress_npcs: baseline row no longer found (fixed? shrink with --write-baseline): " + "\t".join(r))
    for r in new:
        print(f"silent_progress_npcs: NEW silent Talk-to: {r[0]} / {r[1]} at state {r[2]}: {r[3]} [{r[4]}]")
    prog = sum(1 for r in base_rows if r[4] == "progress")
    print(
        f"silent_progress_npcs: {len(base_rows)} world cases ({prog} progress, {len(base_rows) - prog} cosmetic), "
        f"{len(new)} new, {len(stale)} stale baseline rows; {len(unscanned)} quest packages without a readable state {unscanned}"
    )
    return 1 if new else 0


if __name__ == "__main__":
    sys.exit(main())
