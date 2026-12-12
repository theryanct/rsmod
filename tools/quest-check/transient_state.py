#!/usr/bin/env python3
"""Flags per-player in-memory state in quest / minigame scripts that isn't explained.

Quest progress kept only in a script's memory (Children of the Sun's `tails` map) is lost on a
relog (a new slot means a new `player.uid`, a new `Player` object) and on every server restart,
and the quest gets stuck. This check finds object-level (class / object / companion / file-level)
collections the code indexes by a player (`player`, `player.uid`, `username`, `slotId`) or
declares with a `Player` key, plus member `Npc` / `Player` handles (`lateinit var x: Npc`,
`var x: Npc? = null`), and requires each to say why it is safe, on its line or in the comment
block right above it:

    // transient: <why losing it on logout / restart can't block the quest>
    // persisted via <the Perm varp/varbit/inv that holds the real progress>

Known cases owned by other workers sit in transient_state_allow.tsv (path, name, owner, reason);
that file only shrinks. Exit 1 on any unexplained, unlisted case.

Usage: transient_state.py [--table] [root]
  --table   print every case found (owner, status) instead of only the violations.
"""
import os
import re
import sys

ARGS = [a for a in sys.argv[1:] if not a.startswith("--")]
TABLE = "--table" in sys.argv
ROOT = os.path.abspath(ARGS[0] if ARGS else os.path.join(os.path.dirname(__file__), "..", ".."))
TOOLS = os.path.join(ROOT, "tools", "quest-check")
QUESTS = os.path.join(ROOT, "content", "quests", "src", "main", "kotlin", "org", "rsmod", "content", "quests")
MINIGAMES = os.path.join(ROOT, "content", "minigames")

COLLECTION = (
    r"(?:mutableMapOf|mutableSetOf|mutableListOf|hashMapOf|hashSetOf|linkedMapOf|"
    r"HashMap|HashSet|LinkedHashMap|LinkedHashSet|ConcurrentHashMap|WeakHashMap|IdentityHashMap|ArrayList)"
)
DECL = re.compile(
    r"^\s*(?:@\w+\s+)*(?:(?:private|internal|public|protected|override|open)\s+)*"
    r"(?:val|var)\s+(\w+)\s*(?::\s*([^=]+?))?\s*=\s*(" + COLLECTION + r")\s*(<[^(]*>)?\s*\("
)
HANDLE = re.compile(
    r"^\s*(?:(?:private|internal|public|protected)\s+)*(?:lateinit\s+var\s+(\w+)\s*:\s*(Npc|Player)\b"
    r"|var\s+(\w+)\s*:\s*(Npc|Player)\?\s*=\s*null)"
)
PLAYER_WORDS = ["player", "uid", "uuid", "username", "displayName", "accountHash", "userId", "slotId", "hero", "PlayerUid"]
# A local holding a player key (`val key = player.uid.packed`) counts as one in that file.
KEY_LOCAL = re.compile(r"\b(?:val|var)\s+(\w+)\s*=\s*[\w.()]*\b(?:uid|uuid|username|displayName|accountHash|userId|slotId)\b")
NOTE = re.compile(r"//\s*(?:transient:|persisted via\b)")


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


_SPECIAL = re.compile(r"[/\"']")


def strip_code(text):
    """Blanks strings and comments (keeping newlines and length) so braces/keywords are code."""
    out, i, n = [], 0, len(text)
    while i < n:
        # Copy the plain run up to the next / " ' in one slice (no branch below can fire inside it);
        # the per-character loop cost ~12 s a run over the quest sources.
        m = _SPECIAL.search(text, i)
        j = m.start() if m else n
        if j > i:
            out.append(text[i:j])
            i = j
            continue
        c = text[i]
        if text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            out.append(" " * (j - i))
            i = j
        elif text.startswith("/*", i):
            j = text.find("*/", i + 2)
            j = n if j < 0 else j + 2
            out.append(re.sub(r"[^\n]", " ", text[i:j]))
            i = j
        elif text.startswith('"""', i):
            j = text.find('"""', i + 3)
            j = n if j < 0 else j + 3
            out.append(re.sub(r"[^\n]", " ", text[i:j]))
            i = j
        elif c == '"' or c == "'":
            j = i + 1
            while j < n and text[j] != c and text[j] != "\n":
                j += 2 if text[j] == "\\" else 1
            j = min(j + 1, n)
            out.append(" " * (j - i))
            i = j
        else:
            out.append(c)
            i += 1
    return "".join(out)


TYPE_KW = re.compile(r"\b(?:class|object|interface)\b")
FUN_KW = re.compile(r"\b(?:fun|init|get|set)\b|[=(,]\s*$|->")


