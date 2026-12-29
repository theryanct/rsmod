#!/usr/bin/env python3
"""A quest that is new, or whose progress numbers changed against main, needs a fast test that pins them to
Quest Helper's steps (the model: RfdProgressTest, 2026-12-18; a full suite found Skrach one step behind, a
review found Pirate Pete). Quests nobody touches need nothing.

Each QuestDef is judged on its own var. Its writes are either all worked out, or the quest is UNREADABLE:
- Readable: the QuestDef and its var occur only in the forms in READS (also inside the quest's own functions), in
  `setQuestState(DEF, value)`, and in functions that pass a parameter on to it and are called in this dir; and every
  value is a number, a constant, an if/when of those, a `val` of those, or `real(CONST)` through a plain `when` table. Touched = a number that main didn't write, one it
  no longer writes, or a written constant with another number. Needed = a pin for each new or changed number.
- Unreadable (a local `var`, arithmetic, a property setter, a direct varbit write, ...): touched = any change to
  the quest's code apart from comments, layout and text in quotes. Needed = a pin for EVERY number Quest Helper
  has for it. Better: make the write readable (the message names it), then it stays fixed.

The test: under content/quests/src/test, in the quest's own package, in an @Test function, calls like

    pinned("recipefordisaster@100_ogre_prog", RfdOgre.AGREED to "talkToRantzOnCoast", ...)

The first argument is the quest's group in qh_steps.tsv: its helper's name, `helper@var`, or the var alone. A number
is a constant of the quest's own code (or `real(CONST)`), never a bare number. This lint works each one out and looks
the step up in qh_steps.tsv itself, so a test that compares nothing, or names a step that isn't there, counts for
nothing. Never needed: 0, and the QuestDef's `complete` (qh_semantic.py's END-STATE compares that with the cache); a
constant that moves to one of the two is red.

progress_tests_allow.tsv: quest dir or dir@var <TAB> number, or * <TAB> reason (10 characters or more).
    number: Quest Helper has no step for it, or (unreadable quest) we never use it
    *:      Quest Helper doesn't have the quest at all; refused when it does
    reason `spec FILE.toml: ..`: (unreadable quest) the quest's spec sets the number, so the code has no constant for it.
            Checked on every run, also when nobody touched the quest: red when that spec doesn't set the number, and
            red once the quest can be read.
baseline_ratchet.py guards the list. A row that a touched quest (in a dir with several: that part) no longer needs fails.

Only the quest's own dir is read. Not seen, so green: a change in ANOTHER dir to a constant this quest writes, or to a
call of this quest's writer; a write through the varbit's base varp, or through a refs object that isn't a
`Var..References()` or writes inside itself; a new dir that writes its varbit without any QuestDef; code inside a text ("${..}").
Other aliases, overloads and shadowed names can be misread too: this is a reader of plain code, not a compiler.
Can't see either: whether the pinned step is the right one of several at that number; a right number used at the wrong
moment (the reviewer, and the in-game tests); old saves translated by QuestStateMigrations. Spec files
(content/quests/specs) are compared with Quest Helper by quest_speclint.py.

Usage: progress_tests.py [--base origin/main] [--root DIR] [--list-unreadable]
Prints PROGRESS-TESTS quests= writes= unreadable= touched= needed= pinned= excused= bad=; exit 1 when bad, or when
no write was read.
"""
import argparse
import collections
import glob
import os
import re
import subprocess
import sys
import tarfile
import tempfile
import tomllib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import qh_semantic as qs  # noqa: E402

TESTS = "content/quests/src/test/kotlin"
ALLOW = "tools/quest-check/progress_tests_allow.tsv"
STEPS = "tools/quest-check/qh_steps.tsv"
SPECS = "content/quests/specs"
NAME = r"(?:\w+\.)*[A-Z][A-Z_0-9]*"
# Our dir -> Quest Helper's, where the names differ and qh_semantic.ALIAS hasn't the pair. qh_semantic guesses by the
# first ten letters, which gives dragonslayer2 Dragon Slayer I's helper; here a guess is never taken.
HELPERS = {"bigchompy": "bigchompybirdhunting", "blackknights": "blackknightfortress",
           "dragonslayer2": "dragonslayerii", "ernest": "ernestthechicken",
           "gardenoftranquillity": "gardenoftranquility", "legends": "legendsquest", "magearena": "themagearenai",
           "monkeymadness1": "monkeymadnessi", "mudfoot": "mudfootsbigadventure", "observatory": "observatoryquest",
           "princeali": "princealirescue", "ribbitingtale": "theribbitingtaleofalilypadlabourdispute",
           "skippy": "skippyandthemogres", "waterfall": "waterfallquest", "zogre": "zogreflesheaters"}


