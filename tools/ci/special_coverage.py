#!/usr/bin/env python3
"""Special-attack coverage from the cache (trust pyramid #7, 2026-12-10; the Excalibur class).

Every weapon the cache gives a special bar (enum sa_energy_requirements: obj -> energy) needs a
registered special (register{Melee,Ranged,Magic,Instant}(<obj>, ..) in content/**/src/main), or the
bar shows and the click does nothing. Gaps known today sit in special_coverage_baseline.txt (only
shrinks; baseline_ratchet.py); a NEW gap fails.

  special_coverage.py                 check (Batch boot): reads special_weapons.tsv, no cache needed
  special_coverage.py --regen [--cache ~/code/rsmod/.data/cache/vanilla]
                                      rewrite special_weapons.tsv from the cache (local; on a cache update)
Prints SPECIAL-COVERAGE weapons=N registered=R baseline=B new=K.
"""
import os
import re
import struct
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
WEAPONS = os.path.join(HERE, "special_weapons.tsv")
BASELINE = os.path.join(HERE, "special_coverage_baseline.txt")
REG = re.compile(r"register(?:Melee|Ranged|Magic|Instant)\(\s*([A-Za-z_][\w.]*)")
FIND = re.compile(r"\b(?:val|var)\s+(\w+)\s*(?::\s*\w+\s*)?(?:=|by)\s*find\(\s*\"([^\"]+)\"")
LISTDEF = re.compile(r"\b(?:val|var)\s+(\w+)\s*(?::[^=]+)?=\s*(?:listOf|setOf|arrayOf)\(", re.S)
LISTCALL = re.compile(r"\b(?:listOf|setOf|arrayOf)\(")
FINDARG = re.compile(r"^find\(\s*\"([^\"]+)\"")
# for (obj in sword.objs()) / for (dagger in DorgObjs.daggers): loop variable -> iterated expression.
FORANY = re.compile(r"for\s*\(\s*(\w+)\s+in\b")
FORIN = re.compile(r"for\s*\(\s*(\w+)\s+in\s+([\w.]+)\s*(\(\s*\))?\s*\)")


def sym(kind):
    out = {}
    for line in open(os.path.join(ROOT, ".data", "symbols", f"{kind}.sym"), encoding="utf-8"):
        p = line.rstrip("\n").split("\t")
        if len(p) >= 2:
            out[p[0]] = p[1]
    return out


def decode_enum(data):
    """OSRS enum config: 1 keytype, 2 valtype, 3 default str, 4 default int, 5 str map, 6 int map."""
    i, out = 0, {}
    while i < len(data):
        op = data[i]
        i += 1
        if op == 0:
            break
        if op in (1, 2):
            i += 1
        elif op == 3:
            i = data.index(0, i) + 1
        elif op == 4:
            i += 4
        elif op in (5, 6):
            (n,) = struct.unpack_from(">H", data, i)
            i += 2
            for _ in range(n):
                (k,) = struct.unpack_from(">i", data, i)
                i += 4
                if op == 5:
                    j = data.index(0, i)
                    out[k] = data[i:j].decode("latin-1")
                    i = j + 1
                else:
                    out[k] = struct.unpack_from(">i", data, i)[0]
                    i += 4
        else:
            raise ValueError(f"enum opcode {op}")
    return out


def regen(cache_dir):
    sys.path.insert(0, os.path.join(ROOT, "tools", "npc-anims"))
    from jagcache import Cache

    enum_id = next(int(k) for k, v in sym("enum").items() if v == "sa_energy_requirements")
    data = Cache(os.path.expanduser(cache_dir)).group_files(2, 8)[enum_id]
    objs = sym("obj")
    rows = sorted((objs.get(str(k), f"obj_{k}"), e) for k, e in decode_enum(data).items())
    with open(WEAPONS, "w", encoding="utf-8", newline="\n") as f:
        f.write("# obj\tenergy (x10 %): cache enum sa_energy_requirements; regenerate with\n")
        f.write("# python -I tools/ci/special_coverage.py --regen (on a cache update)\n")
        for name, e in rows:
            f.write(f"{name}\t{e}\n")
    print(f"special_coverage: wrote {len(rows)} weapons to {os.path.relpath(WEAPONS, ROOT)}")


def balanced(text, start):
    """The text inside the parenthesis opened just before [start], up to its matching close."""
    depth, i = 1, start
    while i < len(text) and depth:
        depth += {"(": 1, ")": -1}.get(text[i], 0)
        i += 1
    return text[start : i - 1]


