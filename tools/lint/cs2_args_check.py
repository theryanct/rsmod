"""Check every `runClientScript(<id>, ...)` call against the cs2 arg counts declared in the cache.

Usage: python tools/lint/cs2_args_check.py [--cache DIR] [--all]

The client allocates a script's int/string/long arg arrays from the counts in the script's footer
and fills them in order, one list per type. Sending an extra (or wrongly typed) arg throws in the
client ("Client error: <id> -1 AIOOBE"), so the counts have to match exactly. (Sending too few is
silently zero-filled, which is usually a bug too, so it's flagged the same way.)

Script ids are int literals or `const val NAME = <int>` references, resolved by scope: `X.NAME`
from `object X`, a bare `NAME` from the same file first, then the same directory, then the repo.
Arg types are inferred from the Kotlin text: literals, `.toLong()`, `.packed`/`.id`, `if (..) 1
else 0`, a local `val x = <expr>` (recursively), and finally the declared type of the name's last
dotted segment (`val|var name: String|Long|Int` anywhere in the repo, used only when the repo
agrees on one type). Anything else is reported as UNVERIFIED rather than guessed; so are calls with
a spread (`*array`) or a list argument.

Exits 1 when any call mismatches. Exits 0 with a note when the cache dir is missing (CI has none
at lint time). `--all` also prints the calls that match.

Footer layout (rev 243, validated against every script in the cache): the last u16 is the
switch-section length; the switch section is u8 tableCount then per table u16 n + n*(i32 key,
i32 jump). The 16 bytes before it are i32 instructionCount, u16 intLocals, stringLocals,
longLocals, intArgs, stringArgs, longArgs.
"""
import argparse
import os
import re
import struct
import sys

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".."))
DEFAULT_CACHE = os.path.expanduser("~/code/rsmod/.data/cache/enriched")
SKIP_DIRS = {"build", ".git", ".gradle", ".claude", ".scratch", "node_modules", ".data"}
TYPE_KIND = {"String": "s", "Long": "l", "Int": "i"}


def footer(data):
    """-> (intArgs, stringArgs, longArgs) for one cs2 script's bytes."""
    switch_len = struct.unpack(">H", data[-2:])[0]
    switch_start = len(data) - 2 - switch_len
    end = switch_start - 16
    if end < 0:
        raise ValueError("script too short for a footer")
    _, _, _, _, ia, sa, la = struct.unpack(">iHHHHHH", data[end:switch_start])
    p = switch_start + 1
    for _ in range(data[switch_start]):
        n = struct.unpack(">H", data[p:p + 2])[0]
        p += 2 + 8 * n
    if p != len(data) - 2:
        raise ValueError("switch section does not end at the trailer")
    return ia, sa, la


def kt_files():
    for dirpath, dirnames, filenames in os.walk(ROOT):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for f in filenames:
            if f.endswith(".kt") or f.endswith(".kts"):
                yield os.path.join(dirpath, f)


def strip_comments(text):
    # Blank comments out but keep their newlines so reported line numbers stay right.
    out, i, n = [], 0, len(text)
    while i < n:
        if text[i] == '"':
            j = i + 1
            while j < n and text[j] != '"':
                j += 2 if text[j] == "\\" else 1
            out.append(text[i:j + 1])
            i = j + 1
        elif text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            out.append(" " * (j - i))
            i = j
        elif text.startswith("/*", i):
            j = text.find("*/", i + 2)
            j = n if j < 0 else j + 2
            out.append(re.sub(r"[^\n]", " ", text[i:j]))
            i = j
        else:
            out.append(text[i])
            i += 1
    return "".join(out)


def matching(text, start):
    """text[start] is an opening bracket; -> index of its match (strings skipped)."""
    depth, i, in_str = 0, start, False
    while i < len(text):
        ch = text[i]
        if in_str:
            if ch == "\\":
                i += 2
                continue
            if ch == '"':
                in_str = False
        elif ch == '"':
            in_str = True
        elif ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return -1


