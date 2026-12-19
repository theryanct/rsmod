#!/usr/bin/env python3
"""A quest that is new, or whose progress numbers changed against main, needs a fast test that pins them to
Quest Helper's steps (the model: RfdProgressTest, 2026-12-18; a full suite found Skrach one step behind, a
review found Pirate Pete). Quests nobody touches need nothing.

Touched: the numbers a quest writes (constants worked out, so renumbering `AGREED` counts, moving or renaming
it doesn't) differ from the merge base. Several quests in one dir, each on its own var, are judged apart.

The test: under content/quests/src/test, in an @Test function, calls like

    pinned("recipefordisaster@100_ogre_prog", RfdOgre.AGREED to "talkToRantzOnCoast", ...)

The first argument is the quest's group in qh_steps.tsv: its helper's name, `helper@var`, or the var alone. This
lint doesn't trust the test: it works out each number itself and looks the step up in qh_steps.tsv at that
number. So a test that compares nothing, or names a step that isn't there, counts for nothing.
Needed: a pin for every number that is new (all of them in a new quest). Not 0, and not the QuestDef's `complete`
(qh_semantic.py's END-STATE compares that with the cache).

A number Quest Helper has no step for, or a quest it doesn't have, needs a row in progress_tests_allow.tsv:
    quest dir or dir@var <TAB> number, or * for all <TAB> reason (10 characters or more)
A row for a number that a touched quest no longer writes is stale and fails. baseline_ratchet.py guards the list.

Can't see: whether the pinned step is the right one of several at that number, or a number used at the wrong
moment with the numbers unchanged (the reviewer, and the in-game tests). Spec-file quests (content/quests/specs)
are compared with Quest Helper by quest_speclint.py. A changed write it can't work out is red, never skipped.

Usage: progress_tests.py [--base origin/main] [--root DIR]
Prints PROGRESS-TESTS quests= writes= unread= touched= needed= pinned= excused= bad=; exit 1 when bad, or when
no quest was read.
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

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import qh_semantic as qs  # noqa: E402

TESTS = "content/quests/src/test/kotlin"
ALLOW = "tools/quest-check/progress_tests_allow.tsv"
STEPS = "tools/quest-check/qh_steps.tsv"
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
    """Kotlin without comments (strings kept)."""
    return re.sub(r'"(?:\\.|[^"\\\n])*"|/\*.*?\*/|//[^\n]*', lambda m: m.group(0) if m.group(0)[0] == '"' else " ",
                  text, flags=re.S)


def read_dir(path):
    return {os.path.relpath(f, path).replace("\\", "/"): plain(qs.read(f))
            for f in sorted(glob.glob(os.path.join(path, "**", "*.kt"), recursive=True))}


class Consts:
    """The numbers and strings of `const val`s, by file and by owning class or object."""

    def __init__(self, srcs):
        self.file, self.owner, self.any = {}, {}, collections.defaultdict(set)
        for f, src in srcs.items():
            owners = [(m.start(), src.find("{", m.end()), m.group(1))
                      for m in re.finditer(r"\b(?:class|object|interface)\s+(\w+)", src)]
            spans = [(b, qs.match_close(src, b, "{", "}"), n) for _, b, n in owners if b >= 0]
            for m in re.finditer(r'\bconst val (\w+)(?::\s*\w+)?\s*=\s*(?:(\d+)\b|"([^"]*)")', src):
                v = int(m.group(2)) if m.group(2) else m.group(3)
                self.file.setdefault(f, {})[m.group(1)] = v
                self.any[m.group(1)].add(v)
                for b, e, n in spans:
                    if b < m.start() < e:
                        self.owner.setdefault((n, m.group(1)), set()).add(v)

    def value(self, tok, f=None):
        """The value of `12`, `NAME` or `Owner.NAME`; None when unknown or not the same everywhere."""
        if tok.isdigit():
            return int(tok)
        parts = tok.split(".")
        if len(parts) == 1 and tok in self.file.get(f, {}):
            return self.file[f][tok]
        vals = self.owner.get((parts[-2], parts[-1]), set()) if len(parts) > 1 else self.any.get(tok, set())
        return next(iter(vals)) if len(vals) == 1 else None


def functions(src):
    """[(name, [parameter names], start, end)] of a file's functions."""
    out = []
    for m in re.finditer(r"\bfun\s+(?:<[^>]*>\s*)?(?:[\w.<>?]+\.)?(\w+)\s*\(", src):
        close = qs.match_close(src, m.end() - 1)
        params = [p.split(":")[0].split()[-1] for p in qs.split_args(src[m.end():close]) if ":" in p]
        body = re.compile(r"\s*(?::\s*[\w.<>?, ]+?)?\s*([{=])").match(src, close + 1)
        if not body:
            continue
        end = qs.match_close(src, body.end() - 1, "{", "}") if body.group(1) == "{" else src.find("\n\n", body.end())
        out.append((m.group(1), params, m.start(), end if end >= 0 else len(src)))
    return out