def plain(text):
    """Kotlin without comments (strings kept); the character '"' starts no string."""
    text = re.sub(r"'\\?\"'", "' '", text)
    return re.sub(r'"(?:\\.|[^"\\\n])*"|/\*.*?\*/|//[^\n]*', lambda m: m.group(0) if m.group(0)[0] == '"' else " ",
                  text, flags=re.S)


def read_dir(path):
    return {os.path.relpath(f, path).replace("\\", "/"): plain(qs.read(f))
            for f in sorted(glob.glob(os.path.join(path, "**", "*.kt"), recursive=True))}


READS = {"register", "default", "questState", "isQuestComplete", "isQuestStarted", "keepItems", "registerExtra",
         "registerDone", "grantUpdate", "grantQuest", "completeQuest", "showQuestComplete", "record", "grant", "door"}
# After a QuestDef: compared, or a field that can't lead to its var.
HARMLESS = r"\s*(?:==|!=|\.(?:complete|name|listRow)\b)"
DEF = re.compile(r"\bval\s+(\w+)\s*(?::\s*QuestDef\s*)?(?:=|by\s+lazy\s*\{)\s*(?:QuestSpecs\.load\(\w+\)\.let\s*\{"
                 r"\s*\w+\s*->\s*)?QuestDef\s*\(")


class Consts:
    """The numbers and strings of `const val`s, by file and by owning class or object; None = not a plain one."""

    def __init__(self, srcs):
        self.file, self.owner, self.any = {}, {}, collections.defaultdict(set)
        for f, src in srcs.items():
            spans = []
            for m in re.finditer(r"\b(?:class|object|interface)\s+(\w+)", src):
                b = src.find("{", m.end())
                if b >= 0:
                    spans.append((b, qs.match_close(src, b, "{", "}"), m.group(1)))
            for m in re.finditer(r"\bconst val (\w+)(?::\s*\w+)?\s*=\s*([^\n;}]+)", src):
                text = m.group(2).strip()
                v = int(text) if text.isdigit() else text[1:-1] if re.fullmatch(r'"[^"$]*"', text) else None
                self.file.setdefault(f, {}).setdefault(m.group(1), set()).add(v)
                self.any[m.group(1)].add(v)
                for b, e, n in spans:
                    if b < m.start() < e:
                        self.owner.setdefault((n, m.group(1)), set()).add(v)
            for m in re.finditer(r"(?<!const )\bval ([A-Z][A-Z_0-9]*)\b", src):
                self.file.setdefault(f, {}).setdefault(m.group(1), set()).add(None)  # a number it can't vouch for

    def value(self, tok, f=None):
        """The value of `12`, `NAME` or `Owner.NAME`; None when unknown or not the same everywhere."""
        if tok.isdigit():
            return int(tok)
        parts = tok.split(".")
        vals = self.owner.get((parts[-2], parts[-1]), set()) if len(parts) > 1 else \
            self.file.get(f, {}).get(tok) or self.any.get(tok, set())
        return next(iter(vals)) if len(vals) == 1 else None


def expr_end(src, i, stop):
    """Where the expression that starts at src[i] ends: its line's end, or later when it goes on there."""
    k, depth = i, 0
    while k < stop:
        c = src[k]
        if not depth and (c in ")]};" or c == "\n" and src[i:k].strip()
                          and not re.match(r"\s*(?:else\b|\?|\.|:|&&|\|\||\{)", src[k:k + 400])
                          and not re.search(r"(?:[-+*/%=<>,.(]|&&|\|\||\?:|\belse|\bto)\s*$", src[i:k])):
            return k
        depth += (c in "([{") - (c in ")]}")
        k += 1
    return stop


def functions(src):
    """[(name, [parameter names], start, end)] of a file's functions."""
    out = []
    for m in re.finditer(r"\bfun\s+(?:<[^>]*>\s*)?(?:[\w.<>?]+\.)?(\w+)\s*\(", src):
        close = qs.match_close(src, m.end() - 1)
        params = [re.split(r"\s", p.split(":")[0].strip())[-1] for p in qs.split_args(src[m.end():close]) if ":" in p]
        body = re.compile(r"\s*(?::\s*[\w.<>?, ]+?)?\s*([{=])").match(src, close + 1)
        if not body:
            continue
        end = qs.match_close(src, body.end() - 1, "{", "}") if body.group(1) == "{" else expr_end(src, body.end(), len(src))
        out.append((m.group(1), params, m.start(), end if end >= 0 else len(src)))
    return out


def enclosing(src, a):
    """(name, position of the bracket) of the innermost call or bracket around src[a]."""
    depth, i = 0, a - 1
    while i >= 0 and (depth or src[i] not in "([{"):
        depth += (src[i] in ")]}") - (src[i] in "([{")
        i -= 1
    m = re.search(r"(\w+)\s*$", src[max(0, i - 80):max(i, 0)])
    return (m.group(1) if m else "") + src[i:i + 1], i