def split_args(s):
    out, depth, cur, in_str, i = [], 0, [], False, 0
    while i < len(s):
        ch = s[i]
        cur.append(ch)
        if in_str:
            if ch == "\\" and i + 1 < len(s):
                cur.append(s[i + 1])
                i += 1
            elif ch == '"':
                in_str = False
        elif ch == '"':
            in_str = True
        elif ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        elif ch == "," and depth == 0:
            cur.pop()
            out.append("".join(cur).strip())
            cur = []
        i += 1
    tail = "".join(cur).strip()
    if tail:
        out.append(tail)
    return out


class Repo:
    def __init__(self):
        self.texts = {}
        self.consts = []  # (path, object name or None, name, value)
        self.global_types = {}
        for path in kt_files():
            with open(path, encoding="utf-8", errors="replace") as fh:
                text = strip_comments(fh.read())
            self.texts[path] = text
            objs = [(m.start(), m.group(1)) for m in re.finditer(r"\bobject\s+(\w+)", text)]
            for m in re.finditer(r"\bconst\s+val\s+(\w+)\s*(?::\s*Int\s*)?=\s*(-?\d+)\b(?![.L])", text):
                owner = None
                for pos, name in objs:
                    if pos < m.start():
                        owner = name
                self.consts.append((path, owner, m.group(1), int(m.group(2))))
            for m in re.finditer(r"\b(?:val|var)\s+(\w+)\s*:\s*([A-Z]\w*)", text):
                self.global_types.setdefault(m.group(1), set()).add(m.group(2))

    def resolve_id(self, path, expr):
        if re.fullmatch(r"\d+", expr):
            return int(expr)
        parts = expr.split(".")
        name = parts[-1]
        cands = [c for c in self.consts if c[2] == name]
        if len(parts) > 1:
            cands = [c for c in cands if c[1] == parts[-2]] or cands
        for scope in (lambda c: c[0] == path,
                      lambda c: os.path.dirname(c[0]) == os.path.dirname(path),
                      lambda c: True):
            vals = {c[3] for c in cands if scope(c)}
            if len(vals) == 1:
                return vals.pop()
            if len(vals) > 1:
                return sorted(vals)
        return None


