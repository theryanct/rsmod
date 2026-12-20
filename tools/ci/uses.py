#!/usr/bin/env python3
"""Who uses this file? The search behind affected_tests.py (2026-12-19): from a changed file to the Kotlin files that use
it, and the files that use those: two steps. Without a limit nearly every file reaches every test (Merlin's Crystal >
QuestRewardUpdates > Lost City > the playthrough runner > 333 tests), so it would say nothing.
Nor does it go on through a test helper that very many tests share (core_paths.tsv sets both limits) (the playthrough runner walks with the transport code,
so every quest would count as a user of every ladder): only when the helper itself changed.

B uses A when B imports something A declares, shares A's package and mentions it, or names one of A's classes in a string
(Class.forName). Comments don't count: one that said "Strike" made the runner, and so 328 test classes, a user of a
class with that name. Main code never uses tests, and a test is used only by tests that name its class (InterruptionTest). A changed `val goblin = find("goblin")` line in api/config counts as the name `goblin`, not as the whole
file, which every test imports. Not seen: what a script does on the fully started server without being named. The tests
that run there are listed by booted_tests(), so a report can name them.
"""
import os
import re
from collections import defaultdict

ROOTS = ("api", "content", "engine", "server")
PKG_RX = re.compile(r"^package\s+([\w.]+)", re.M)
IMPORT_RX = re.compile(r"^import\s+([\w.]+(?:\.\*)?)", re.M)
WORDS = r"(?:(?:public|internal|private|abstract|sealed|open|data|value|inline|operator|infix|suspend|tailrec|const|lateinit|override|enum|annotation|fun)\s+)*"
TYPE_RX = re.compile(r"^" + WORDS + r"(?:class|interface|object|typealias)\s+`?(\w+)", re.M)
PRIVATE_RX = re.compile(r"^private\s+[^\n]*", re.M)
DECL_RX = re.compile(r"^" + WORDS + r"(?:fun|val|var)\s+(?:<[^\n]*?>\s*)?(?:[\w<>?, *]+\.)?`?(\w+)", re.M)
STRING_RX = re.compile(r'"([^"\n]*)"')
# TestWithArgs is our own (api/testing/test-params). A form missing here shows up in ran_once.py.
TEST_RX = re.compile(r"^\s*@(?:Test|TestWithArgs|ParameterizedTest|TestFactory|RepeatedTest|TestTemplate)\b", re.M)
BOOTED_RX = re.compile(r"\brun(?:Basic|Advanced)GameTest\b")
# Lists of every quest: following them would reach every test. Their own tests are always picked (REGISTRY_TESTS).
REGISTRIES = {"content/quests/src/main/kotlin/org/rsmod/content/quests/framework/QuestList.kt",
              "content/quests/src/main/kotlin/org/rsmod/content/quests/framework/BuiltQuests.kt"}

# What can start something in code: comments, strings, a character, a `name with spaces`, and the braces that end a ${...}.
TOKEN_RX = re.compile(r"""//|/\*|\"\"\"|"|'(?:\\u\w{4}|\\.|[^'\\\n])'|`[^`\n]*`|[{}]""")
IN_STRING = {'"': re.compile(r"""\\.|\$\{|"|\n""", re.S), '\"\"\"': re.compile(r"""\$\{|\"\"\"+""")}
IN_COMMENT = re.compile(r"/\*|\*/")


def code_of(text):
    """The file without its comments; strings stay, also the code inside their ${...}. Lines keep their number."""
    out, done, at, inside = [], 0, 0, []  # inside: the open strings (their quotes) and braces ("{", or "${" in a string)
    while True:
        quote = inside[-1] if inside and inside[-1] in IN_STRING else None
        m = (IN_STRING[quote] if quote else TOKEN_RX).search(text, at)
        if m is None:
            return "".join(out) + text[done:]
        token, at = m.group(), m.end()
        if quote:
            if token == "${":
                inside.append(token)
            elif token[0] != "\\":
                inside.pop()  # the closing quote(s), or a line end that no "..." survives
        elif token in IN_STRING or token == "{":
            inside.append(token)
        elif token == "}":
            if inside:
                inside.pop()
        elif token in ("//", "/*"):
            end = text.find("\n", at) if token == "//" else at
            depth = 0 if token == "//" else 1
            while depth:  # Kotlin's block comments nest
                c = IN_COMMENT.search(text, end)
                depth, end = (depth + (1 if c.group() == "/*" else -1), c.end()) if c else (0, len(text))
            at = len(text) if end < 0 else end
            out += [text[done:m.start()], " ", "\n" * text.count("\n", m.start(), at)]
            done = at


class Kt:
    def __init__(self, path, text):
        text = code_of(text)
        m = PKG_RX.search(text)
        self.path, self.text, self.pkg = path, text, m.group(1) if m else ""
        self.imports = set(IMPORT_RX.findall(text))
        shared = PRIVATE_RX.sub("", text)
        self.types = set(TYPE_RX.findall(shared))
        self.names = self.types | (set(DECL_RX.findall(shared)) - {"fun", "val", "var"})
        self.in_tests = "/src/integration/" in path
        self.words = set(re.findall(r"\w+", text))
        self.is_test = "/src/integration/" in path and bool(TEST_RX.search(text))