def calls(src, writers):
    """(position, written argument) of each call of a writer; a declaration is no call."""
    for m in re.finditer(r"\b(" + "|".join(sorted(writers)) + r"|set\w*(?:State|Stage)|advance(?:To)?)\(", src):
        if re.search(r"\bfun\s+(?:<[^>]*>\s*)?[\w.<>?]*$", src[max(0, m.start() - 80):m.start()]):
            continue
        args = [a for a in qs.split_args(src[m.end():qs.match_close(src, m.end() - 1)]) if a.strip()]
        at = writers.get(m.group(1), -1)
        if not args or at >= len(args):
            continue
        yield m.start(), re.sub(r"\s+", " ", re.sub(r"^\s*\w+\s*=(?!=)", "", args[at])).strip()


def writers_of(srcs):
    """{function: index of the parameter it writes}: functions that pass a parameter of theirs on to a writer, under
    any name (Awowogei's `reach(value)`), also through one another."""
    out, funcs = {"setQuestState": -1}, {f: functions(src) for f, src in srcs.items()}
    while True:
        more = {name: params.index(arg) for f, src in srcs.items() for at, arg in calls(src, out)
                for name, params, b, e in funcs[f] if b < at < e and arg in params and name not in out}
        if not more:
            return out
        out.update(more)


def writes_in(src, f, consts, writers):
    """[number, or the argument's text when it can't be worked out] for each progress write in a file."""
    out, funcs = [], functions(src)
    for at, arg in calls(src, writers):
        if any(b < at < e and arg in params for _, params, b, e in funcs):
            continue  # a writer passing its own parameter on: its callers count
        toks = [arg]
        if re.match(r"(if|when)\b", arg):  # if (state == A) B else C: B and C are written, A is not
            rest, was = re.sub(r"[^;{]*?->", " ", arg), None
            while rest != was:
                rest, was = re.sub(r"\([^()]*\)", " ", rest), rest
            toks = re.findall(r"(?<![\w.])(?:" + NAME + r"|\d+)(?![\w(])", rest) or [arg]
        vals = [consts.value(t, f) if re.fullmatch(NAME + r"|\d+", t) else None for t in toks] or [None]
        out += [arg if not isinstance(v, int) else v for v in vals]
    return out


def parts_of(path):
    """{"" or var: (Counter of written numbers, {complete values})} for one quest dir; "" = files of no one part."""
    srcs = read_dir(path)
    consts, writers = Consts(srcs), writers_of(srcs)
    defs = [(n, v.split(":")[1], c) for n, v, c, _ in qs.quest_defs(path) if v] if srcs else []
    split = len({v for _, v, _ in defs}) > 1
    folder = collections.defaultdict(set)  # folder -> the vars of the QuestDefs in its own files
    for f, src in srcs.items():
        folder[os.path.dirname(f)] |= {v for n, v, _ in defs if split and "QuestDef(" in src and f'"{n}"' in src}
    out = {}
    for f, src in srcs.items():
        own = folder[os.path.dirname(f)]
        key = next(iter(own)) if len(own) == 1 else ""
        n, done = out.setdefault(key, (collections.Counter(), set()))
        n.update(writes_in(src, f, consts, writers))
        done |= {c for _, v, c in defs if key in ("", v) and isinstance(c, int)}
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
    qd = next((names[k] for k in (HELPERS.get(d), qs.ALIAS.get(key), key) if k in names), None)
    return f"{qd}@{var}" if f"{qd}@{var}" in steps else qd


def pins(root, quest_dir):
    """[(group or var, number or None, step, "file: text")] of every `pinned(..)` call in an @Test function that
    isn't @Disabled, for tests in this quest's own package."""
    out = []
    main = read_dir(os.path.join(root, qs.QUESTS, quest_dir))
    path = os.path.join(root, TESTS, *qs.QUESTS.split("/kotlin/")[1].split("/"), quest_dir)
    for f, src in read_dir(path).items():
        consts = Consts({**main, "test/" + f: src})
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
                key = key[1:-1] if key.startswith('"') else consts.value(key, "test/" + f)
                for a in args[1:]:
                    pair = re.fullmatch(r"(" + NAME + r'|\d+)\s+to\s+"([^"]+)"', a)
                    if pair:
                        out.append((key, consts.value(pair.group(1), "test/" + f), pair.group(2), f"{f}: {a}"))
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