def member_lines(code):
    """Line numbers (1-based) whose enclosing block is a type body or the file itself."""
    stack, members, header_start, line = [], set(), 0, 1
    if True:
        members.add(1)
    for i, c in enumerate(code):
        if c == "{":
            header = code[header_start:i]
            t = [m.end() for m in TYPE_KW.finditer(header)]
            f = [m.end() for m in re.finditer(r"\b(?:fun|init)\b|\bby\s+lazy\b|=\s*$", header)]
            last_type = t[-1] if t else -1
            last_fun = f[-1] if f else -1
            # A lambda/control block ({ after `)`, `->`, an operator or an identifier call) is code
            # unless the header's last keyword is a type declaration.
            stack.append("type" if last_type > last_fun else "code")
            header_start = i + 1
        elif c == "}":
            if stack:
                stack.pop()
            header_start = i + 1
        elif c == "\n":
            line += 1
            if not stack or stack[-1] == "type":
                members.add(line)
            # Statements on their own lines reset the header (a class header can't span a member).
            prev = code[header_start:i].strip()
            if prev and not re.search(r"[(,:=.]\s*$|\b(?:class|object|interface)\b[^{]*$", prev):
                header_start = i + 1
    return members


def note_for(lines, idx):
    """The `// transient:` / `// persisted via` note on line idx (0-based) or the comments above."""
    if NOTE.search(lines[idx]):
        return True
    j = idx - 1
    while j >= 0:
        s = lines[j].strip()
        if not (s.startswith("//") or s.startswith("*") or s.startswith("/*") or s.startswith("@")):
            break
        if NOTE.search(lines[j]) or re.search(r"\*\s*(?:transient:|persisted via\b)", lines[j]):
            return True
        j -= 1
    return False


def per_player(name, decl_type, code):
    if decl_type and re.search(r"<\s*(?:Player|PlayerUid)\b", decl_type):
        return True
    n = re.escape(name)
    words = PLAYER_WORDS + sorted(set(KEY_LOCAL.findall(code)))
    PLAYER_KEY = r"\b(?:" + "|".join(map(re.escape, words)) + r")\b"
    pats = [
        r"\b" + n + r"\s*\[[^\]\n]*" + PLAYER_KEY,
        r"\b" + n + r"\s*\.\s*(?:get|remove|add|put|set|contains|containsKey|getOrPut|getOrDefault|"
        r"getOrElse|compute\w*|merge)\s*\([^)\n]*" + PLAYER_KEY,
        PLAYER_KEY + r"[\w.]*\s+!?in\s+" + n + r"\b",
        r"\b" + n + r"\s*[-+]=\s*[\w.]*" + PLAYER_KEY,
    ]
    return any(re.search(p, code) for p in pats)


def quest_owner(pkg_dir, owners):
    for f in sorted(os.listdir(pkg_dir)):
        if f.endswith(".kt"):
            m = re.search(r"QuestDef\(\s*name\s*=\s*\"([^\"]+)\"", read(os.path.join(pkg_dir, f)))
            if m:
                return owners.get(m.group(1).lower(), "world")
    return "world"


def load_tsv(path):
    if not os.path.isfile(path):
        return []
    rows = []
    for raw in read(path).splitlines():
        if raw.strip() and not raw.startswith("#"):
            rows.append(raw.split("\t"))
    return rows


def sources(owners):
    """(file path, owner) for every quest and minigame script."""
    for pkg in sorted(os.listdir(QUESTS)):
        pdir = os.path.join(QUESTS, pkg)
        if not os.path.isdir(pdir):
            continue
        owner = quest_owner(pdir, owners)
        for dirpath, _, files in os.walk(pdir):
            for f in sorted(files):
                if f.endswith(".kt"):
                    yield os.path.join(dirpath, f), owner
    if os.path.isdir(MINIGAMES):
        for game in sorted(os.listdir(MINIGAMES)):
            gdir = os.path.join(MINIGAMES, game, "src", "main")
            title = "(minigame) " + game.replace("-", " ").title()
            owner = owners.get(title.lower(), "world")
            for dirpath, _, files in os.walk(gdir):
                for f in sorted(files):
                    if f.endswith(".kt"):
                        yield os.path.join(dirpath, f), owner


MUTATE = r"\s*(?:[-+]?=(?!=)|\.\s*(?:add|remove|put|set|clear|getOrPut|compute\w*|merge|addAll|removeAll)\s*\()"
COND = re.compile(r"\b(?:if|when|while|require|check|takeIf|filter|any|all|none)\b|&&|\|\||->|\breturn\b")


GUARD_SPAN = 6