def arms(body):
    """[(condition, value)] of a `when` body; None when it can't be split."""
    out, i = [], 0
    while body[i:].strip(" \n;"):
        j, depth = i, 0
        while j < len(body) and (depth or body[j:j + 2] != "->"):
            depth += (body[j] in "([{") - (body[j] in ")]}")
            j += 1
        k = j = j + 2
        while k < len(body) and (depth or body[k] not in "\n;" or not body[j:k].strip()):
            depth += (body[k] in "([{") - (body[k] in ")]}")
            k += 1
        if j > len(body) or depth:
            return None
        out.append((body[i:j - 2].strip(" \n;"), body[j:k].strip()))
        i = k
    return out


class Dir:
    """One quest dir's code: its QuestDefs, and for each the numbers it writes, or the places that can't be read."""

    def __init__(self, path):
        # path = <root>/<QUESTS>/<dir>; a spec quest's numbers are in <root>/<SPECS> (#1429)
        self.specs = os.path.join(os.path.dirname(os.path.abspath(path))[:-len(qs.QUESTS)], SPECS)
        self.raw = read_dir(path)
        self.srcs = {f: re.sub(r'"(?:\\.|[^"\\\n])*"', '""', s) for f, s in self.raw.items()}
        self.consts = Consts(self.raw)
        self.funcs = {f: functions(s) for f, s in self.srcs.items()}
        self.code = sorted(" ".join(s.split()) for s in self.srcs.values())
        self.defs, self.parts, loose = {}, {}, []  # defs: constant -> (var name, {symbols}, complete)
        finds = collections.defaultdict(set)
        for s in self.raw.values():
            for o in re.finditer(r"\bobject\s+(\w+)\s*:\s*(?:\w+\.)*Var\w*References\(\)\s*\{", s):
                for v in re.finditer(r'\bval\s+(\w+)\s*=\s*find\(\s*"([^"]+)"', s[o.end():qs.match_close(s, o.end() - 1, "{", "}")]):
                    finds[v.group(2)].add(f"{o.group(1)}.{v.group(1)}")
        for f, s in self.srcs.items():
            n = 0
            for m in DEF.finditer(s):
                body = s[m.end():qs.match_close(s, m.end() - 1)]
                v = re.search(r"\bvar(?:p|bit)\s*=\s*\{\s*(\w+\.\w+)\s*\}", body)
                name = next((i for i, syms in finds.items() if v and v.group(1) in syms), None)
                done = re.search(r"\bcomplete\s*=\s*([\w.]+)", body)
                if name:
                    n += 1
                    self.defs[m.group(1)] = (name, finds[name], self.consts.value(done.group(1), f) if done else None)
            if len(re.findall(r"(?<!class )\bQuestDef\s*\(", s)) > n:
                loose.append(f"{f}: a QuestDef it can't read")
        owned = {n for n, *_ in self.defs.values()}
        self.parts = {v: ({}, [], done) for v, _, done in self.defs.values()}
        self.real = self.real_table()
        for f, s in self.srcs.items():
            for m in re.finditer(r"\bsetQuestState\(", s):
                args = qs.split_args(s[m.end():qs.match_close(s, m.end() - 1)])
                if args and args[0].strip().split(".")[-1] not in self.defs:
                    loose.append(f"{f}: setQuestState({args[0].strip()}, ..) of a quest that isn't declared here")
        for const, (var, syms, done) in self.defs.items():
            self.judge(const, var, syms)
        if loose:
            for v in owned or {""}:
                self.parts.setdefault(v, ({}, [], None))[1].extend(loose)
        if len(owned) == 1 and "" in self.parts:
            self.parts.pop("")

    def judge(self, const, var, syms):
        writes, odd, _ = self.parts[var]
        for f, s in self.srcs.items():
            for m in re.finditer(r"(?<!\w)" + const + r"\b", s):
                before = s[:m.start()]
                if re.search(r"(\bval\s+|import [\w.]*)$", before[-200:]) and not re.match(r"\s+as\b", s[m.end():]) \
                        or re.match(HARMLESS, s[m.end():]):
                    continue
                call, at = enclosing(s, m.start())
                if call == "setQuestState(":
                    args = qs.split_args(s[at + 1:qs.match_close(s, at)])
                    got = self.resolve(args[1] if len(args) == 2 else "", f, at)
                    line = " ".join(s[at - 13:qs.match_close(s, at) + 1].split())
                    for w in got if got is not None else [(f"{f}: {line}", None)]:
                        if w[1] is None:
                            odd.append(w[0])
                        else:
                            writes.setdefault(w[1], set()).add(w[0])
                elif call == "bind(" and re.search(r"\bwith\s*\(\s*spec\s*\)\s*\{\s*$", s[:at - 4]):
                    # a spec quest (#1429): `with(spec) { bind(QUEST, SPEC, ..) }` writes the spec's set_state numbers
                    args = qs.split_args(s[at + 1:qs.match_close(s, at)])
                    name = self.consts.value(args[1].strip(), f) if len(args) > 1 else None
                    path = os.path.join(self.specs, f"{name}.toml") if isinstance(name, str) else ""
                    if args[0].strip().split(".")[-1] == const and os.path.isfile(path):
                        for v in toml_sets(path):
                            writes.setdefault(v, set()).add(f"{f}: spec {name}.toml set_state:{v}")
                    else:
                        odd.append(f"{f}: {const} in a bind(..) whose spec file it can't find")
                elif not (call[-1:] == "(" and self.reading(call[:-1], s, at, m.start())):
                    odd.append(f"{f}: {const} in `{' '.join(s[max(at - 20, 0):m.end() + 20].split())}`")
            for sym in syms:
                for m in re.finditer(r"(?<!\w)" + re.escape(sym) + r"\b", s):
                    call, at = enclosing(s, m.start())
                    if call == "{" and re.search(r"\bvar(?:p|bit)\s*=\s*$", s[:at]) or \
                            call == "vars[" and not re.match(r"\s*\]\s*([-+*]?=(?!=)|\+\+|--)", s[m.end():]) or \
                            call in ("varbit(", "varp(") and re.match(r"\s*\)", s[m.end():]) \
                            and not re.search(r"\bby\s+\w+$", s[:at]) and self.own_reader(call[:-1]) or \
                            call == "listOf(" and self.only_counted(s, at):
                        continue
                    odd.append(f"{f}: {sym} in `{' '.join(s[max(at - 20, 0):m.end() + 20].split())}`")

            for owner in {x.split(".")[0] for x in syms}:  # `with(DemoBits)`, `import a.DemoBits as B`: the var without its name
                for m in re.finditer(r"(?<![\w.])" + owner + r"\b(?!\s*\.\s*(?!(?:run|let|apply|also)\b)\w|\s*:)|import [\w.]*\b" + owner
                                     + r"(?:\.\w+)?\s+as\b", s):
                    odd.append(f"{f}: {owner} in `{' '.join(s[max(m.start() - 20, 0):m.end() + 20].split())}`")

    def own(self, name):
        """The quest's own functions of that name: [(file, function)]."""
        return [(g, x) for g in self.srcs for x in self.funcs[g] if x[0] == name]

    def reading(self, name, s, at, pos, seen=frozenset()):
        """Whether the call name(..) at s[at] only reads or completes the QuestDef at pos. An own function that takes a
        QuestDef goes by its body, also when it has a framework name."""
        takes = [1 for g, (_, _, b, _) in self.own(name) if re.search(r":\s*QuestDef\b", self.header(g, name, b))]
        return self.only_reads(name, s, at, pos, seen) if takes or name not in READS else True

    def header(self, g, name, b):
        src = self.srcs[g]
        return src[b:qs.match_close(src, src.index("(", src.index(name, b)))]

    def own_reader(self, name):
        """No own function called varbit or varp, or only `fun varbit(type: ..): Int = vars[type]`."""
        return all(params and re.search(r"=\s*(?:player\.)?vars\[" + params[0] + r"\]\s*$", self.srcs[g][b:e])
                   for g, (_, params, b, e) in self.own(name))

    def only_reads(self, name, s, at, pos, seen=frozenset()):
        """Whether the quest's own function `name`, called at s[at] with a QuestDef at pos, only reads or completes it."""
        index = len([a for a in qs.split_args(s[at + 1:pos]) if a.strip()])
        found = self.own(name)
        for g, (_, params, b, e) in found:
            src = self.srcs[g]
            if name in seen or index >= len(params) or re.search(r"\w\s*=\s*$", s[at + 1:pos]):
                return False
            first = qs.match_close(src, src.index("(", src.index(name, b)))
            for m in re.finditer(r"(?<![\w.])" + params[index] + r"\b", src[first:e]):
                p = first + m.start()
                if re.match(HARMLESS, src[first + m.end():]):
                    continue
                call, inner = enclosing(src, p)
                if call[-1:] != "(" or not self.reading(call[:-1], src, inner, p, seen | {name}):
                    return False
        return bool(found)

    @staticmethod
    def only_counted(s, at):
        """`listOf(VAR to 5, ..).count { (bit, n) -> player.vars[bit] < n }`: the list is read and nothing else."""
        m = re.compile(r"\s*\.(?:count|all|any|none)\s*\{").match(s, qs.match_close(s, at) + 1)
        body = s[m.end():qs.match_close(s, m.end() - 1, "{", "}")] if m else ""
        names = re.match(r"\s*\(?([\w\s,]*)\)?\s*->", body)
        passed = "|".join(re.findall(r"\w+", names.group(1)) if names else ["it"])
        return bool(m) and not re.search(r"(?i)set|(?<![=!<>])=(?!=)|\+\+|--", body) \
            and not re.search(r"\w\([^()]*\b(?:" + passed + r")\b", body)

    def real_table(self):
        """`fun real(stage: Int): Int = when (stage) { A, B -> 1; in C..D -> 2; else -> stage }` as a dict; None when
        there is no such plain table."""
        found = [(f, m) for f, s in self.srcs.items()
                 for m in re.finditer(r"\bfun real\((\w+): Int\): Int =\s*when \((\w+)\) \{", s)]
        if len(found) != 1 or sum(len(re.findall(r"\bfun\s+(?:\w+\.)?real\(", s)) for s in self.srcs.values()) != 1:
            return None
        f, m = found[0]
        s, out = self.srcs[f], {}
        for cond, value in arms(s[m.end():qs.match_close(s, m.end() - 1, "{", "}")]) or [("", "")]:
            if cond == "else" and value == m.group(1):
                continue
            to = self.consts.value(value, f) if re.fullmatch(NAME + r"|\d+", value) else None
            for key in re.split(r"\s*,\s*", cond):
                ends = [self.consts.value(k, f) if re.fullmatch(NAME + r"|\d+", k) else None
                        for k in re.sub(r"^in\s+", "", key).split("..")]
                if to is None or None in ends or len(ends) != (2 if key.startswith("in ") else 1):
                    return None
                for k in range(ends[0], ends[-1] + 1):
                    out.setdefault(k, to)
        return out

    def resolve(self, text, f, at, seen=frozenset()):
        """[(constant, number)] of every value `text` can have at that place; [(place, None)] for one that can't be
        worked out; None when nothing of it can."""
        text = re.sub(r"^\s*\w+\s*=(?!=)", "", text).strip()
        while text[:1] == "(" and qs.match_close(text, 0) == len(text) - 1:
            text = text[1:-1].strip()
        if text[:1] == "{" and qs.match_close(text, 0, "{", "}") == len(text) - 1:
            text = text[1:-1].strip()
        if text == "return":
            return []  # an arm that leaves the function writes nothing
        m = re.fullmatch(r"(?:\w+\.)?(\w+)\.complete", text)
        if m and m.group(1) in self.defs:
            v = self.defs[m.group(1)][2]
            return [(text, v)] if v is not None else None
        if re.fullmatch(NAME + r"|\d+", text):
            v = self.consts.value(text, f)
            return [(text.split(".")[-1], v)] if isinstance(v, int) else None
        m = re.match(r"(?:\w+\.)?real\(", text)
        if m and qs.match_close(text, m.end() - 1) == len(text) - 1:
            got = self.resolve(text[m.end():-1], f, at, seen) if self.real is not None else None
            return [(n, self.real.get(v, v) if v is not None else None) for n, v in got] if got is not None else None
        m = re.match(r"(if|when)\b\s*", text)
        if m:
            end = qs.match_close(text, m.end()) + 1 if text[m.end():m.end() + 1] == "(" else m.end()
            rest = text[end:].strip()
            if m.group(1) == "when":
                got = arms(rest[1:-1]) if rest[:1] == "{" and qs.match_close(rest, 0, "{", "}") == len(rest) - 1 else None
                values = [v for _, v in got or []]
            else:
                values, depth = [], 0
                for e in re.finditer(r"[(\[{]|[)\]}]|\belse\b", rest):
                    depth += (e.group(0) in "([{") - (e.group(0) in ")]}")
                    if e.group(0) == "else" and not depth:
                        values = [rest[:e.start()], rest[e.end():]]
                        break
            return self.join(values, f, at, seen)
        if not re.fullmatch(r"[a-z]\w*", text):
            return None
        owner = min((x for x in self.funcs[f] if x[2] < at < x[3]), key=lambda x: x[3] - x[2], default=None)
        if not owner:
            return None
        src, (name, params, b, e) = self.srcs[f], owner
        if re.search(r"\b" + text + r"\b[\w\s:,)]*->|\bfor\s*\([^)]*\b" + text + r"\b[\w\s:,)]*\bin\b|\bva[lr]\s*\([^)]*\b" + text + r"\b",
                     src[b:at]):
            return None  # a lambda's, a loop's or a destructured value of that name
        local = list(re.finditer(r"\bva[lr]\s+" + text + r"\b(?:\s*:\s*Int)?\s*=\s*", src[b:e]))
        if len(local) != len(re.findall(r"\bva[lr]\s+" + text + r"\b", src[b:e])):
            return None
        if local:
            if len(local) > 1 or "var" in local[0].group(0)[:3] or b + local[0].end() > at:
                return None
            i = b + local[0].end()
            return self.resolve(src[i:expr_end(src, i, e)], f, i, seen)
        if text not in params:
            return None
        if (f, name) in seen:
            return []
        return self.callers(f, name, params.index(text), text, seen | {(f, name)}) \
            or [(f"{f}: {name}(.., {text}, ..), which nothing in this dir calls", None)]

    def join(self, values, f, at, seen):
        got = [self.resolve(v, f, at, seen) for v in values]
        return [w for g in got for w in g] if got and None not in got else None

    def callers(self, f, name, index, param, seen):
        """What a writer's callers pass. In another file with its own function of that name, a call is this writer's
        only when it is made on something (`demo.jump(13)`)."""
        kind = re.search(r"((?:\w+\s+)*)fun\s+(?:[\w.<>?]+\.)?" + name + r"\s*\(", self.srcs[f])
        words = kind.group(1).split() if kind else []
        if "infix" in words or "operator" in words:
            return None
        out = []
        for g, s in self.srcs.items():
            if g != f and "private" in words:
                continue
            theirs = g != f and any(x[0] == name for x in self.funcs[g])
            for m in re.finditer((r"(?<=\.)(?<!this\.)(?<!player\.)(?<!access\.)" if theirs else r"(?<!\w)") + name + r"\b", s):
                if re.search(r"\bfun\s+(?:<[^>]*>\s*)?[\w.<>?]*$|import [\w.]*$", s[max(0, m.start() - 120):m.start()]):
                    continue
                ref = s[max(0, m.start() - 2):m.start()] == "::"
                end = qs.match_close(s, m.end()) + 1 if s[m.end():m.end() + 1] == "(" else m.end()
                where = f"{g}: {' '.join(s[m.start() - 2 * ref:end].split())}"
                if ref:
                    out.append((where, None))
                if s[m.end():m.end() + 1] != "(":
                    continue  # a value or property of the same name
                args = [a for a in qs.split_args(s[m.end() + 1:qs.match_close(s, m.end())]) if a.strip()]
                named = [a for a in args if re.match(r"\s*" + param + r"\s*=(?!=)", a)]
                arg = named[0] if named else args[index] if index < len(args) else None
                got = self.resolve(arg, g, m.start(), seen) if arg else None
                out += got if got is not None else [(where, None)]
        return out


