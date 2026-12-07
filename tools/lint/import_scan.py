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


def scan(path):
    src = open(path, encoding="utf-8").read()
    imported = {m.split(".")[-1] for m in re.findall(r"^import ([\w.]+)\s*$", src, re.M)}
    imported |= set(re.findall(r"^import [\w.]+ as (\w+)", src, re.M))
    declared = package_names(module_package_dirs(path))
    used = set(re.findall(r"(?<![\w.])([A-Z]\w*)", strip(src)))
    return sorted(u for u in used - imported - declared - BUILTIN if not u.isupper())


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
