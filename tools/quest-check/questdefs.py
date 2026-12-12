"""Find every QuestDef declared in quest Kotlin source: the one discovery shared by quest_check.py
and tools/ci/quest_dod.py, so neither silently skips a quest.

Forms recognised (the `val` may be `public`/`private`, typed `: QuestDef` or not):
  val NAME = QuestDef(name = "...", complete = ..., listRow = "...", ...)
  val NAME: QuestDef =
      QuestSpecs.load(SPEC).let { spec -> QuestDef(name = spec.name, complete = spec.complete, ...) }
For the spec form, SPEC is a `const val SPEC = "<file>"` in the same source (or a string literal)
and the values come from content/quests/specs/<file>.toml [quest] (name, complete).

A `QuestDef(` call this module cannot attribute to a declaration is returned in `unread` so callers
fail closed instead of dropping the quest.
"""
import os
import re
import tomllib

QUAL = r"(?:[a-z_][A-Za-z0-9_]*\.)*"  # an optional package qualifier: org.rsmod...QuestDef
DECL = re.compile(
    r"\bval\s+([A-Z][A-Z0-9_]*)\s*(?::\s*" + QUAL + r"QuestDef\s*)?=\s*"
    r"(?:QuestSpecs\.load\(\s*([A-Za-z_][A-Za-z0-9_]*|\"[^\"]+\")\s*\)\.let\s*\{\s*(\w+)\s*->\s*)?"
    + QUAL + r"QuestDef\s*\("
)
# Every call, qualified or spaced (`QuestDef (`), except the class's own declaration.
CALL = re.compile(r"(?<!class )(?<![A-Za-z0-9_])QuestDef\s*\(")
SPEC_CONST = r'const\s+val\s+{}\s*=\s*"([^"]+)"'


def call_body(text, open_paren):
    """Text between the '(' at `open_paren` and its matching ')' (strings with parens are rare
    in QuestDef bodies; quotes are honoured)."""
    depth, quote = 0, False
    for j in range(open_paren, len(text)):
        c = text[j]
        if c == '"' and text[j - 1] != "\\":
            quote = not quote
        if quote:
            continue
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return text[open_paren + 1 : j]
    return text[open_paren + 1 :]


def arg(body, key):
    """The raw `key = value` argument text at depth 0 of a call body, or None."""
    depth, quote, cur, out = 0, False, "", []
    for c in body:
        if c == '"':
            quote = not quote
        if not quote:
            if c in "([{":
                depth += 1
            elif c in ")]}":
                depth -= 1
            elif c == "," and depth == 0:
                out.append(cur)
                cur = ""
                continue
        cur += c
    out.append(cur)
    for a in out:
        m = re.match(r"\s*" + re.escape(key) + r"\s*=\s*(.*?)\s*$", a, re.S)
        if m:
            return m.group(1)
    return None


def load_spec(specs_dir, name):
    with open(os.path.join(specs_dir, name + ".toml"), "rb") as f:
        return tomllib.load(f).get("quest", {})


def quest_defs(text, specs_dir):
    """(defs, unread). defs: dicts const, name, complete (raw text, or an int for a spec), list_row
    (or None), body. unread: offsets of QuestDef( calls no declaration accounts for."""
    defs, claimed = [], set()
    for m in DECL.finditer(text):
        open_paren = m.end() - 1
        claimed.add(open_paren)
        body = call_body(text, open_paren)
        spec_ref, spec_var = m.group(2), m.group(3)
        spec = {}
        if spec_ref:
            if spec_ref.startswith('"'):
                spec_name = spec_ref.strip('"')
            else:
                c = re.search(SPEC_CONST.format(re.escape(spec_ref)), text)
                if not c:
                    raise ValueError(f"{m.group(1)}: spec constant {spec_ref} not found")
                spec_name = c.group(1)
            spec = load_spec(specs_dir, spec_name)

        def value(key, spec_key, literal_only=False):
            raw = arg(body, key)
            if raw is None:
                return None
            if spec_var and raw == f"{spec_var}.{spec_key}":
                if spec_key not in spec:
                    raise ValueError(f"{m.group(1)}: spec has no [quest] {spec_key}")
                return spec[spec_key]
            if raw.startswith('"') and raw.endswith('"') and '"' not in raw[1:-1] and "$" not in raw:
                return raw[1:-1]
            if literal_only:
                raise ValueError(f"{m.group(1)}: {key} is not a string literal or a spec value: {raw[:60]!r}")
            return raw

        name = value("name", "name", literal_only=True)
        if not isinstance(name, str) or not name:
            raise ValueError(f"{m.group(1)}: no name")
        row = value("listRow", "list_row", literal_only=True)
        defs.append({"const": m.group(1), "name": name, "complete": value("complete", "complete"),
                     "list_row": row if isinstance(row, str) else None, "body": body})
    unread = [c.end() - 1 for c in CALL.finditer(text) if c.end() - 1 not in claimed]
    return defs, unread
