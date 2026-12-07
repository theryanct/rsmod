"""Pre-push check for uncompiled branches: flag Kotlin identifiers that nothing resolves.

Usage:
  python -I tools/lint/import_scan.py [--base origin/main] [file.kt ...]

With no files, scans the .kt files changed on this branch since --base (default origin/main)
plus uncommitted changes. For each file, a capitalized identifier is "unresolved" when it is not:
  - imported (simple name or `as` alias),
  - declared in the same package directory (class/object/interface/typealias, enum entries),
  - a Kotlin/JDK builtin from the list below.
Strings and comments are ignored. Exit code 1 when anything is flagged.

"Same package" covers every source set of the module (main, test, integration, ...), so a test
using a main-source-set class of its own package is not flagged. Words inside `backtick` names
(test names) are ignored. Enum entries are read by bracket depth, so entries with multi-line
constructor args, kdoc or bodies all count.

Extension calls: `recv.name(` where `name` is a top-level `fun Player.name` / `fun Npc.name` /
`fun PathingEntity.name` in api/ or engine/ is flagged unless the file imports it (or its package
by `.*`), is in that package, or declares `name` itself (Vet'ion bounced on `p.queueHit(` with no
import). Not flagged: calls on an `access` / `scope` variable (ProtectedAccess, StandardNpcAccess
members), names a scope class (*Access.kt / *Scope.kt) declares as a member extension when the file
uses that scope (tests always run in GameTestScope), and names also declared as any other function
(too ambiguous to judge by text).

It is a heuristic, not a compiler: nested types reached through their outer class can show up as
false positives; a clean run doesn't prove the code compiles. It does catch the common bounce: a
new file missing an import every sibling file has (e.g. ScriptContext).
"""
import argparse
import os
import re
import subprocess
import sys

BUILTIN = set(
    """Int Long Boolean String Unit Any Nothing Double Float Short Byte Char List MutableList Map
    MutableMap Set MutableSet HashMap HashSet LinkedHashMap LinkedHashSet ArrayList ArrayDeque Pair
    Triple Array IntArray LongArray ByteArray BooleanArray IntRange LongRange CharRange Sequence
    Iterable Iterator Collection MutableCollection Comparator Comparable CharSequence Number Enum
    Exception RuntimeException IllegalArgumentException IllegalStateException
    NoSuchElementException IndexOutOfBoundsException UnsupportedOperationException
    NotImplementedError Error Throwable Override Suppress OptIn Deprecated Volatile JvmStatic
    JvmField JvmOverloads Synchronized Regex StringBuilder Lazy Result Math
    System Thread Runnable Companion T R K V E""".split()
)
# Kotlin default imports (kotlin.*, .annotation, .collections, .comparisons, .io, .ranges,
# .sequences, .text) and java.lang.* names that turn up in this codebase.
BUILTIN |= set(
    """RegexOption MatchResult LazyThreadSafetyMode Throws Annotation Target Retention
    AnnotationTarget AnnotationRetention Repeatable MustBeDocumented ReplaceWith DeprecationLevel
    PublishedApi DslMarker Experimental RequiresOptIn SinceKotlin UnsafeVariance Function
    Function0 Function1 Function2 KotlinVersion UninitializedPropertyAccessException
    ArithmeticException ClassCastException NumberFormatException ConcurrentModificationException
    AbstractList AbstractMap AbstractSet AbstractCollection MutableIterator ListIterator
    Grouping IndexedValue Map.Entry Integer Character Object Class ClassLoader Process
    StackTraceElement InterruptedException CloneNotSupportedException AutoCloseable Appendable
    Cloneable Readable ThreadLocal Void StringBuffer Runtime SecurityException Deprecated
    StringBuilder Charsets StackWalker StrictMath ProcessBuilder ProcessHandle Record Iterable
    Enum Module ModuleLayer Package InheritableThreadLocal ThreadGroup NullPointerException
    ArrayIndexOutOfBoundsException StringIndexOutOfBoundsException NegativeArraySizeException
    ClassNotFoundException ReflectiveOperationException IllegalMonitorStateException
    OutOfMemoryError StackOverflowError AssertionError LinkageError NoClassDefFoundError
    FunctionalInterface SafeVarargs KotlinNullPointerException TypeCastException""".split()
)