class FileTypes:
    """Local name -> kind lookup, using the nearest declaration before the call site."""

    def __init__(self, repo, text):
        self.repo = repo
        self.pos = 0
        self.decl = {}
        for m in re.finditer(r"\b(\w+)\s*:\s*([A-Z][\w<>]*)\??\s*(?=[,)=\n]|$)", text):
            self.decl.setdefault(m.group(1), []).append((m.start(), m.group(2)))
        self.init = {}
        for m in re.finditer(r"\bva[lr]\s+(\w+)\s*=\s*([^\n]+)", text):
            self.init.setdefault(m.group(1), []).append((m.start(), m.group(2).strip()))
        self.local_consts = {c[2] for c in repo.consts}

    def nearest(self, table, name):
        best = None
        for pos, val in table.get(name, ()):
            if pos <= self.pos and (best is None or pos > best[0]):
                best = (pos, val)
        return best[1] if best else None

    def declared_type(self, name):
        return self.nearest(self.decl, name)

    def name_kind(self, name, depth):
        t = self.declared_type(name)
        if t:
            return TYPE_KIND.get(t)
        init = self.nearest(self.init, name)
        if init and depth < 4:
            return self.kind(init, depth + 1)
        if name in self.local_consts:
            return "i"
        types = self.repo.global_types.get(name)
        if types:
            kinds = {TYPE_KIND.get(t) for t in types}
            return kinds.pop() if len(kinds) == 1 else None
        return None

    def spread_kind(self, arg):
        """`*name.toTypedArray()` / `*name` -> element kind from `List<T>`/`IntArray`, or None."""
        m = re.fullmatch(r"\*\s*([A-Za-z_]\w*)(?:\.toTypedArray\(\))?", arg.strip())
        if not m:
            return None
        t = self.declared_type(m.group(1)) or ""
        if t in ("IntArray",):
            return "i"
        if t == "LongArray":
            return "l"
        g = re.fullmatch(r"(?:List|MutableList|Array|Collection)<(\w+)>", t)
        return TYPE_KIND.get(g.group(1)) if g else None

    def kind(self, arg, depth=0):
        a = arg.strip()
        if not a or a.startswith("*"):
            return None
        if a.startswith('"') or ".joinToString(" in a or a.endswith(".toString()"):
            return "s"
        if re.search(r'\.format\(', a) and a.startswith('"'):
            return "s"
        if a.endswith(".toLong()") or re.fullmatch(r"-?\d+L", a):
            return "l"
        if re.fullmatch(r"-?(0x[0-9A-Fa-f]+|\d+)", a) or re.search(r"\.toInt(OrNull)?\(\)$", a):
            return "i"
        m = re.fullmatch(r"if\s*\(.*\)\s*(.+?)\s+else\s+(.+)", a, flags=re.S)
        if m:
            k1, k2 = self.kind(m.group(1), depth + 1), self.kind(m.group(2), depth + 1)
            return k1 if k1 == k2 else None
        m = re.fullmatch(r"(.+?)\s*\?:\s*(.+)", a, flags=re.S)
        if m:
            k2 = self.kind(m.group(2), depth + 1)
            k1 = self.kind(m.group(1).rstrip("?"), depth + 1)
            return k2 if k1 in (k2, None) else None
        if re.search(r"\.(packed|id|size|cycle|ordinal)$", a):
            return "i"
        m = re.fullmatch(r"([A-Za-z_]\w*)\[.+\]", a)
        if m:
            init = self.nearest(self.init, m.group(1)) or ""
            if re.match(r"IntArray\(|intArrayOf\(", init):
                return "i"
            t = self.declared_type(m.group(1)) or ""
            g = re.fullmatch(r"(?:List|Array)<(\w+)>|(IntArray)", t)
            if g:
                return "i" if g.group(2) else TYPE_KIND.get(g.group(1))
            return None
        m = re.fullmatch(r"(?:[A-Za-z_]\w*\??\.)*([A-Za-z_]\w*)", a)
        if m:
            return self.name_kind(m.group(1), depth)
        # Plain arithmetic over int-ish operands.
        if re.fullmatch(r"[\w.\s()+\-*/%]+", a) and '"' not in a:
            parts = [p for p in re.split(r"[\s()+\-*/%]+", a) if p]
            kinds = {self.kind(p, depth + 1) for p in parts}
            return kinds.pop() if len(kinds) == 1 else None
        return None