def load_steps(root):
    """{group: {number: {step names}}} of qh_steps.tsv."""
    out = {}
    for line in open(os.path.join(root, STEPS), encoding="utf-8"):
        f = line.rstrip("\n").split("\t")
        if not line.startswith("#") and len(f) > 2:
            steps = out.setdefault(f[0], {})
            if f[1].isdigit():
                steps.setdefault(int(f[1]), set()).add(f[2])
    return out


def group_of(d, var, steps):
    """The quest's group in the table: its part's own, or its helper's; None without one."""
    key = qs.norm(d)
    names = {qs.norm(g): g for g in steps if "@" not in g}
    qd = next((names[k] for k in (qs.norm(HELPERS.get(d, "")), qs.norm(qs.ALIAS.get(key, "")), key) if k in names), None)
    return f"{qd}@{var}" if f"{qd}@{var}" in steps else qd


def pins(root, quest_dir, code):
    """[(group or var, number or None, step, "file: text")] of every `pinned(..)` call in an @Test function that isn't
    @Disabled, for tests in this quest's own package. A number is a constant of the quest's code; `code` = its Dir."""
    out = []
    path = os.path.join(root, TESTS, *qs.QUESTS.split("/kotlin/")[1].split("/"), quest_dir)
    for f, src in read_dir(path).items():
        if re.search(r"@Disabled\b[^{}]*\bclass\b", src):
            continue
        own = Consts({f: src})
        for t in re.finditer(r"@Test\b", src):
            fun = re.compile(r"\bfun\s+(?:`[^`]+`|\w+)\s*\(").search(src, t.end())
            if not fun or "@Disabled" in src[max(0, src.rfind("\n\n", 0, t.start())):fun.start()]:
                continue
            after = qs.match_close(src, fun.end() - 1) + 1
            nxt = re.compile(r"\n\s*(?:@Test|(?:private |internal )?fun |(?:private )?companion )").search(src, after)
            body = src[after:nxt.start() if nxt else len(src)]
            for m in re.finditer(r"(?<![\w.])pinned\(", body):
                args = [a.strip() for a in qs.split_args(body[m.end():qs.match_close(body, m.end() - 1)]) if a.strip()]
                key = args[0] if args else ""
                key = key[1:-1] if key.startswith('"') else own.value(key, f)
                for a in args[1:]:
                    pair = re.fullmatch(r"((?:\w+\.)?real\()?(" + NAME + r')\)?\s+to\s+"([^"]+)"', a)
                    if pair:
                        v = code.consts.value(pair.group(2))
                        if pair.group(1):
                            v = code.real.get(v, v) if code.real is not None else None
                        out.append((key, v if isinstance(v, int) else None, pair.group(3), f"{f}: {a}"))
    return out


