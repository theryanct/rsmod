#!/usr/bin/env python3
"""Flag type-KEYED maps/sets built eagerly at class/object init (tools/ci/prescan.sh gate).

Hashed cache types (HashedObjType, HashedNpcType, ...) compare and hash by (startHash, internalId).
During References init a `find("name")` has no hash and no id yet, so every such key is equal:
`mapOf(find("a") to x, find("b") to y)` collapses to ONE entry, and any type-keyed hash map built
before resolution looks in the wrong bucket afterwards (Plank Make, 2026-12-08). Values may be
types; keys and set elements may not, unless the map is built lazily (`by lazy`, a getter, or in
a function) from eager lists of pairs.

Flags an eager `val` (object/class/companion/top level, not `by lazy`, not inside a function) whose
initializer builds a map/set with a type key:
  - `find(...) to ...` or `<Refs>.<name> to ...` inside mapOf/hashMapOf/mutableMapOf/linkedMapOf/
    associate/toMap
  - setOf/hashSetOf/mutableSetOf/linkedSetOf of find(...) or <Refs>.<name>
  - `.toSet()` / `.toHashSet()` / `.associateWith` / `.associateBy` / `.groupBy` on a list of
    find(...) calls

Usage: hashed_keys.py FILE.kt...   |   hashed_keys.py --all   (every main source under content/ api/)
Exit 1 on hits. A line may opt out with a trailing `// hashed-keys: ok (<why>)`.
"""
import os
import re
import sys

MAP_BUILDERS = r"(?:mapOf|hashMapOf|mutableMapOf|linkedMapOf|sortedMapOf|associate|toMap|buildMap)"
SET_BUILDERS = r"(?:setOf|hashSetOf|mutableSetOf|linkedSetOf|sortedSetOf|buildSet)"
# A references holder: FooObjs.bar, objs.coins, stats.attack, ... (types, not strings or ints).
REF = (
    r"(?:\b[A-Z]\w*(?:Objs|Npcs|Locs|Seqs|Spots|Spotanims|Synths|Varps|VarBits|Varbits|Invs|Stats|Params|"
    r"Components|Interfaces|Enums|Categories|Projectiles|Walltypes|Areas|Controllers|Headbars|Hitmarks|Jingles|"
    r"Midis|Queues|Timers|Types|Refs)\.[a-z_]\w*"
    r"|\b(?:objs|npcs|locs|seqs|spotanims|synths|varps|varbits|invs|stats|params|components|interfaces|enums|"
    r"categories|projanims|areas|queues|timers|jingles|midis)\.[a-z_]\w*)"
)
FIND = r"\bfind\((?:[^()]|\([^()]*\))*\)"
KEY_TO = re.compile(r"(?:" + FIND + r"|" + REF + r")\s+to\b")
SET_OF_TYPES = re.compile(SET_BUILDERS + r"\s*(?:<[^>]*>)?\s*\(\s*(?:" + FIND + r"|" + REF + r")")
COLLECTION_OPS = re.compile(r"\.(?:toSet|toHashSet|toMutableSet|associateWith|associateBy|groupBy|distinct|toMap)\b")
# A references list turned into a hashed collection: FooObjs.logs.toSet(), RefObjs.parts.distinct().
REF_RECEIVER_OP = re.compile(REF + r"\s*\.(?:toSet|toHashSet|toMutableSet|associateWith|associateBy|groupBy|distinct)\b")
MAPS = re.compile(r"\b" + MAP_BUILDERS + r"\b")
OPT_OUT = "hashed-keys: ok"

DECL = re.compile(r"^\s*(?:(?:private|internal|public|protected|override|open|const|lateinit)\s+)*val\s+[`\w]+")
CLASS_HEAD = re.compile(r"\b(?:object|class|interface|companion\s+object|enum\s+class)\b[^=]*\{\s*$")
FUN_HEAD = re.compile(r"\bfun\b|\bget\(\)|\bset\(|\binit\b")


def strip_strings_comments(line):
    line = re.sub(r"//.*$", "", line)
    return line