def split_args(body):
    """Top-level comma-separated items of a call's argument text."""
    out, depth, cur = [], 0, ""
    for ch in body:
        if ch == "," and depth == 0:
            out.append(cur)
            cur = ""
            continue
        depth += {"(": 1, ")": -1}.get(ch, 0)
        cur += ch
    out.append(cur)
    return [x.strip() for x in out if x.strip()]


def list_items(body):
    """A list's items: a property name (its last segment), or the obj name of an inline find("x")."""
    out = []
    for item in split_args(body):
        m = FINDARG.match(item)
        out.append(("name", m.group(1)) if m else ("prop", item.split(".")[-1]))
    return out


def fun_lists(text, name):
    """Every listOf/setOf/arrayOf item in the body of `fun name(` (up to the next blank line)."""
    m = re.search(r"\bfun\s+" + re.escape(name) + r"\s*\(", text)
    if not m:
        return []
    body = text[m.end() :].split("\n\n", 1)[0]
    out = []
    for c in LISTCALL.finditer(body):
        out += list_items(balanced(body, c.end()))
    return out


def kotlin_files():
    out = subprocess.run(["git", "-C", ROOT, "ls-files", "*.kt"], capture_output=True, text=True).stdout
    return [p for p in out.splitlines() if "/src/main/" in p]


def registered(sources=None):
    """Obj names with a register{Melee,Ranged,Magic,Instant}; sources = [(path, text)] (default: the repo).

    A property or list name resolves in the registering file first, then anywhere (refs objects
    live in other files). A loop the resolver can't read (`for (x in listOf(..))`, a parameter)
    resolves to nothing rather than to an unrelated property of the same name.
    """
    if sources is None:
        sources = [(p, open(os.path.join(ROOT, p), encoding="utf-8", errors="replace").read()) for p in kotlin_files()]
    props, lists, local_props, local_lists, regs = {}, {}, {}, {}, []
    for p, text in sources:
        fp, fl = {}, {}
        for m in FIND.finditer(text):
            fp.setdefault(m.group(1), set()).add(m.group(2))
            props.setdefault(m.group(1), set()).add(m.group(2))
        for m in LISTDEF.finditer(text):
            fl[m.group(1)] = list_items(balanced(text, m.end()))
            lists.setdefault(m.group(1), fl[m.group(1)])
        local_props[p], local_lists[p] = fp, fl
        if p.startswith("content/"):
            fors = list(FORANY.finditer(text))
            for m in REG.finditer(text):
                r = m.group(1).split(".")[-1]
                # The loop a variable belongs to: the nearest `for (r in ..)` before the call (one name
                # like `obj` is reused by many loops in a file).
                f = next((f for f in reversed(fors) if f.start() < m.start() and f.group(1) == r), None)
                loop = None
                if f:
                    lm = FORIN.match(text, f.start())
                    loop = (lm.group(2).split(".")[-1], bool(lm.group(3))) if lm else ("", False)
                regs.append((p, r, loop, text))

    def resolve(p, items):
        out = set()
        for kind, v in items:
            out |= {v} if kind == "name" else local_props[p].get(v) or props.get(v, {v})
        return out

    names = set()
    for p, r, loop, text in regs:
        if loop:
            # A loop variable: the iterated list property, or the lists a called function returns.
            target, call = loop
            if not target:
                continue
            items = fun_lists(text, target) if call else local_lists[p].get(target) or lists.get(target, [])
            names |= resolve(p, items)
        else:
            names |= resolve(p, [("prop", r)])
    return names


def main(argv):
    if "--regen" in argv:
        cache = argv[argv.index("--cache") + 1] if "--cache" in argv else "~/code/rsmod/.data/cache/vanilla"
        regen(cache)
        return 0
    weapons = [l.split("\t")[0] for l in open(WEAPONS, encoding="utf-8") if l.strip() and not l.startswith("#")]
    base = set()
    if os.path.exists(BASELINE):
        base = {l.strip() for l in open(BASELINE, encoding="utf-8") if l.strip() and not l.startswith("#")}
    reg = registered()
    missing = [w for w in weapons if w not in reg]
    new = [w for w in missing if w not in base]
    fixed = sorted(base - set(missing))
    print(f"SPECIAL-COVERAGE weapons={len(weapons)} registered={len(weapons) - len(missing)} baseline={len(base)} new={len(new)}")
    for w in new:
        print(f"::error::special_coverage: {w} has a special bar in the cache but no registered special (the bar does nothing)")
    for w in fixed:
        print(f"  baseline row registered now (remove it): {w}")
    return 1 if new else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