def check(root, base_root, dirs):
    """Judge these quest dirs of `root` against the same dirs of `base_root` -> (Counter of numbers, [problems])."""
    n, bad = collections.Counter(), []
    steps = load_steps(root)
    allow, problems = load_allow(root)
    bad += problems
    for d in dirs:
        now = parts_of(os.path.join(root, qs.QUESTS, d))
        old = parts_of(os.path.join(base_root, qs.QUESTS, d))
        n["quests"] += 1
        tests, touched = None, False
        for var, (writes, done) in sorted(now.items()):
            n["writes"] += sum(writes.values())
            n["unread"] += sum(c for w, c in writes.items() if not isinstance(w, int))
            before = old.get(var, (collections.Counter(), set()))[0]
            if var not in old and done and not writes and (f"{d}@{var}" if var else d, "*") not in allow:
                bad.append(f"{d}@{var}: new, and no progress write found: write its numbers with setQuestState")
                touched = True
                continue
            if writes == before:
                continue
            touched = True
            n["touched"] += 1
            name = f"{d}@{var}" if var else d
            new = {w for w in writes if w not in before}
            unread = sorted(w for w in writes if not isinstance(w, int) and writes[w] > before[w])
            if (name, "*") in allow:
                n["excused"] += 1
                continue
            for w in unread:
                bad.append(f"{name}: can't work out the number in `{w[:80]}`: write it as one constant")
            group = group_of(d, var, steps)
            if not group:
                bad.append(f"{name}: no Quest Helper match; name its helper in HELPERS, or add `{name}<TAB>*<TAB>reason` to {ALLOW}")
                continue
            tests = pins(root, d) if tests is None else tests
            mine = [t for t in tests if t[0] in (group, var or group)]
            good = set()
            for _, v, step, text in mine:
                if v is None:
                    bad.append(f"{name}: can't work out the number in {text}")
                elif step not in steps[group].get(v, ()):
                    bad.append(f"{name}: {text} is {v}, where Quest Helper has {sorted(steps[group].get(v, ())) or 'nothing'}")
                else:
                    good.add(v)
            need = {w for w in new if isinstance(w, int) and w and w not in done}
            n["needed"] += len(need)
            for w in sorted(need):
                if w in good:
                    n["pinned"] += 1
                elif (name, w) in allow:
                    n["excused"] += 1
                else:
                    has = sorted(steps[group].get(w, ()))
                    bad.append(f"{name}: writes {w}, not pinned to a Quest Helper step (has there: "
                               f"{', '.join(has[:4]) or f'nothing; a row in {ALLOW} must say why'})")
            if not need and not good:
                bad.append(f"{name}: its progress writes changed and no test pins any of its numbers")
        if touched:
            live = {(f"{d}@{v}" if v else d, w) for v, (writes, _) in now.items() for w in [*writes, "*"]}
            bad += [f"{ALLOW}: {q} no longer writes {w}: drop the row" for q, w in allow
                    if q.split("@")[0] == d and (q, w) not in live]
    return n, bad


def git(root, *args):
    return subprocess.run(["git", "-C", root, *args], capture_output=True, check=True).stdout


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="origin/main")
    ap.add_argument("--root", default=".")
    a = ap.parse_args(argv)
    root = git(a.root, "rev-parse", "--show-toplevel").decode().strip()
    base = git(root, "merge-base", a.base, "HEAD").decode().strip()
    quests = os.path.join(root, qs.QUESTS)
    dirs = sorted(d for d in os.listdir(quests) if os.path.isdir(os.path.join(quests, d)) and d != "framework")
    with tempfile.TemporaryDirectory() as tmp:
        tar = os.path.join(tmp, "base.tar")
        git(root, "archive", "-o", tar, base, qs.QUESTS)
        with tarfile.open(tar) as t:
            t.extractall(os.path.join(tmp, "base"), filter="data")
        n, bad = check(root, os.path.join(tmp, "base"), dirs)
    for x in bad:
        print("PROGRESS-TEST " + x)
    print("PROGRESS-TESTS " + " ".join(f"{k}={n[k]}" for k in (
        "quests", "writes", "unread", "touched", "needed", "pinned", "excused")) + f" bad={len(bad)} base={base[:9]}")
    return 1 if bad or not n["writes"] else 0


if __name__ == "__main__":
    sys.exit(main())