def gates_progress(name, code):
    """Trust pyramid #2 (2026-12-10): a transient per-player collection that a condition guarding a
    setQuestState READS, and that a logout does not clear: it survives the runner's relog check but a
    server restart wipes it, so the quest can stick with no test noticing (the transient escape)."""
    if "setQuestState(" not in code:
        return 0
    n = re.escape(name)
    # Keyed by player.uid / slotId: a relog gives a new key, so the runner's relog after every step
    # already proves the quest recovers. Only a key that survives a relog (username, display name, the
    # Player's name) escapes that check.
    key = r"\b(?:username|displayName|player\.name)\b"
    if not (re.search(r"\b" + n + r"\b[^\n]{0,80}" + key, code) or re.search(key + r"[^\n]{0,80}\b" + n + r"\b", code)):
        return 0
    # Cleared on logout (onPlayerLogout { name.remove(..) }): the runner's relog after every step
    # proves the quest recovers. Only state that SURVIVES a relog but dies on a restart escapes it.
    for m in re.finditer(r"onPlayerLogout\s*\{", code):
        if re.search(r"\b" + n + r"\b", code[m.end():m.end() + 600].split("\n    on")[0]):
            return 0
    hits = 0
    clines = code.split("\n")
    for i, line in enumerate(clines):
        # Only a condition that guards a state change (same line or the next GUARD_SPAN lines).
        if "setQuestState(" not in "\n".join(clines[i:i + GUARD_SPAN + 1]):
            continue
        if not re.search(r"\b" + n + r"\b", line) or not COND.search(line):
            continue
        if re.search(r"\b" + n + MUTATE, line) and not re.search(r"\b" + n + r"\b(?!" + MUTATE + ")", line):
            continue
        if re.search(r"\b(?:val|var)\s+" + n + r"\b", line):
            continue
        hits += 1
    return hits


def main():
    owners = {r[0].strip().lower(): r[1].strip() for r in load_tsv(os.path.join(TOOLS, "quest_owners.tsv")) if len(r) >= 2}
    allow = {(r[0].strip(), r[1].strip()): r for r in load_tsv(os.path.join(TOOLS, "transient_state_allow.tsv")) if len(r) >= 2}
    gallow = {(r[0].strip(), r[1].strip()): r for r in load_tsv(os.path.join(TOOLS, "transient_gating_allow.tsv")) if len(r) >= 2}
    used, found, bad, gating, gused = set(), [], [], [], set()
    for path, owner in sources(owners):
        text = read(path)
        code = strip_code(text)
        lines, clines = text.split("\n"), code.split("\n")
        members = member_lines(code)
        rel = os.path.relpath(path, os.path.join(ROOT, "content")).replace(os.sep, "/")
        for idx, cl in enumerate(clines):
            if idx + 1 not in members:
                continue
            m = DECL.match(cl)
            h = None if m else HANDLE.match(cl)
            if m:
                name, decl_type = m.group(1), (m.group(2) or "") + (m.group(4) or "")
                if not per_player(name, decl_type, code):
                    continue
            elif h:
                name = h.group(1) or h.group(3)
            else:
                continue
            key = (rel, name)
            if note_for(lines, idx):
                status = "noted"
            elif key in allow:
                status = "allowlisted"
                used.add(key)
            else:
                status = "UNEXPLAINED"
                bad.append((rel, idx + 1, name, owner))
            found.append((rel, idx + 1, name, owner, status))
            persisted = re.search(r"persisted via", "\n".join(lines[max(0, idx - 6):idx + 1]))
            if status != "UNEXPLAINED" and not persisted and gates_progress(name, code):
                if key in gallow:
                    gused.add(key)
                else:
                    gating.append((rel, idx + 1, name, owner))
    if TABLE:
        for rel, line, name, owner, status in found:
            print(f"{owner}\t{status}\t{rel}:{line}\t{name}")
    for key in sorted(set(allow) - used):
        print(f"transient_state: stale allowlist row (fixed or noted? remove it): {key[0]}\t{key[1]}")
    for rel, line, name, owner in bad:
        print(
            f"transient_state: {rel}:{line} `{name}` ({owner}) is per-player in-memory state: add "
            "`// transient: <why safe>` or `// persisted via <var>` (a relog / restart loses it)"
        )
    for key in sorted(set(gallow) - gused):
        print(f"transient_state: stale gating allowlist row (fixed? remove it): {key[0]}\t{key[1]}")
    for rel, line, name, owner in gating:
        print(
            f"transient_state: GATES-PROGRESS {rel}:{line} `{name}` ({owner}) is transient but a quest condition "
            "reads it: keep the progress in a saved varp/varbit (relog / restart wipes it), or list it in "
            "transient_gating_allow.tsv with the Wiki line that says OSRS keeps no state"
        )
    print(f"transient_state: {len(found)} per-player cases, {len(bad)} unexplained, {len(gating)} gate progress")
    return 1 if bad or gating else 0


if __name__ == "__main__":
    sys.exit(main())