def load_allow(root):
    """{(dir or dir@var, number or "*"): reason}, [problems]"""
    rows, bad = {}, []
    path = os.path.join(root, ALLOW)
    for k, raw in enumerate(open(path, encoding="utf-8") if os.path.exists(path) else [], 1):
        if not raw.strip() or raw.startswith("#"):
            continue
        f = [x.strip() for x in raw.rstrip("\n").split("\t")]
        if len(f) != 3 or not (f[1] == "*" or f[1].isdigit()) or len(f[2]) < 10:
            bad.append(f"{ALLOW}:{k}: want quest<TAB>number or *<TAB>reason of 10 characters or more")
            continue
        rows[(f[0], f[1] if f[1] == "*" else int(f[1]))] = f[2]
    return rows, bad


def spec_sets(root, reason):
    """The numbers the spec named in a `spec FILE.toml: ..` reason sets with `set_state:N`; none without such a file."""
    name = re.match(r"spec ([\w-]+\.toml):", reason)
    path = os.path.join(root, SPECS, name.group(1)) if name else ""
    return toml_sets(path) if os.path.isfile(path) else set()


def toml_sets(path):
    """The numbers a spec file sets with `set_state:N` actions, anywhere in it."""
    with open(path, "rb") as f:
        left, found = [tomllib.load(f)], set()
    while left:
        x = left.pop()
        if isinstance(x, (dict, list)):
            left += x.values() if isinstance(x, dict) else x
        elif isinstance(x, str) and re.fullmatch(r"set_state:\d+", x):
            found.add(int(x.split(":")[1]))
    return found