def load_names(cache_dir):
    names = {}
    for cand in (os.path.join(cache_dir, "..", "..", "symbols", "clientscript.sym"),
                 os.path.join(ROOT, ".data", "symbols", "clientscript.sym"),
                 os.path.expanduser("~/code/rsmod/.data/symbols/clientscript.sym")):
        if os.path.isfile(cand):
            with open(cand, encoding="utf-8", errors="replace") as fh:
                for line in fh:
                    parts = line.rstrip("\n").split("\t")
                    if len(parts) >= 2 and parts[0].isdigit():
                        names[int(parts[0])] = parts[1].split(",")[-1].rstrip("]")
            break
    return names


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache", default=DEFAULT_CACHE)
    ap.add_argument("--all", action="store_true")
    opts = ap.parse_args()

    if not os.path.isdir(opts.cache):
        print(f"cs2_args_check: cache dir {opts.cache} not found; skipping (no cache here).")
        return 0
    sys.path.insert(0, os.path.join(ROOT, "tools", "npc-anims"))
    from jagcache import Cache

    cache = Cache(opts.cache)
    names = load_names(opts.cache)
    repo = Repo()
    declared_cache = {}

    def declared(sid):
        if sid not in declared_cache:
            try:
                files = cache.group_files(12, sid)
                declared_cache[sid] = footer(bytes(next(iter(files.values())))) if files else None
            except Exception as e:  # noqa: BLE001 - report, don't crash the lint
                declared_cache[sid] = f"unreadable footer: {e}"
        return declared_cache[sid]

    errors = unverified = ok = 0
    for path, text in sorted(repo.texts.items()):
        if "runClientScript" not in text:
            continue
        types = FileTypes(repo, text)
        rel = os.path.relpath(path, ROOT).replace(os.sep, "/")
        for m in re.finditer(r"\brunClientScript\s*\(", text):
            # Skip the wrapper definitions themselves (`fun ...runClientScript(id: Int, ...)`).
            if re.search(r"\bfun\s+(?:[\w.]+\.)?$", text[max(0, m.start() - 40):m.start()]):
                continue
            open_i = m.end() - 1
            close_i = matching(text, open_i)
            if close_i < 0:
                continue
            args = split_args(text[open_i + 1:close_i])
            if not args:
                continue
            line = text.count("\n", 0, m.start()) + 1
            where = f"{rel}:{line}"
            types.pos = m.start()
            if re.fullmatch(r"[a-z]\w*", args[0]) and types.declared_type(args[0]) == "Int":
                continue  # a wrapper passing its own `id: Int` parameter through
            sid = repo.resolve_id(path, args[0])
            if sid is None:
                print(f"UNVERIFIED {where}  id `{args[0]}` not resolvable to a constant")
                unverified += 1
                continue
            if isinstance(sid, list):
                print(f"UNVERIFIED {where}  id `{args[0]}` is ambiguous {sid}")
                unverified += 1
                continue
            dec = declared(sid)
            label = f"{sid} {names.get(sid, '?')}"
            if not isinstance(dec, tuple):
                print(f"MISMATCH {where}  {label}: {dec or 'script not in cache'}")
                errors += 1
                continue
            rest = args[1:]
            dstr = f"{dec[0]}i/{dec[1]}s/{dec[2]}l"
            if len(rest) == 1 and re.search(r"\blistOf\b|\bList\(", rest[0]):
                kinds = [None]
            else:
                kinds = [types.kind(a) for a in rest]
            spreads = [i for i, a in enumerate(rest) if a.startswith("*")]
            if len(spreads) == 1 and None not in [k for i, k in enumerate(kinds) if i != spreads[0]]:
                ek = types.spread_kind(rest[spreads[0]])
                if ek is not None:
                    fixed = [k for i, k in enumerate(kinds) if i != spreads[0]]
                    fit = all(fixed.count(k) == dec["isl".index(k)] for k in "isl" if k != ek)
                    fit = fit and fixed.count(ek) <= dec["isl".index(ek)]
                    if not fit:
                        print(f"MISMATCH {where}  {label}: declared {dstr}, sent a spread of "
                              f"{ek}-kind values (+ {len(fixed)} fixed args)")
                        errors += 1
                        continue
            if None in kinds:
                unknown = [a for a, k in zip(rest, kinds) if k is None]
                print(f"UNVERIFIED {where}  {label}: declared {dstr}; can't type {unknown}")
                unverified += 1
                continue
            sent = (kinds.count("i"), kinds.count("s"), kinds.count("l"))
            sstr = f"{sent[0]}i/{sent[1]}s/{sent[2]}l"
            if sent != dec:
                print(f"MISMATCH {where}  {label}: declared {dstr}, sent {sstr}")
                errors += 1
            else:
                ok += 1
                if opts.all:
                    print(f"ok       {where}  {label}: {dstr}")
    print(f"cs2_args_check: {ok} ok, {errors} mismatched, {unverified} unverified")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
