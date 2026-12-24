#!/usr/bin/env python3
"""Tools-only releases (#1531, 12-24): the one reader of tools/ci/tools_only_paths.tsv and tools/ci/standard_set.txt.

A release whose every changed path is `tools` here ships on the short route (mode=affected) with the standard test
set, instead of the long run. affected_tests.py and short_release.py ask classify(); nothing else parses the files.

    classify(paths) -> (mode, reasons)   mode "tools" or "full"; reasons [(path, why)], one per path that made it full
    list_blob()     -> the list file's git blob id (what the TOOLS-ONLY lines name)
    standard_set()  -> (modules, patterns), in file order

It FAILS CLOSED: a path is tools-only only when it is under tools/ or .github/, matches a `tools` row and matches no
`full` row. Anything else, an empty diff and an unreadable or malformed list are full.

    python3 -I tools/ci/tools_only.py <path>...   prints the mode and the reasons; exit 0 tools, 1 full
"""
import hashlib
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
LIST = os.path.join(HERE, "tools_only_paths.tsv")
STANDARD = os.path.join(HERE, "standard_set.txt")
PREFIXES = ("tools/", ".github/")
CLASSES = ("tools", "full")
GLOB = set("*?[]{}")


class ListError(ValueError):
    pass


def _lf(data):
    """A Windows checkout (core.autocrlf) writes CRLF; git stores LF. Read both as LF; a lone CR stays and is refused."""
    return data.replace(b"\r\n", b"\n")


def read_rows(path=LIST):
    """[(class, path, reason)], every row checked; ListError on anything malformed."""
    try:
        text = _lf(open(path, "rb").read()).decode("utf-8")
    except (OSError, UnicodeDecodeError) as e:
        raise ListError(f"{os.path.basename(path)} unreadable: {e}") from e
    rows, seen = [], set()
    for n, line in enumerate(text.split("\n"), 1):
        if "\r" in line:
            raise ListError(f"line {n}: a lone carriage return")
        if not line.strip() or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) != 3 or not all(p.strip() == p and p for p in parts):
            raise ListError(f"line {n}: not <class>TAB<path>TAB<reason>")
        cls, p, _ = parts
        if cls not in CLASSES:
            raise ListError(f"line {n}: class {cls!r} is not tools or full")
        if GLOB & set(p) or p.startswith("/") or ".." in p.split("/") or "//" in p or "\\" in p:
            raise ListError(f"line {n}: {p!r} is not a plain repo path")
        if not p.startswith(PREFIXES):
            raise ListError(f"line {n}: {p} is outside tools/ and .github/")
        if p in seen:
            raise ListError(f"line {n}: {p} is listed twice")
        seen.add(p)
        rows.append((cls, p, parts[2]))
    if not any(c == "tools" for c, _, _ in rows):
        raise ListError("no tools row")
    return rows


def _hits(rows, path, cls):
    return [(p, why) for c, p, why in rows if c == cls and (path == p or (p.endswith("/") and path.startswith(p)))]


def classify(paths, list_path=LIST):
    """(mode, reasons) for the changed [paths] (git diff --no-renames: a rename comes as both names)."""
    paths = list(paths)
    if not paths:
        return "full", [("", "no changed path")]
    try:
        rows = read_rows(list_path)
    except ListError as e:
        return "full", [("", f"the tools-only list: {e}")]
    reasons = []
    for path in paths:
        if not isinstance(path, str) or not path.startswith(PREFIXES):
            reasons.append((path, "outside tools/ and .github/"))
            continue
        full = _hits(rows, path, "full")
        if full:
            reasons.append((path, "full row: " + full[0][1]))
        elif not _hits(rows, path, "tools"):
            reasons.append((path, "no tools row names it (a new or unreviewed file)"))
    return ("full" if reasons else "tools"), reasons


def list_blob(path=LIST):
    """The git blob id of the list file's bytes (git hash-object), with no git."""
    data = _lf(open(path, "rb").read())
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()


def standard_set(path=STANDARD):
    """(modules, patterns) of the standard set, in file order; ListError on anything malformed."""
    try:
        text = _lf(open(path, "rb").read()).decode("utf-8")
    except (OSError, UnicodeDecodeError) as e:
        raise ListError(f"{os.path.basename(path)} unreadable: {e}") from e
    modules, patterns = [], []
    for n, line in enumerate(text.split("\n"), 1):
        if not line.strip() or line.startswith("#"):
            continue
        kind, _, value = line.partition("\t")
        if kind == "module" and value.startswith(":") and value.endswith(":integration") and " " not in value:
            out = modules
        elif kind == "pattern" and value and not any(c in value for c in " ,\t\r|"):
            out = patterns
        else:
            raise ListError(f"standard set line {n}: not module<TAB>:a:b:integration or pattern<TAB><pattern>")
        if value in out:
            raise ListError(f"standard set line {n}: {value} twice")
        out.append(value)
    if not modules or not patterns:
        raise ListError("the standard set needs at least one module and one pattern")
    return modules, patterns


def main(argv):
    mode, reasons = classify(argv)
    print(f"TOOLS-ONLY mode={mode} paths={len(argv)} list={list_blob()[:12]}")
    for p, why in reasons:
        print(f"  {p}: {why}")
    return 0 if mode == "tools" else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