class Sources:
    def __init__(self, root=".", steps=2, hub=40):
        self.files, self._users, self.steps, self.hub_size, self.stopped = {}, {}, steps, hub, {}
        for top in ROOTS:
            for dp, dns, fns in os.walk(os.path.join(root, top)):
                dns[:] = [d for d in dns if d not in ("build", ".gradle")]
                for fn in fns:
                    if fn.endswith(".kt"):
                        p = os.path.join(dp, fn)
                        rel = os.path.relpath(p, root).replace(os.sep, "/")
                        with open(p, encoding="utf-8", errors="replace") as f:
                            self.files[rel] = Kt(rel, f.read())
        self.by_import, self.by_pkg = defaultdict(set), defaultdict(set)
        self.in_string, self.after_dot = defaultdict(set), defaultdict(set)
        for p, k in self.files.items():
            self.by_pkg[k.pkg].add(p)
            for i in k.imports:
                parts = i.split(".")  # `a.b.Foo.Companion.X` uses a.b.Foo too
                for n in range(1, len(parts) + 1):
                    self.by_import[".".join(parts[:n])].add(p)
            for s in STRING_RX.findall(k.text):
                self.in_string[s].add(p)
                for w in re.findall(r"\w+", s) + s.split("/"):
                    self.in_string[w].add(p)
            for w in set(re.findall(r"\.(\w+)", k.text)):
                self.after_dot[w].add(p)

    def users(self, path):
        """The files that use something `path` declares."""
        if path in self._users:
            return self._users[path]
        k = self.files.get(path)
        if k is None:
            return set()
        out = set(self.by_import.get(k.pkg + ".*", ()))
        for n in k.names:
            out |= self.by_import.get(f"{k.pkg}.{n}", set())
        for n in k.types:
            out |= {p for p in self.in_string.get(n, ())} if len(n) > 5 else set()
        out |= {p for p in self.by_pkg[k.pkg] if not k.names.isdisjoint(self.files[p].words)}
        out = {p for p in out - {path} if "/src/test/" not in p and "/src/jmh/" not in p and "/src/konsistTest/" not in p}
        if k.in_tests:  # a module's test code is seen by that module's tests only, and a test by those that name its class
            module = path.split("/src/")[0] + "/src/integration/"
            out = {p for p in out if p.startswith(module) and (not k.is_test or self.files[p].is_test and not k.types.isdisjoint(self.files[p].words))}
        self._users[path] = out
        return out

    def hub(self, path):
        """A test helper that so many tests share that using it says nothing about them."""
        k = self.files[path]
        n = 0 if k.is_test or not k.in_tests else sum(self.files[u].is_test for u in self.users(path))
        if n >= self.hub_size:
            self.stopped[path] = n  # for the report: not followed, with the number of test files behind it
        return n >= self.hub_size

    def reach(self, seeds, steps=None):
        """{file: the file it was reached from} for what uses the seeds, directly or through one other file."""
        steps = self.steps if steps is None else steps
        seen, depth, todo = {s: None for s in seeds}, {s: 0 for s in seeds}, list(seeds)
        while todo:
            p = todo.pop(0)
            if depth[p] >= steps or seen[p] is not None and not self.files[seen[p]].in_tests and self.hub(p):
                continue
            if p in REGISTRIES or self.files[p].is_test and seen[p] is not None and self.files[seen[p]].is_test:
                continue  # one test driving another is followed once, not from test to test
            for u in sorted(self.users(p)):
                if u not in seen:
                    seen[u], depth[u] = p, depth[p] + 1
                    todo.append(u)
        return seen

    def naming(self, names):
        """Files that use one of these game names: as a whole string, or as `refs.name`. Never api/config's own lists."""
        out = set()
        for n in names:
            out |= {p for p in self.in_string.get(n, ()) if f'"{n}"' in self.files[p].text}
            props = {m for p in self.in_string.get(n, ()) if p.startswith("api/config/")
                     for m in re.findall(r"\bval\s+(\w+)\s*=[^\n]*\"" + re.escape(n) + r"\"", self.files[p].text)}
            for prop in props:
                out |= self.after_dot.get(prop, set())
        return {p for p in out if not p.startswith("api/config/") and "/src/test/" not in p}

    def test_classes(self, path):
        """Qualified names of a test file's classes ([] when it holds no test)."""
        k = self.files[path]
        return [f"{k.pkg}.{c}" for c in sorted(k.types) if c.endswith("Test")] or [f"{k.pkg}.{os.path.basename(path)[:-3]}"] if k.is_test else []

    def booted_tests(self):
        """Test files that run on the fully started server: they see every script without naming it."""
        return sorted(p for p, k in self.files.items() if k.is_test and BOOTED_RX.search(k.text))


def why(seen, path):
    """The chain from a changed file to `path`, by file name."""
    chain = [path]
    while seen.get(chain[-1]):
        chain.append(seen[chain[-1]])
    return " > ".join(os.path.basename(p) for p in reversed(chain))