STRING = re.compile(r'"""(?:.|\n)*?"""|"(?:[^"\\\n]|\\.)*"')
DECLARED = re.compile(r"\b(?:class|object|interface|typealias)\s+(\w+)")
BACKTICK = re.compile(r"`[^`\n]*`")
PACKAGE = re.compile(r"^package ([\w.]+)", re.M)
ENUM_START = re.compile(r"\benum\s+class\s+\w+[^{]*\{")
WORD = re.compile(r"\w+")
ANNOTATION = re.compile(r"@[\w.]+")


def strip_comments(src):
    body = STRING.sub('""', src)
    body = re.sub(r"/\*.*?\*/", "", body, flags=re.S)
    return re.sub(r"//.*", "", body)


def strip(src):
    body = BACKTICK.sub("``", strip_comments(src))
    return re.sub(r"^(?:import|package) .*$", "", body, flags=re.M)


def enum_entries(text):
    """Entry names of every enum class: identifiers that start an entry at bracket depth 0 of the
    enum body (after its `{` or a depth-0 `,`), up to the depth-0 `;` or the body's closing `}`."""
    body = strip_comments(text)
    names = set()
    for m in ENUM_START.finditer(body):
        i, depth, expect = m.end(), 0, True
        while i < len(body):
            c = body[i]
            if c in "([{":
                depth += 1
            elif c in ")]}":
                if depth == 0:
                    break
                depth -= 1
            elif depth == 0 and c == ";":
                break
            elif depth == 0 and c == ",":
                expect = True
            elif depth == 0 and c == "@":
                # An annotation on an entry: skip its name; the entry name still follows.
                i += len(ANNOTATION.match(body, i).group(0))
                continue
            elif depth == 0 and expect and (c.isalpha() or c == "_"):
                word = WORD.match(body, i).group(0)
                if word[0].isupper():
                    names.add(word)
                expect = False
                i += len(word)
                continue
            i += 1
    return names


def module_package_dirs(path):
    """The file's package directory in every source set of its module (src/<set>/kotlin/<pkg>)."""
    here = os.path.dirname(os.path.abspath(path))
    pkg = PACKAGE.search(open(path, encoding="utf-8").read())
    parts = here.replace(os.sep, "/").split("/src/")
    if not pkg or len(parts) < 2:
        return [here]
    root = "/src/".join(parts[:-1]) + "/src"
    rel = pkg.group(1).replace(".", "/")
    dirs = [here]
    for source_set in os.listdir(root):
        for lang in ("kotlin", "java"):
            d = os.path.abspath(os.path.join(root, source_set, lang, rel))
            if os.path.isdir(d) and d != here:
                dirs.append(d)
    return dirs


_DIR_NAMES = {}


def dir_names(pkgdir):
    """Declared names + enum entries of one package directory (memoised: a scan of many files in
    one package reads each directory once)."""
    if pkgdir not in _DIR_NAMES:
        names = set()
        for name in os.listdir(pkgdir):
            if not name.endswith(".kt"):
                continue
            text = open(os.path.join(pkgdir, name), encoding="utf-8").read()
            names |= set(DECLARED.findall(strip_comments(text)))
            names |= enum_entries(text)
        _DIR_NAMES[pkgdir] = names
    return _DIR_NAMES[pkgdir]


def package_names(pkgdirs):
    names = set()
    for pkgdir in pkgdirs:
        names |= dir_names(pkgdir)
    return names