def check(root, base_root, dirs):
    """Judge these quest dirs of `root` against `base_root` -> (Counter of numbers, [problems], [unreadable quests])."""
    n, bad, unreadable = collections.Counter(), [], []
    steps = load_steps(root)
    allow, problems = load_allow(root)
    bad += problems
    base_quests = os.path.join(base_root, qs.QUESTS)
    old = {}  # by var, so a renamed or moved quest keeps its base; a dir without a known var goes by its name
    for d in sorted(os.listdir(base_quests)) if os.path.isdir(base_quests) else []:
        if d != "framework" and os.path.isdir(os.path.join(base_quests, d)):
            was = Dir(os.path.join(base_quests, d))
            for var, (writes, odd, done) in was.parts.items():
                old[var or d] = (writes, odd, was.code, done)
    spec_rows = {k: reason for k, reason in allow.items() if reason.startswith("spec ")}
    for d in dirs:
        code = Dir(os.path.join(root, qs.QUESTS, d))
        n["quests"] += 1
        tests, live, touched = None, set(), set()
        names_here = {f"{d}@{var}" if len(code.parts) > 1 else d for var in code.parts}
        for var, (writes, odd, done) in sorted(code.parts.items()):
            name = f"{d}@{var}" if len(code.parts) > 1 else d
            n["writes"] += sum(len(names) for names in writes.values())
            n["unreadable"] += bool(odd)
            if odd:
                unreadable.append(f"{name}: {odd[0]}" + (f" (+{len(odd) - 1})" if len(odd) > 1 else ""))
            for q, w in [k for k in spec_rows if k[0] == name]:
                reason = spec_rows.pop((q, w))
                if not odd:
                    bad.append(f"{ALLOW}: {q} {w}: this lint can read the quest now; drop the row and pin the number")
                elif w not in spec_sets(root, reason):
                    bad.append(f"{ALLOW}: {q} {w}: no such spec in {SPECS}, or it doesn't set {w}: {reason}")
            had, had_odd, had_code, had_done = old.get(var or d, ({}, [], None, None))
            was = collections.defaultdict(set)
            for v, names in had.items():
                for c in names:
                    was[c].add(v)
            changed = {v for v, names in writes.items() if v not in had or any(c in was and v not in was[c] for c in names)}
            if code.code == had_code if odd or had_odd else not changed and set(had) <= set(writes) and had_code:
                continue
            n["touched"] += 1
            touched.add(name)
            live |= {(name, "*")} | {(name, w) for w in writes}
            group = group_of(d, var, steps)
            if not group:
                if (name, "*") in allow:
                    n["excused"] += 1
                else:
                    bad.append(f"{name}: no Quest Helper match; name its helper in HELPERS, or if Quest Helper doesn't "
                               f"have the quest add `{name}<TAB>*<TAB>reason` to {ALLOW}")
                continue
            if (name, "*") in allow:
                bad.append(f"{ALLOW}: {name} *: Quest Helper has this quest as {group}; excuse single numbers")
            if not writes and not odd:
                bad.append(f"{name}: no progress write found: write its numbers with setQuestState")
                continue
            top = done if isinstance(done, int) else max(steps[group], default=0) + 1
            if odd:
                live |= {(name, w) for w in steps[group]}
                need = {w for w in steps[group] if w < top} | set(writes)
            else:
                need = set(changed)
            need -= {0, done}
            tests = pins(root, d, code) if tests is None else tests
            good = set()
            for key, v, step, text in tests:
                if key not in (group, var or group):
                    continue
                if v is None:
                    bad.append(f"{name}: can't work out the number in {text}")
                elif step not in steps[group].get(v, ()):
                    bad.append(f"{name}: {text} is {v}, where Quest Helper has {sorted(steps[group].get(v, ())) or 'nothing'}")
                else:
                    good.add(v)
            n["needed"] += len(need)
            n["pinned"] += len(need & good)
            excused = {w for w in need - good if (name, w) in allow}
            n["excused"] += len(excused)
            left = sorted(need - good - excused)
            if odd and left:
                bad.append(f"{name}: changed, and this lint can't read {'; '.join(odd[:3])}"
                           f"{f' (+{len(odd) - 3})' if len(odd) > 3 else ''}. Best: make that a plain setQuestState of a constant, "
                           f"then it stays fixed. Or pin every number; missing {left}")
            for w in left if not odd else []:
                has = sorted(steps[group].get(w, ()))
                bad.append(f"{name}: writes {w}, not pinned to a Quest Helper step (has there: "
                           f"{', '.join(has[:4]) or f'nothing; a row in {ALLOW} must say why'})")
            for c, v in sorted((c, v) for v in {0, done} & changed for c in writes[v] if was.get(c) and had_done not in was[c]):
                bad.append(f"{name}: {c} was {sorted(was[c])} and is now {v}, the quest's {'end' if v else 'start'}; if that "
                           f"is meant, write {'`complete`' if v else '0'} itself there")
            # taking a write away needs no pin when Quest Helper has none of the numbers
            if not need and not good and (any(w in steps[group] for w in {*writes, *had} - {0, done})
                                          or any((name, w) not in allow for w in changed)):
                bad.append(f"{name}: its progress writes changed and no test pins any of its numbers (when Quest Helper has "
                           f"none of them: a row in {ALLOW} for {sorted(changed) or 'each'})")
        bad += [f"{ALLOW}: {q} {w} isn't needed: drop the row" for q, w in allow if touched and q.split("@")[0] == d
                and (q in touched or q not in names_here) and (q, w) not in live]
    bad += [f"{ALLOW}: {q} {w}: there is no such quest; drop the row" for q, w in spec_rows]
    return n, bad, unreadable


