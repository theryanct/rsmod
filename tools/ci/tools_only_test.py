#!/usr/bin/env python3
"""Fixtures for tools/ci/tools_only.py (#1531): one must-fail per full row, the fail-closed edges, the real list's
own shape and the standard set."""
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
import tools_only as to  # noqa: E402


def write(text):
    fd, p = tempfile.mkstemp(suffix=".tsv")
    with os.fdopen(fd, "wb") as f:
        f.write(text.encode("utf-8"))
    return p


GOOD = "tools\ttools/ci/a.py\tr\ntools\ttools/x/\tr\nfull\ttools/x/gate.py\tr\n"


def cases():
    rows = to.read_rows()
    full = [p for c, p, _ in rows if c == "full"]
    tools = [p for c, p, _ in rows if c == "tools"]
    # one must-fail per full row: alone, and beside an allowed file
    for p in full:
        mode, why = to.classify([p])
        mode2, _ = to.classify([tools[0], p])
        yield (f"full row {p}: full alone and beside a tools file", mode == "full" and mode2 == "full"
               and why == [(p, why[0][1])] and why[0][1].startswith("full row: "))
    for p in tools:
        yield (f"tools row {p}: tools-only alone", to.classify([p]) == ("tools", []))
    yield ("every row names a file or folder that exists", all(os.path.exists(os.path.join(ROOT, p)) for _, p, _ in rows))
    yield ("the gates of this route are full rows", {"tools/ci/tools_only.py", "tools/ci/tools_only_paths.tsv",
           "tools/ci/standard_set.txt", "tools/ci/affected_tests.py", "tools/ci/short_release.py", "tools/ci/verify.py",
           "tools/ci/features.toml", ".github/workflows/batch-boot.yml"} <= set(full))
    # the prune fix (8d44c1965) is the first real tools-only diff
    yield ("the prune fix's diff is tools-only",
           to.classify(["tools/ci/branch_prune.py", "tools/ci/branch_prune_test.py"]) == ("tools", []))
    # fail closed
    for paths, what in ((["content/quests/x.kt"], "a game file"), (["build.gradle.kts"], "a root build file"),
                        (["tools/ci/branch_prune.py", "content/x.kt"], "a mixed diff"),
                        (["tools/ci/brand_new_tool.py"], "a new file no row names"),
                        (["tools/quest-check/qh.py"], "a quest gate no row names"),
                        ([".github/workflows/new.yml"], "a new workflow"),
                        (["tools/"], "a folder no row names"), ([], "an empty diff"), ([None], "a path that is not text"),
                        (["tools/ci/branch_prune.py.bak"], "a name that only starts like a tools row")):
        yield (f"fail closed: {what} is full", to.classify(paths)[0] == "full")
    # folder rows and the full row inside them
    p = write(GOOD)
    yield ("a folder row allows what is inside it", to.classify(["tools/x/y/z.py"], p) == ("tools", []))
    yield ("a full row inside a tools folder wins", to.classify(["tools/x/gate.py"], p)[0] == "full")
    yield ("an exact row is not a prefix", to.classify(["tools/ci/a.pyc"], p)[0] == "full")
    # a malformed list is full, never a smaller plan
    for text, what in (("tools\ttools/ci/a.py\n", "two columns"), ("tool\ttools/ci/a.py\tr\n", "a bad class"),
                       ("tools\ttools/ci/*.py\tr\n", "a glob"), ("tools\tcontent/a.kt\tr\n", "a path outside tools/"),
                       ("tools\ttools/ci/a.py\tr\ntools\ttools/ci/a.py\tr\n", "a path twice"),
                       ("tools\ttools/ci/a.py\tr\rfull\ttools/x.py\tr\n", "a lone carriage return"), ("full\ttools/ci/a.py\tr\n", "no tools row"),
                       ("tools\ttools/../content/\tr\n", "a .. path"), ("tools\t tools/ci/a.py\tr\n", "a padded path")):
        q = write(text)
        mode, why = to.classify(["tools/ci/a.py"], q)
        yield (f"malformed list ({what}): full", mode == "full" and why[0][1].startswith("the tools-only list: "))
        os.remove(q)
    q = write(GOOD.replace("\n", "\r\n"))
    yield ("a CRLF checkout of the list reads as the LF one, with the same blob",
           to.classify(["tools/x/y.py"], q) == ("tools", []) and to.list_blob(q) == to.list_blob(p))
    os.remove(q)
    yield ("a missing list is full", to.classify(["tools/ci/a.py"], p + ".gone")[0] == "full")
    os.remove(p)
    # the blob is git's own
    git = subprocess.run(["git", "hash-object", to.LIST], capture_output=True, text=True, cwd=ROOT)
    yield ("list_blob is git hash-object's", git.returncode == 0 and git.stdout.strip() == to.list_blob())
    # the standard set: the stones focused round, 5 modules and 122 patterns
    mods, pats = to.standard_set()
    yield ("standard set: 5 modules, 122 patterns, in file order", len(mods) == 5 and len(pats) == 122
           and mods[0] == ":content:areas:misc:world-spawns:integration" and pats[0] == "*AgilityCourseRunnerTest")
    for text, what in (("module\tcontent:quests\n", "a module without its colons"), ("pattern\t*A,*B\n", "two patterns"),
                       ("module\t:a:integration\nmodule\t:a:integration\npattern\t*A\n", "a module twice"),
                       ("module\t:a:integration\n", "no pattern"), ("thing\t*A\n", "an unknown row")):
        q = write(text)
        try:
            to.standard_set(q)
            ok = False
        except to.ListError:
            ok = True
        os.remove(q)
        yield (f"standard set refuses {what}", ok)


def main():
    got = list(cases())
    bad = [n for n, ok in got if not ok]
    for n in bad:
        print("FAIL " + n)
    print(f"TOOLS-ONLY-FIXTURES cases={len(got)} ok={len(got) - len(bad)}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