RECEIVERS = r"(?:Player|Npc|PathingEntity)"
GENERICS = r"(?:<[^>\n]*>\s*)?"
# A top-level extension on a player/npc: `fun Player.queueHit(` at column 0.
TOP_EXT = re.compile(rf"^(?:public |internal )?(?:inline )?fun {GENERICS}{RECEIVERS}\??\.(\w+)\s*[(<]", re.M)
# The same declared inside a class (a scope's member extension, e.g. GameTestScope's Npc.queueHit).
MEMBER_EXT = re.compile(rf"^[ \t]+(?:public |internal |override )*(?:inline )?fun {GENERICS}{RECEIVERS}\??\.(\w+)\s*[(<]", re.M)
# Any other function declaration (members on other types, receiver-less members of
# ProtectedAccess / StandardNpcAccess, ...): such a name is too ambiguous to judge by text.
ANY_FUN = re.compile(rf"\bfun {GENERICS}(?:([\w.]+)\??\.)?(\w+)\s*[(<]")
CALL = re.compile(r"(?<![\w.])([a-z]\w*)\??\.(\w+)\s*(?:<[^>\n]*>)?\s*[({]")
_EXT_INDEX = None


def kotlin_files(*roots):
    out = subprocess.run(["git", "ls-files", *roots], capture_output=True, text=True, check=False)
    return [f for f in out.stdout.split() if f.endswith(".kt")]


def extension_index():
    """name -> (fq imports of its top-level Player/Npc extensions, scope classes declaring it as a
    member extension). Names that are also declared as any other function are left out."""
    global _EXT_INDEX
    if _EXT_INDEX is not None:
        return _EXT_INDEX
    top, member, other = {}, {}, set()
    for f in kotlin_files("api", "engine"):
        text = strip_comments(open(f, encoding="utf-8").read())
        pkg = PACKAGE.search(text)
        for name in TOP_EXT.findall(text):
            top.setdefault(name, set()).add(f"{pkg.group(1)}.{name}" if pkg else name)
        scope = DECLARED.search(text)
        for name in MEMBER_EXT.findall(text):
            member.setdefault(name, set()).add(scope.group(1) if scope else "?")
        # Receiver-less members of an access/scope class (ProtectedAccess.queueHit) are called
        # implicitly inside that scope, never as `player.queueHit(`: they don't make a name ambiguous.
        is_scope = f.endswith(("Access.kt", "Scope.kt"))
        for recv, name in ANY_FUN.findall(text):
            if re.fullmatch(rf"{RECEIVERS}", recv or ""):
                continue
            if is_scope and not recv:
                continue
            other.add(name)
    _EXT_INDEX = {n: (fq, member.get(n, set())) for n, fq in top.items() if n not in other}
    return _EXT_INDEX


def missing_extensions(src, path):
    """`recv.name(` calls of a top-level Player/Npc extension the file doesn't import."""
    index = extension_index()
    imports = set(re.findall(r"^import ([\w.]+)\s*$", src, re.M))
    wildcards = set(re.findall(r"^import ([\w.]+)\.\*\s*$", src, re.M))
    pkg = PACKAGE.search(src)
    own = pkg.group(1) if pkg else ""
    body = strip(src)
    local = {n for _, n in ANY_FUN.findall(body)}
    words = set(WORD.findall(body))
    if re.search(r"/src/(?:integration|test)/", path.replace(os.sep, "/")):
        words.add("GameTestScope")  # test bodies run in runGameTest { } (a GameTestScope)
    missing = set()
    for recv, name in CALL.findall(body):
        if name not in index or name in local:
            continue
        if recv.lower().endswith(("access", "scope")):
            continue  # `access.mes(`: a member of ProtectedAccess / StandardNpcAccess, no import
        fqs, scopes = index[name]
        if fqs & imports or {fq.rsplit(".", 1)[0] for fq in fqs} & (wildcards | {own}):
            continue
        if scopes & words:
            continue  # called inside a scope that declares it as a member extension
        missing.add(f"{name}() [import {' or '.join(sorted(fqs))}]")
    return missing | missing_implicit(body, imports, wildcards, own, local)