def git(root, *args):
    return subprocess.run(["git", "-C", root, *args], capture_output=True, check=True).stdout


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="origin/main")
    ap.add_argument("--root", default=".")
    ap.add_argument("--list-unreadable", action="store_true")
    a = ap.parse_args(argv)
    root = git(a.root, "rev-parse", "--show-toplevel").decode().strip()
    base = git(root, "merge-base", a.base, "HEAD").decode().strip()
    quests = os.path.join(root, qs.QUESTS)
    dirs = sorted(d for d in os.listdir(quests) if os.path.isdir(os.path.join(quests, d)) and d != "framework")
    with tempfile.TemporaryDirectory() as tmp:
        tar = os.path.join(tmp, "base.tar")
        git(root, "archive", "-o", tar, base, qs.QUESTS, SPECS)  # the specs too: a spec quest's numbers are there
        with tarfile.open(tar) as t:
            t.extractall(os.path.join(tmp, "base"), filter="data")
        n, bad, unreadable = check(root, os.path.join(tmp, "base"), dirs)
    for x in unreadable if a.list_unreadable else []:
        print("unreadable " + x)
    for x in bad:
        print("PROGRESS-TEST " + x)
    print("PROGRESS-TESTS " + " ".join(f"{k}={n[k]}" for k in (
        "quests", "writes", "unreadable", "touched", "needed", "pinned", "excused")) + f" bad={len(bad)} base={base[:9]}")
    return 1 if bad or not n["writes"] else 0


if __name__ == "__main__":
    sys.exit(main())