def scan(path):
    try:
        lines = open(path, encoding="utf-8").read().splitlines()
    except OSError:
        return []
    hits = []
    # Block stack: 'class' (eager body), 'init' (eager), 'lazy' / 'fun' / 'other' (deferred or local).
    stack = []
    i = 0
    n = len(lines)
    while i < n:
        raw = lines[i]
        line = strip_strings_comments(raw)
        eager_scope = all(k in ("class", "init") for k in stack)
        m = DECL.match(line) if eager_scope else None
        if m and not re.search(r"\bby\s+lazy\b", line) and "=" in line[m.end():] and not re.search(r"\bget\(\)", line):
            # Collect the initializer: until brackets balance and the next line is not a continuation.
            start = i
            text = [line]
            depth = line.count("(") + line.count("{") + line.count("[") - line.count(")") - line.count("}") - line.count("]")
            j = i
            while j + 1 < n:
                nxt = strip_strings_comments(lines[j + 1])
                cont = nxt.strip().startswith((".", "?.", "+", ")", "}", "]", "?:", "&&", "||"))
                if depth <= 0 and not cont and not text[-1].rstrip().endswith(("=", "(", ",", "{", "+", "->", "to")):
                    break
                j += 1
                text.append(nxt)
                depth += nxt.count("(") + nxt.count("{") + nxt.count("[") - nxt.count(")") - nxt.count("}") - nxt.count("]")
            init = "\n".join(text)
            init = init[init.index("=", m.end()):]
            opted = any(OPT_OUT in lines[k] for k in range(start, j + 1))
            # A declared key/element type that is not a cache type (String, Int, an enum...) is fine.
            declared = re.search(r":\s*(?:Mutable)?(Map|Set|HashMap|HashSet|List)<\s*([\w.]+)", line)
            if declared and declared.group(1) == "List":
                opted = True  # The value kept is a list (pairs or items): no hashing survives init.
            elif declared and not declared.group(2).endswith("Type"):
                opted = True
            reason = None
            if MAPS.search(init) and KEY_TO.search(init):
                reason = "type-keyed map built eagerly"
            elif SET_OF_TYPES.search(init):
                reason = "set of types built eagerly"
            elif REF_RECEIVER_OP.search(init):
                reason = "references list turned into a hashed collection eagerly"
            elif COLLECTION_OPS.search(init) and re.search(FIND, init):
                op = COLLECTION_OPS.search(init)
                # Only when the receiver (text before the op) holds the find() calls.
                if re.search(FIND, init[: op.start()]):
                    reason = "set/map keyed by find() types built eagerly"
            if reason and not opted:
                hits.append(f"{path}:{start + 1}: {reason}: {lines[start].strip()[:110]}")
            # Track braces opened by this declaration as 'other' (lambdas inside an eager init are
            # still eager, but nested declarations there are not class members).
            for t in text:
                for ch in t:
                    if ch == "{":
                        stack.append("other")
                    elif ch == "}" and stack:
                        stack.pop()
            i = j + 1
            continue
        # Block bookkeeping for ordinary lines.
        opens = line.count("{")
        closes = line.count("}")
        if opens:
            if re.search(r"\blazy\s*(?:\([^)]*\))?\s*\{", line):
                kind = "lazy"
            elif re.search(r"^\s*init\s*\{", line):
                kind = "init"
            elif CLASS_HEAD.search(line) and not FUN_HEAD.search(line.split("{")[0].replace("init", "")):
                kind = "class"
            elif FUN_HEAD.search(line):
                kind = "fun"
            else:
                kind = "other"
        # Apply closes before opens when the line starts with a close (`} else {`).
        stripped = line.strip()
        if stripped.startswith("}"):
            lead = len(stripped) - len(stripped.lstrip("}"))
            for _ in range(min(lead, closes)):
                if stack:
                    stack.pop()
            closes -= min(lead, closes)
        for _ in range(opens):
            stack.append(kind)
        for _ in range(closes):
            if stack:
                stack.pop()
        i += 1
    return hits


def main(argv):
    if argv and argv[0] == "--all":
        files = []
        for root in ("content", "api"):
            for dirpath, _, names in os.walk(root):
                if os.sep + "src" + os.sep + "main" + os.sep not in dirpath + os.sep and "/src/main/" not in dirpath.replace("\\", "/") + "/":
                    continue
                files += [os.path.join(dirpath, f) for f in names if f.endswith(".kt")]
    else:
        files = [f for f in argv if f.endswith(".kt") and "/src/main/" in f.replace("\\", "/")]
    hits = []
    for f in sorted(files):
        hits += scan(f)
    for h in hits:
        print("HASHED-KEY " + h)
    return 1 if hits else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