SCOPES = r"(?:ProtectedAccess|StandardNpcAccess)"
# A top-level extension on an access scope: `fun ProtectedAccess.completeQuest(` at column 0. It
# is called with an implicit receiver (`completeQuest(LEGENDS_QUEST)` inside an op handler).
SCOPE_EXT = re.compile(rf"^(?:public |internal )?(?:inline |suspend )*fun {GENERICS}{SCOPES}\??\.(\w+)\s*[(<]", re.M)
IMPLICIT_CALL = re.compile(r"(?<![\w.])([a-z]\w*)\s*(?:<[^>\n]*>)?\s*\(")
_SCOPE_INDEX = None


def scope_index():
    """name -> fq imports of its top-level ProtectedAccess/StandardNpcAccess extensions (api/,
    engine/, content/). Left out: names declared as any other function anywhere, including the
    scopes' own members (`mes(` inside an op handler is ProtectedAccess.mes, no import)."""
    global _SCOPE_INDEX
    if _SCOPE_INDEX is not None:
        return _SCOPE_INDEX
    top, other = {}, set()
    for f in kotlin_files("api", "engine", "content"):
        text = strip_comments(open(f, encoding="utf-8").read())
        pkg = PACKAGE.search(text)
        exts = set(SCOPE_EXT.findall(text))
        for name in exts:
            top.setdefault(name, set()).add(f"{pkg.group(1)}.{name}" if pkg else name)
        for m in ANY_FUN.finditer(text):
            recv, name = m.group(1), m.group(2)
            line_start = text.rfind("\n", 0, m.start()) + 1
            top_level = m.start() == line_start or text[line_start:m.start()].strip() in ("public", "internal", "inline", "suspend", "public inline", "internal inline")
            if name in exts and top_level and re.fullmatch(SCOPES, recv or ""):
                continue
            other.add(name)
    _SCOPE_INDEX = {n: fq for n, fq in top.items() if n not in other}
    return _SCOPE_INDEX


def missing_implicit(body, imports, wildcards, own, local):
    """Bare `name(` calls of a top-level ProtectedAccess/StandardNpcAccess extension (implicit
    receiver) the file doesn't import (world's LegendsQuest: `completeQuest(` with no import)."""
    index = scope_index()
    missing = set()
    for name in set(IMPLICIT_CALL.findall(body)):
        if name not in index or name in local:
            continue
        fqs = index[name]
        if fqs & imports or {fq.rsplit(".", 1)[0] for fq in fqs} & (wildcards | {own}):
            continue
        missing.add(f"{name}() [import {' or '.join(sorted(fqs))}]")
    return missing


def scan(path):
    src = open(path, encoding="utf-8").read()
    imported = {m.split(".")[-1] for m in re.findall(r"^import ([\w.]+)\s*$", src, re.M)}
    imported |= set(re.findall(r"^import [\w.]+ as (\w+)", src, re.M))
    declared = package_names(module_package_dirs(path))
    used = set(re.findall(r"(?<![\w.])([A-Z]\w*)", strip(src)))
    names = [u for u in used - imported - declared - BUILTIN if not u.isupper()]
    # A merge that keeps both sides' import blocks: Kotlin rejects the repeat ("Conflicting
    # import: imported name 'X' is ambiguous"), which bounced Kandarin and world's diaries.
    lines = re.findall(r"^import [\w.]+(?: as \w+)?\s*$", src, re.M)
    dups = sorted({f"duplicate {line.strip()}" for line in lines if lines.count(line) > 1})
    return sorted(names) + sorted(missing_extensions(src, path)) + dups


def changed_files(base):
    def git(*args):
        out = subprocess.run(["git", *args], capture_output=True, text=True, check=False)
        return out.stdout.split()

    files = git("diff", "--name-only", f"{base}...HEAD") + git("diff", "--name-only")
    return sorted({f for f in files if f.endswith(".kt") and os.path.exists(f)})


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="origin/main")
    parser.add_argument("files", nargs="*")
    args = parser.parse_args()
    files = args.files or changed_files(args.base)
    flagged = 0
    for path in files:
        missing = scan(path)
        if missing:
            flagged += 1
            print(f"{path}: {', '.join(missing)}")
    print(f"import_scan: {len(files)} files, {flagged} flagged", file=sys.stderr)
    return 1 if flagged else 0


if __name__ == "__main__":
    sys.exit(main())
